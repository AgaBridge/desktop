package agabridge.service;

import agabridge.Language;

import java.io.BufferedOutputStream;
import java.io.BufferedReader;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * Telefondan parcali olarak gelen dosyalari guvenli dosya adi temizleme, boyut/oturum limiti
 * ve yol dogrulamasiyla masaustu Indirilenler/AgaBridge klasorune kaydeden servis.
 */
public final class IncomingFileReceiver {
    public static final int MAX_CONCURRENT_TRANSFERS = 8;
    public static final long MAX_FILE_BYTES = 2L * 1024L * 1024L * 1024L;
    private static final int MAX_FILENAME_CHARS = 200;

    private static final Set<String> WINDOWS_RESERVED_NAMES = Set.of(
            "CON", "PRN", "AUX", "NUL",
            "COM1", "COM2", "COM3", "COM4", "COM5", "COM6", "COM7", "COM8", "COM9",
            "LPT1", "LPT2", "LPT3", "LPT4", "LPT5", "LPT6", "LPT7", "LPT8", "LPT9"
    );

    private static volatile Path cachedIncomingDir;

    public interface Listener {
        default void onTransferStarted(String fileName, long expectedBytes) {
        }

        default void onTransferProgress(String fileName, long receivedBytes, long expectedBytes, int percent) {
        }

        default void onTransferCompleted(String fileName, long finalBytes, Path savedPath, boolean success) {
        }

        default void onTransferError(String message) {
        }

        default void onTransfersCanceled() {
        }
    }

    private static final class IncomingSession {
        final String fileName;
        final long totalBytes;
        final Path destPath;
        final BufferedOutputStream outputStream;
        long receivedBytes = 0L;
        long lastProgressUiMs = 0L;

        IncomingSession(String fileName, long totalBytes, Path destPath, BufferedOutputStream outputStream) {
            this.fileName = fileName;
            this.totalBytes = totalBytes;
            this.destPath = destPath;
            this.outputStream = outputStream;
        }
    }

