package agabridge.service;

import agabridge.Language;

import agabridge.protocol.SessionCrypto;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferByte;
import java.io.BufferedReader;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Telefondan gelen AES-256-GCM sifreli H.264 ekran akisini yerel ffmpeg surecine aktararak
 * dusuk gecikmeli BGR24 kareler ureten servis.
 */
public final class ScreenMirrorService {
    public static final byte KIND_CONFIG = 0x01;
    public static final byte KIND_H264_NAL = 0x02;
    public static final byte KIND_END = 0x03;

    private static final int MAX_PACKET_BYTES = 8 * 1024 * 1024;

    public interface Listener {
        void onStreamStarted(int width, int height, int fps);

        void onFrameReady(BufferedImage frame, int width, int height, int currentFps);

        void onStreamStopped(String reason);

        void onStreamError(String message);
    }

    private final List<Listener> listeners = new CopyOnWriteArrayList<>();
    private final AtomicLong streamGeneration = new AtomicLong(0);
    private volatile String cachedFfmpegCommand;
    private volatile Socket activeSocket;
    private volatile DecoderSession activeDecoder;
    private volatile boolean streaming = false;
    private volatile int currentWidth = 0;
    private volatile int currentHeight = 0;

    public void addListener(Listener listener) {
        if (listener != null) {
            listeners.add(listener);
        }
    }

    public boolean isStreaming() {
        return streaming;
    }

    public int getCurrentWidth() {
        return currentWidth;
    }

    public int getCurrentHeight() {
        return currentHeight;
    }

    public boolean isFfmpegAvailable() {
        return getFfmpegCommand() != null;
    }

    public String getFfmpegCommand() {
        String cmd = cachedFfmpegCommand;
        if (cmd != null) {
            return cmd;
        }
        synchronized (this) {
            if (cachedFfmpegCommand != null) {
                return cachedFfmpegCommand;
            }
            cachedFfmpegCommand = detectFfmpegCommand();
            return cachedFfmpegCommand;
        }
    }

    public static String detectFfmpegCommand() {
        boolean win = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
        List<String> candidates = new ArrayList<>();
        if (win) {
            candidates.add("ffmpeg.exe");
            candidates.add("ffmpeg");
            try {
                Path codeSrc = Path.of(ScreenMirrorService.class.getProtectionDomain().getCodeSource().getLocation().toURI());
                Path baseDir = Files.isDirectory(codeSrc) ? codeSrc : codeSrc.getParent();
                if (baseDir != null) {
                    candidates.add(baseDir.resolve("ffmpeg.exe").toString());
                    if (baseDir.getParent() != null) {
                        candidates.add(baseDir.getParent().resolve("ffmpeg.exe").toString());
                    }
                }
            } catch (Exception ignored) {
            }
            String localAppData = System.getenv("LOCALAPPDATA");
            if (localAppData != null && !localAppData.isBlank()) {
                candidates.add(localAppData + "\\Microsoft\\WinGet\\Links\\ffmpeg.exe");
            }
            String programData = System.getenv("ProgramData");
            if (programData != null && !programData.isBlank()) {
                candidates.add(programData + "\\chocolatey\\bin\\ffmpeg.exe");
            }
            String userHome = System.getProperty("user.home", "");
            if (!userHome.isBlank()) {
                candidates.add(Path.of(userHome, "scoop", "shims", "ffmpeg.exe").toString());
                candidates.add(Path.of(userHome, ".agabridge", "ffmpeg.exe").toString());
            }
            candidates.add("C:\\ffmpeg\\bin\\ffmpeg.exe");
        } else {
            candidates.add("ffmpeg");
            candidates.add("/usr/bin/ffmpeg");
            candidates.add("/usr/local/bin/ffmpeg");
            candidates.add(Path.of(System.getProperty("user.home"), ".agabridge", "ffmpeg").toString());
        }

        for (String candidate : candidates) {
            if (candidate == null || candidate.isBlank()) {
                continue;
            }
            if ((candidate.contains("/") || candidate.contains("\\")) && !Files.isRegularFile(Path.of(candidate))) {
                continue;
            }
            if (probeFfmpeg(candidate)) {
                return candidate;
            }
        }
        return null;
    }