    private final Supplier<Path> targetDirSupplier;
    private final Listener listener;
    private final Map<String, IncomingSession> incomingSessions = new HashMap<>();
    private final ExecutorService receiveExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "agabridge-file-receiver");
        t.setDaemon(true);
        return t;
    });

    public IncomingFileReceiver(Listener listener) {
        this(IncomingFileReceiver::resolveIncomingDir, listener);
    }

    public IncomingFileReceiver(Supplier<Path> targetDirSupplier, Listener listener) {
        this.targetDirSupplier = targetDirSupplier != null ? targetDirSupplier : IncomingFileReceiver::resolveIncomingDir;
        this.listener = listener != null ? listener : new Listener() {};
    }

    public void handleStart(String payload) {
        if (payload == null || payload.isBlank()) {
            return;
        }
        String[] parts = payload.split("\\|", 3);
        if (parts.length < 3) {
            return;
        }
        String fileId = parts[0].trim();
        if (fileId.isEmpty()) {
            return;
        }
        String safeName = sanitizeFileName(parts[1]);
        long parsedBytes = 0L;
        try {
            parsedBytes = Math.max(0L, Long.parseLong(parts[2].trim()));
        } catch (NumberFormatException ignored) {
        }
        final long expectedBytes = parsedBytes;

        submitTask(() -> {
            IncomingSession previous = incomingSessions.remove(fileId);
            if (previous != null) {
                closeQuietly(previous.outputStream);
                deleteQuietly(previous.destPath);
            }
            if (incomingSessions.size() >= MAX_CONCURRENT_TRANSFERS) {
                listener.onTransferError(Language.text("Eşzamanlı dosya aktarımı sınırı aşıldı: ", "Too many concurrent transfers: ") + safeName);
                return;
            }
            if (expectedBytes > MAX_FILE_BYTES) {
                listener.onTransferError(Language.text("Dosya boyutu izin verilen sınırı (2 GB) aşıyor: ", "File exceeds the 2 GB limit: ") + safeName);
                return;
            }
            try {
                Path dir = targetDirSupplier.get();
                Files.createDirectories(dir);
                Path dest = uniquePath(dir, safeName);
                BufferedOutputStream out = new BufferedOutputStream(new FileOutputStream(dest.toFile()));
                incomingSessions.put(fileId, new IncomingSession(safeName, expectedBytes, dest, out));
                listener.onTransferStarted(safeName, expectedBytes);
            } catch (Exception ex) {
                listener.onTransferError(Language.text("Dosya alınamadı: ", "Cannot receive file: ") + ex.getMessage());
            }
        });
    }

    public void handleChunk(String payload) {
        if (payload == null) {
            return;
        }
        int sep = payload.indexOf('|');
        if (sep <= 0) {
            return;
        }
        String fileId = payload.substring(0, sep).trim();
        if (fileId.isEmpty()) {
            return;
        }
        String b64 = payload.substring(sep + 1);

        submitTask(() -> {
            IncomingSession session = incomingSessions.get(fileId);
            if (session == null) {
                return;
            }
            try {
                byte[] bytes = Base64.getDecoder().decode(b64);
                if (session.receivedBytes + bytes.length > MAX_FILE_BYTES) {
                    throw new IOException(Language.text("Dosya boyutu izin verilen sınırı (2 GB) aştı.", "File exceeds the 2 GB limit."));
                }
                session.outputStream.write(bytes);
                session.receivedBytes += bytes.length;
                long now = System.currentTimeMillis();
                if (now - session.lastProgressUiMs >= 120L) {
                    session.lastProgressUiMs = now;
                    int pct = session.totalBytes <= 0
                            ? 0
                            : (int) Math.min(100, (session.receivedBytes * 100L) / session.totalBytes);
                    listener.onTransferProgress(session.fileName, session.receivedBytes, session.totalBytes, pct);
                }
            } catch (Exception ex) {
                incomingSessions.remove(fileId);
                closeQuietly(session.outputStream);
                deleteQuietly(session.destPath);
                listener.onTransferError(Language.text("Dosya alma hatası: ", "File receive error: ") + ex.getMessage());
            }
        });
    }

    public void handleEnd(String payload) {
        handleEnd(payload, (id, saved) -> {});
    }

    public void handleEnd(String payload, java.util.function.BiConsumer<String, Boolean> receipt) {
        String fileId = payload == null ? "" : payload.trim();
        if (fileId.isEmpty()) {
            return;
        }
        submitTask(() -> {
            IncomingSession session = incomingSessions.remove(fileId);
            if (session == null) {
                receipt.accept(fileId, false);
                return;
            }
            boolean ok = false;
            try (var stream = session.outputStream) {
                if (session.totalBytes > 0 && session.receivedBytes != session.totalBytes) {
                    throw new IOException(Language.text("Dosya beklenen boyutta alınamadı.", "Unexpected file size."));
                }
                stream.flush();
                ok = true;
            } catch (IOException ex) {
                ok = false;
                deleteQuietly(session.destPath);
            }
            receipt.accept(fileId, ok);
            listener.onTransferCompleted(session.fileName, session.receivedBytes, session.destPath, ok);
        });
    }

    public void cancelAll() {
        submitTask(() -> {
            if (incomingSessions.isEmpty()) {
                return;
            }
            cleanupAllActiveSessions();
            listener.onTransfersCanceled();
        });
    }

    public void shutdown() {
        submitTask(this::cleanupAllActiveSessions);
        receiveExecutor.shutdown();
    }

    private void submitTask(Runnable task) {
        if (receiveExecutor.isShutdown()) {
            return;
        }
        try {
            receiveExecutor.submit(task);
        } catch (RejectedExecutionException ignored) {
        }
    }

    private void cleanupAllActiveSessions() {
        for (IncomingSession session : incomingSessions.values()) {
            closeQuietly(session.outputStream);
            deleteQuietly(session.destPath);
        }
        incomingSessions.clear();
    }

    public static Path resolveIncomingDir() {
        Path cached = cachedIncomingDir;
        if (cached != null) {
            return cached;
        }
        Path resolved = computeIncomingDir();
        cachedIncomingDir = resolved;
        return resolved;
    }

    private static Path computeIncomingDir() {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        if (os.contains("linux")) {
            try {
                Process p = new ProcessBuilder("xdg-user-dir", "DOWNLOAD").redirectErrorStream(true).start();
                try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                    String line = r.readLine();
                    if (p.waitFor(2, TimeUnit.SECONDS) && p.exitValue() == 0 && line != null && !line.isBlank()) {
                        Path xdg = Path.of(line.trim());
                        if (xdg.isAbsolute()) {
                            return xdg.resolve("AgaBridge");
                        }
                    }
                }
            } catch (Exception ignored) {
            }
        }
        if (os.contains("win")) {
            Path winDownloads = resolveWindowsDownloadsDir();
            if (winDownloads != null) {
                return winDownloads.resolve("AgaBridge");
            }
        }
        Path home = Path.of(System.getProperty("user.home"));
        Path downloads = home.resolve("Downloads");
        if (!Files.isDirectory(downloads)) {
            Path trDownloads = home.resolve("İndirilenler");
            if (Files.isDirectory(trDownloads)) {
                downloads = trDownloads;
            }
        }
        return downloads.resolve("AgaBridge");
    }

    private static Path resolveWindowsDownloadsDir() {
        try {
            Process p = new ProcessBuilder(
                    "reg.exe", "query",
                    "HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\Explorer\\User Shell Folders",
                    "/v", "{374DE290-123F-4565-9164-39C4925E467B}"
            ).redirectErrorStream(true).start();
            try (BufferedReader r = new BufferedReader(
                    new InputStreamReader(p.getInputStream(), Charset.defaultCharset()))) {
                String line;
                while ((line = r.readLine()) != null) {
                    if (line.contains("{374DE290-123F-4565-9164-39C4925E467B}")) {
                        String[] parts = line.trim().split("\\s{2,}");
                        if (parts.length >= 3) {
                            String raw = parts[parts.length - 1].trim();
                            String userProfile = System.getenv("USERPROFILE");
                            if (userProfile != null && !userProfile.isBlank()) {
                                raw = raw.replace("%USERPROFILE%", userProfile).replace("%userprofile%", userProfile);
                            }
                            if (!raw.isBlank() && !raw.contains("%")) {
                                Path path = Path.of(raw);
                                if (path.isAbsolute()) {
                                    return path;
                                }
                            }
                        }
                    }
                }
            }
            if (!p.waitFor(3, TimeUnit.SECONDS)) {
                p.destroyForcibly();
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    public static Path uniquePath(Path dir, String fileName) throws IOException {
        Path normalizedDir = dir.toAbsolutePath().normalize();
        Path candidate = normalizedDir.resolve(fileName).normalize();
        if (!candidate.startsWith(normalizedDir) || candidate.equals(normalizedDir)) {
            throw new IOException(Language.text("Geçersiz dosya yolu: ", "Invalid file path: ") + fileName);
        }
        if (!Files.exists(candidate)) {
            return candidate;
        }
        int dot = fileName.lastIndexOf('.');
        String base = dot > 0 ? fileName.substring(0, dot) : fileName;
        String ext = dot > 0 ? fileName.substring(dot) : "";
        for (int i = 1; i < 10_000; i++) {
            Path alt = normalizedDir.resolve(base + " (" + i + ")" + ext).normalize();
            if (alt.startsWith(normalizedDir) && !Files.exists(alt)) {
                return alt;
            }
        }
        Path timed = normalizedDir.resolve(System.currentTimeMillis() + "_" + fileName).normalize();
        if (!timed.startsWith(normalizedDir)) {
            throw new IOException(Language.text("Geçersiz dosya yolu: ", "Invalid file path: ") + fileName);
        }
        return timed;
    }

    public static String sanitizeFileName(String raw) {
        if (raw == null || raw.isBlank()) {
            return "dosya_" + System.currentTimeMillis();
        }
        String clean = raw.replace('\\', '/');
        int slash = clean.lastIndexOf('/');
        if (slash >= 0) {
            clean = clean.substring(slash + 1);
        }
        clean = clean.replaceAll("[\\x00-\\x1F\\x7F]", "_")
                .replaceAll("[\\\\/:*?\"<>|]", "_")
                .trim();
        while (clean.endsWith(".") || clean.endsWith(" ")) {
            clean = clean.substring(0, clean.length() - 1).trim();
        }
        while (clean.startsWith(".")) {
            clean = clean.substring(1).trim();
        }
        if (clean.isEmpty()) {
            return "dosya_" + System.currentTimeMillis();
        }

        int dot = clean.indexOf('.');
        String base = (dot >= 0 ? clean.substring(0, dot) : clean).toUpperCase(Locale.ROOT);
        if (WINDOWS_RESERVED_NAMES.contains(base)) {
            clean = "_" + clean;
        }

        if (clean.length() > MAX_FILENAME_CHARS) {
            int lastDot = clean.lastIndexOf('.');
            if (lastDot > 0 && clean.length() - lastDot <= 24) {
                String ext = clean.substring(lastDot);
                int maxBase = MAX_FILENAME_CHARS - ext.length();
                clean = clean.substring(0, Math.max(1, maxBase)) + ext;
            } else {
                clean = clean.substring(0, MAX_FILENAME_CHARS);
            }
        }
        return clean;
    }

    private static void closeQuietly(BufferedOutputStream out) {
        if (out != null) {
            try {
                out.close();
            } catch (IOException ignored) {
            }
        }
    }

    private static void deleteQuietly(Path path) {
        if (path != null) {
            try {
                Files.deleteIfExists(path);
            } catch (IOException ignored) {
            }
        }
    }
}