    private static boolean probeFfmpeg(String cmd) {
        Process proc = null;
        try {
            proc = new ProcessBuilder(cmd, "-version")
                    .redirectErrorStream(true)
                    .start();
            try (InputStream in = proc.getInputStream()) {
                in.readAllBytes();
            }
            return proc.waitFor(3, TimeUnit.SECONDS) && proc.exitValue() == 0;
        } catch (Exception ignored) {
            return false;
        } finally {
            if (proc != null && proc.isAlive()) {
                proc.destroyForcibly();
            }
        }
    }

    public void handleIncomingStream(
            Socket socket,
            InputStream rawIn,
            byte[] videoAesKey,
            byte[] videoIvPrefix,
            int initWidth,
            int initHeight,
            int initFps
    ) {
        final long gen = streamGeneration.incrementAndGet();
        closeDecoderOnly();
        closeQuietly(activeSocket);

        String ffmpegCmd = getFfmpegCommand();
        if (ffmpegCmd == null) {
            closeQuietly(socket);
            boolean win = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
            String hint = win
                    ? Language.text("H.264 çözümü için sistemde ffmpeg bulunamadı (kurulum için: winget install Gyan.FFmpeg).", "ffmpeg is required for H.264 decoding. Install with winget install Gyan.FFmpeg.")
                    : Language.text("H.264 çözümü için sistemde ffmpeg bulunamadı.", "ffmpeg is required for H.264 decoding.");
            notifyError(hint);
            notifyStopped(Language.text("ffmpeg eksik", "ffmpeg missing"));
            return;
        }

        activeSocket = socket;
        streaming = true;
        String stopReason = Language.text("Ekran yansıtma durduruldu.", "Screen mirroring stopped.");
        DecoderSession decoder = null;

        boolean cleanEnd = false;
        try {
            DataInputStream dis = new DataInputStream(rawIn);
            long lastSeq = -1L;

            while (gen == streamGeneration.get()) {
                int bodyLen;
                try {
                    bodyLen = dis.readInt();
                } catch (EOFException eof) {
                    stopReason = Language.text("Yayın sona erdi.", "Stream ended.");
                    cleanEnd = true;
                    break;
                }

                if (bodyLen == 0) {
                    stopReason = Language.text("Yayın durduruldu.", "Stream stopped.");
                    cleanEnd = true;
                    break;
                }
                if (bodyLen < 24 || bodyLen > MAX_PACKET_BYTES) {
                    throw new IOException(Language.text("Geçersiz video paket boyutu: ", "Invalid video packet size: ") + bodyLen);
                }

                long seq = dis.readLong();
                if (seq <= lastSeq) {
                    throw new IOException(Language.text("Geçersiz veya tekrarlanan video paketi reddedildi.", "Invalid or duplicate video packet rejected."));
                }
                byte[] cipher = new byte[bodyLen - 8];
                dis.readFully(cipher);

                byte[] plain = SessionCrypto.decryptBinary(videoAesKey, videoIvPrefix, seq, cipher, 0, cipher.length);
                lastSeq = seq;
                if (plain.length == 0) {
                    continue;
                }

                byte kind = plain[0];
                if (kind == KIND_CONFIG) {
                    if (plain.length < 13) {
                        continue;
                    }
                    ByteBuffer bb = ByteBuffer.wrap(plain, 1, plain.length - 1);
                    int w = clampDimension(bb.getInt(), initWidth);
                    int h = clampDimension(bb.getInt(), initHeight);
                    int fps = Math.max(5, Math.min(120, bb.getInt()));
                    byte[] configNal = new byte[bb.remaining()];
                    bb.get(configNal);

                    if (decoder == null || decoder.width != w || decoder.height != h) {
                        if (decoder != null) {
                            decoder.close();
                        }
                        decoder = new DecoderSession(ffmpegCmd, w, h, fps, gen);
                        activeDecoder = decoder;
                        decoder.start();
                    }
                    currentWidth = w;
                    currentHeight = h;
                    notifyStarted(w, h, fps);
                    if (configNal.length > 0) {
                        decoder.writeH264(configNal, 0, configNal.length);
                    }
                } else if (kind == KIND_H264_NAL) {
                    if (plain.length <= 1) {
                        continue;
                    }
                    if (decoder == null) {
                        int w = clampDimension(initWidth, 720);
                        int h = clampDimension(initHeight, 1280);
                        decoder = new DecoderSession(ffmpegCmd, w, h, initFps, gen);
                        activeDecoder = decoder;
                        decoder.start();
                        currentWidth = w;
                        currentHeight = h;
                        notifyStarted(w, h, initFps);
                    }
                    decoder.writeH264(plain, 1, plain.length - 1);
                } else if (kind == KIND_END) {
                    stopReason = Language.text("Yayın telefon tarafından durduruldu.", "Phone stopped streaming.");
                    cleanEnd = true;
                    break;
                }
            }
        } catch (Exception ex) {
            if (gen == streamGeneration.get() && streaming) {
                stopReason = Language.text("Ekran akışı kesildi: ", "Screen stream interrupted: ") + ex.getMessage();
                notifyError(Language.text("Ekran akışı kesildi: ", "Screen stream interrupted: ") + ex.getMessage());
            }
        } finally {
            if (decoder != null) {
                if (cleanEnd && gen == streamGeneration.get()) {
                    decoder.finishAndClose();
                } else {
                    decoder.close();
                }
            }
            closeQuietly(socket);
            if (gen == streamGeneration.get()) {
                activeDecoder = null;
                activeSocket = null;
                streaming = false;
                currentWidth = 0;
                currentHeight = 0;
                notifyStopped(stopReason);
            }
        }
    }

    public void stopStream() {
        streamGeneration.incrementAndGet();
        streaming = false;
        currentWidth = 0;
        currentHeight = 0;
        closeDecoderOnly();
        closeQuietly(activeSocket);
        activeSocket = null;
    }

    public void shutdown() {
        stopStream();
        listeners.clear();
    }

    private void closeDecoderOnly() {
        DecoderSession d = activeDecoder;
        activeDecoder = null;
        if (d != null) {
            d.close();
        }
    }

    private static int clampDimension(int value, int fallback) {
        if (value >= 128 && value <= 4096) {
            return (value + 1) & ~1;
        }
        return (Math.max(128, Math.min(4096, fallback)) + 1) & ~1;
    }

    private void notifyStarted(int w, int h, int fps) {
        for (Listener listener : listeners) {
            listener.onStreamStarted(w, h, fps);
        }
    }

    private void notifyFrameReady(BufferedImage frame, int w, int h, int fps) {
        for (Listener listener : listeners) {
            listener.onFrameReady(frame, w, h, fps);
        }
    }

    private void notifyStopped(String reason) {
        for (Listener listener : listeners) {
            listener.onStreamStopped(reason);
        }
    }

    private void notifyError(String message) {
        for (Listener listener : listeners) {
            listener.onStreamError(message);
        }
    }

    private static void closeQuietly(Socket s) {
        if (s != null) {
            try {
                s.close();
            } catch (IOException ignored) {
            }
        }
    }

    private final class DecoderSession {
        final int width;
        final int height;
        final int targetFps;
        final long gen;
        private final String ffmpegCmd;
        private final BufferedImage[] ring = new BufferedImage[3];
        private int ringIndex = 0;
        private Process process;
        private OutputStream stdin;
        private Thread stdoutThread;
        private Thread stderrThread;
        private volatile boolean closed = false;
        private volatile String lastStderr = "";

        DecoderSession(String ffmpegCmd, int width, int height, int targetFps, long gen) {
            this.ffmpegCmd = ffmpegCmd;
            this.width = width;
            this.height = height;
            this.targetFps = targetFps;
            this.gen = gen;
            for (int i = 0; i < ring.length; i++) {
                ring[i] = new BufferedImage(width, height, BufferedImage.TYPE_3BYTE_BGR);
            }
        }

        void start() throws IOException {
            List<String> cmd = List.of(
                    ffmpegCmd,
                    "-hide_banner",
                    "-loglevel", "error",
                    "-probesize", "4096",
                    "-analyzeduration", "0",
                    "-flags", "low_delay",
                    "-f", "h264",
                    "-i", "pipe:0",
                    "-fps_mode", "passthrough",
                    "-flush_packets", "1",
                    "-f", "rawvideo",
                    "-pix_fmt", "bgr24",
                    "pipe:1"
            );
            ProcessBuilder pb = new ProcessBuilder(cmd);
            process = pb.start();
            stdin = process.getOutputStream();

            final InputStream stdout = process.getInputStream();
            final InputStream stderr = process.getErrorStream();

            stderrThread = new Thread(() -> {
                try (BufferedReader br = new BufferedReader(new InputStreamReader(stderr, StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = br.readLine()) != null) {
                        if (!line.isBlank()) {
                            lastStderr = line.trim();
                        }
                    }
                } catch (IOException ignored) {
                }
            }, "agabridge-ffmpeg-err");
            stderrThread.setDaemon(true);
            stderrThread.start();

            stdoutThread = new Thread(() -> readDecodedFrames(stdout), "agabridge-ffmpeg-out");
            stdoutThread.setDaemon(true);
            stdoutThread.start();
        }

        void writeH264(byte[] data, int offset, int len) throws IOException {
            if (closed || stdin == null) {
                return;
            }
            stdin.write(data, offset, len);
            stdin.flush();
        }

        private void readDecodedFrames(InputStream stdout) {
            final int frameBytes = width * height * 3;
            int framesInWindow = 0;
            int measuredFps = targetFps;
            long windowStartMs = System.currentTimeMillis();
            boolean anyFrame = false;

            try {
                while (!closed && gen == streamGeneration.get()) {
                    BufferedImage targetImg = ring[ringIndex];
                    byte[] dst = ((DataBufferByte) targetImg.getRaster().getDataBuffer()).getData();
                    int readTotal = 0;
                    while (readTotal < frameBytes) {
                        int n = stdout.read(dst, readTotal, frameBytes - readTotal);
                        if (n < 0) {
                            if (!anyFrame && !closed && !lastStderr.isBlank()) {
                                notifyError(Language.text("ffmpeg çözüm hatası: ", "ffmpeg decoding error: ") + lastStderr);
                            }
                            return;
                        }
                        readTotal += n;
                    }
                    anyFrame = true;
                    ringIndex = (ringIndex + 1) % ring.length;
                    framesInWindow++;
                    long now = System.currentTimeMillis();
                    if (now - windowStartMs >= 1000L) {
                        measuredFps = Math.max(1, (int) Math.round((framesInWindow * 1000.0) / (now - windowStartMs)));
                        framesInWindow = 0;
                        windowStartMs = now;
                    }
                    if (!closed && gen == streamGeneration.get()) {
                        notifyFrameReady(targetImg, width, height, measuredFps);
                    }
                }
            } catch (IOException ignored) {
            }
        }

        void finishAndClose() {
            if (stdin != null) {
                try {
                    stdin.close();
                } catch (IOException ignored) {
                }
                stdin = null;
            }
            if (stdoutThread != null) {
                try {
                    stdoutThread.join(800);
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                }
            }
            close();
        }

        void close() {
            closed = true;
            if (stdin != null) {
                try {
                    stdin.close();
                } catch (IOException ignored) {
                }
                stdin = null;
            }
            if (process != null) {
                try {
                    if (!process.waitFor(200, TimeUnit.MILLISECONDS)) {
                        process.destroyForcibly();
                    }
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    process.destroyForcibly();
                }
                process = null;
            }
        }
    }
}
