package agabridge.service;

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.URLConnection;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageOutputStream;

/**
 * Linux MPRIS2 (D-Bus) uzerinden bilgisayarda calan muzik/medya bilgisini (baslik, sanatci, album,
 * sure, konum ve album kapagi) okur ve oynatma/sarma komutlarini iletir.
 */
public final class DesktopMediaService {
    private static final Pattern BUS_NAME_PATTERN = Pattern.compile("['\"](org\\.mpris\\.MediaPlayer2\\.[^'\"]+)['\"]");
    private static final Pattern INT64_PATTERN = Pattern.compile("(?:int64|uint64)\\s+(-?\\d+)");

    private final BooleanSupplier isConnectedSupplier;
    private final Consumer<String> onMediaStateJson;
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "agabridge-media-monitor");
        t.setDaemon(true);
        return t;
    });

    private volatile String activeBusName = "";
    private volatile String activeTrackId = "";
    private volatile String lastSentSignature = "";
    private volatile String cachedArtUrl = "";
    private volatile String cachedArtB64 = "";
    private volatile String lastSentArtKey = "";
    private volatile long lastPositionSentMs = -1L;
    private volatile long lastPollTimeMs = 0L;
    private volatile boolean started = false;

    public DesktopMediaService(BooleanSupplier isConnectedSupplier, Consumer<String> onMediaStateJson) {
        this.isConnectedSupplier = isConnectedSupplier;
        this.onMediaStateJson = onMediaStateJson;
    }

    public void start() {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        if (!os.contains("linux") || started) {
            return;
        }
        started = true;
        scheduler.scheduleWithFixedDelay(this::pollSafely, 1200, 2000, TimeUnit.MILLISECONDS);
    }

    public void pushCurrentStateNow() {
        if (!started) {
            return;
        }
        lastSentSignature = "";
        lastSentArtKey = "";
        scheduler.execute(this::pollSafely);
    }

    public void handleCommand(String command) {
        if (command == null || command.isBlank()) {
            return;
        }
        final String trimmed = command.trim();
        scheduler.execute(() -> {
            String bus = activeBusName;
            if (bus == null || bus.isEmpty()) {
                List<String> players = listMprisPlayers();
                if (!players.isEmpty()) {
                    bus = players.get(0);
                    activeBusName = bus;
                }
            }
            if (bus == null || bus.isEmpty()) {
                return;
            }
            if (trimmed.toUpperCase(Locale.ROOT).startsWith("SEEK:")) {
                try {
                    long targetMs = Long.parseLong(trimmed.substring(5).trim());
                    long targetMicros = Math.max(0L, targetMs) * 1000L;
                    String trackId = activeTrackId;
                    if (trackId != null && !trackId.isEmpty()) {
                        runGdbus(
                                "gdbus", "call", "--session",
                                "--dest", bus,
                                "--object-path", "/org/mpris/MediaPlayer2",
                                "--method", "org.mpris.MediaPlayer2.Player.SetPosition",
                                trackId,
                                String.valueOf(targetMicros)
                        );
                    }
                } catch (NumberFormatException ignored) {
                }
                lastSentSignature = "";
                scheduler.schedule(this::pollSafely, 250, TimeUnit.MILLISECONDS);
                return;
            }

            String method = switch (trimmed.toUpperCase(Locale.ROOT)) {
                case "PLAY_PAUSE" -> "PlayPause";
                case "NEXT" -> "Next";
                case "PREVIOUS" -> "Previous";
                default -> "";
            };
            if (method.isEmpty()) {
                return;
            }
            runGdbus(
                    "gdbus", "call", "--session",
                    "--dest", bus,
                    "--object-path", "/org/mpris/MediaPlayer2",
                    "--method", "org.mpris.MediaPlayer2.Player." + method
            );
            lastSentSignature = "";
            scheduler.schedule(this::pollSafely, 250, TimeUnit.MILLISECONDS);
        });
    }

    public void stop() {
        scheduler.shutdownNow();
    }

    private void pollSafely() {
        try {
            if (!isConnectedSupplier.getAsBoolean()) {
                lastSentSignature = "";
                lastSentArtKey = "";
                return;
            }
            queryAndEmitIfNeeded();
        } catch (Exception ignored) {
        }
    }

    private void queryAndEmitIfNeeded() {
        List<String> players = listMprisPlayers();
        if (players.isEmpty()) {
            activeBusName = "";
            activeTrackId = "";
            emitInactiveIfNeeded();
            return;
        }

        String chosenBus = "";
        String chosenStatus = "";
        for (String bus : players) {
            String status = readPlaybackStatus(bus);
            if ("Playing".equalsIgnoreCase(status)) {
                chosenBus = bus;
                chosenStatus = "Playing";
                break;
            }
            if (chosenBus.isEmpty() && "Paused".equalsIgnoreCase(status)) {
                chosenBus = bus;
                chosenStatus = "Paused";
            }
        }
        if (chosenBus.isEmpty()) {
            activeBusName = "";
            activeTrackId = "";
            emitInactiveIfNeeded();
            return;
        }
        activeBusName = chosenBus;

        String metaRaw = runGdbus(
                "gdbus", "call", "--session",
                "--dest", chosenBus,
                "--object-path", "/org/mpris/MediaPlayer2",
                "--method", "org.freedesktop.DBus.Properties.Get",
                "org.mpris.MediaPlayer2.Player", "Metadata"
        );
        String title = extractMetadataString(metaRaw, "xesam:title");
        String artist = extractMetadataArtist(metaRaw);
        String album = extractMetadataString(metaRaw, "xesam:album");
        String artUrl = extractMetadataString(metaRaw, "mpris:artUrl");
        activeTrackId = extractTrackId(metaRaw);
        long durationMs = extractMetadataInt64(metaRaw, "mpris:length") / 1000L;
        if (durationMs < 0) {
            durationMs = 0;
        }
        long positionMs = readPositionMs(chosenBus);
        if (durationMs > 0 && positionMs > durationMs) {
            positionMs = durationMs;
        }

        String identityRaw = runGdbus(
                "gdbus", "call", "--session",
                "--dest", chosenBus,
                "--object-path", "/org/mpris/MediaPlayer2",
                "--method", "org.freedesktop.DBus.Properties.Get",
                "org.mpris.MediaPlayer2", "Identity"
        );
        String player = extractFirstGVariantString(identityRaw, 0);
        if (player.isEmpty()) {
            player = chosenBus.replace("org.mpris.MediaPlayer2.", "");
            int dot = player.indexOf('.');
            if (dot > 0) {
                player = player.substring(0, dot);
            }
        }

        boolean playing = "Playing".equalsIgnoreCase(chosenStatus);
        boolean active = playing || "Paused".equalsIgnoreCase(chosenStatus) || !title.isEmpty();

        String artB64 = resolveArtBase64(artUrl);
        String artKey = artUrl + "|" + artB64.length();
        boolean artSame = artKey.equals(lastSentArtKey);

        long now = System.currentTimeMillis();
        long expectedPos = playing && lastPositionSentMs >= 0
                ? lastPositionSentMs + Math.max(0L, now - lastPollTimeMs)
                : lastPositionSentMs;
        boolean significantSeek = Math.abs(positionMs - expectedPos) > 2500L;

        String sig = active + "|" + playing + "|" + title + "|" + artist + "|" + album + "|" + player + "|" + durationMs + "|" + artKey;
        if (!sig.equals(lastSentSignature) || significantSeek) {
            lastSentSignature = sig;
            lastSentArtKey = artKey;
            lastPositionSentMs = positionMs;
            lastPollTimeMs = now;
            String json = buildJson(active, playing, title, artist, album, player, durationMs, positionMs, artSame ? null : artB64, artSame);
            onMediaStateJson.accept(json);
        } else if (playing) {
            lastPositionSentMs = positionMs;
            lastPollTimeMs = now;
        }
    }

    private void emitInactiveIfNeeded() {
        String sig = "INACTIVE";
        if (!sig.equals(lastSentSignature)) {
            lastSentSignature = sig;
            lastSentArtKey = "";
            lastPositionSentMs = -1L;
            onMediaStateJson.accept(buildJson(false, false, "", "", "", "", 0L, 0L, "", false));
        }
    }

    private String resolveArtBase64(String artUrl) {
        if (artUrl == null || artUrl.isBlank()) {
            cachedArtUrl = "";
            cachedArtB64 = "";
            return "";
        }
        if (artUrl.equals(cachedArtUrl)) {
            return cachedArtB64;
        }
        try {
            BufferedImage img = null;
            if (artUrl.startsWith("file://")) {
                Path p = Path.of(URI.create(artUrl));
                if (Files.isRegularFile(p)) {
                    img = ImageIO.read(p.toFile());
                }
            } else if (artUrl.startsWith("http://") || artUrl.startsWith("https://")) {
                URLConnection conn = URI.create(artUrl).toURL().openConnection();
                conn.setConnectTimeout(1500);
                conn.setReadTimeout(2000);
                try (InputStream in = conn.getInputStream()) {
                    img = ImageIO.read(in);
                }
            }
            if (img != null) {
                cachedArtUrl = artUrl;
                cachedArtB64 = encodeThumbnailJpegBase64(img, 128);
                return cachedArtB64;
            }
        } catch (Exception ignored) {
        }
        cachedArtUrl = artUrl;
        cachedArtB64 = "";
        return "";
    }

    private static String encodeThumbnailJpegBase64(BufferedImage src, int targetSize) throws Exception {
        int sw = src.getWidth();
        int sh = src.getHeight();
        int side = Math.min(sw, sh);
        int sx = (sw - side) / 2;
        int sy = (sh - side) / 2;

        BufferedImage out = new BufferedImage(targetSize, targetSize, BufferedImage.TYPE_INT_RGB);
        Graphics2D g2 = out.createGraphics();
        g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g2.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        g2.drawImage(src, 0, 0, targetSize, targetSize, sx, sy, sx + side, sy + side, null);
        g2.dispose();

        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        Iterator<ImageWriter> writers = ImageIO.getImageWritersByFormatName("jpg");
        if (writers.hasNext()) {
            ImageWriter writer = writers.next();
            try (ImageOutputStream ios = ImageIO.createImageOutputStream(baos)) {
                writer.setOutput(ios);
                ImageWriteParam param = writer.getDefaultWriteParam();
                if (param.canWriteCompressed()) {
                    param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
                    param.setCompressionQuality(0.76f);
                }
                writer.write(null, new IIOImage(out, null, null), param);
            } finally {
                writer.dispose();
            }
        } else {
            ImageIO.write(out, "jpg", baos);
        }
        return Base64.getEncoder().encodeToString(baos.toByteArray());
    }

    private List<String> listMprisPlayers() {
        String out = runGdbus(
                "gdbus", "call", "--session",
                "--dest", "org.freedesktop.DBus",
                "--object-path", "/org/freedesktop/DBus",
                "--method", "org.freedesktop.DBus.ListNames"
        );
        List<String> result = new ArrayList<>();
        Matcher m = BUS_NAME_PATTERN.matcher(out);
        while (m.find()) {
            result.add(m.group(1));
        }
        return result;
    }

    private String readPlaybackStatus(String bus) {
        String out = runGdbus(
                "gdbus", "call", "--session",
                "--dest", bus,
                "--object-path", "/org/mpris/MediaPlayer2",
                "--method", "org.freedesktop.DBus.Properties.Get",
                "org.mpris.MediaPlayer2.Player", "PlaybackStatus"
        );
        return extractFirstGVariantString(out, 0);
    }

    private long readPositionMs(String bus) {
        String out = runGdbus(
                "gdbus", "call", "--session",
                "--dest", bus,
                "--object-path", "/org/mpris/MediaPlayer2",
                "--method", "org.freedesktop.DBus.Properties.Get",
                "org.mpris.MediaPlayer2.Player", "Position"
        );
        Matcher m = INT64_PATTERN.matcher(out);
        if (m.find()) {
            try {
                return Math.max(0L, Long.parseLong(m.group(1)) / 1000L);
            } catch (NumberFormatException ignored) {
            }
        }
        return 0L;
    }

    private static String extractTrackId(String raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        int idx = raw.indexOf("'mpris:trackid':");
        if (idx < 0) {
            idx = raw.indexOf("\"mpris:trackid\":");
        }
        if (idx < 0) {
            return "";
        }
        int lt = raw.indexOf('<', idx + 15);
        if (lt < 0) {
            return "";
        }
        return extractFirstGVariantString(raw, lt + 1);
    }

    private static long extractMetadataInt64(String raw, String key) {
        if (raw == null || raw.isEmpty()) {
            return 0L;
        }
        int idx = raw.indexOf("'" + key + "':");
        if (idx < 0) {
            idx = raw.indexOf("\"" + key + "\":");
        }
        if (idx < 0) {
            return 0L;
        }
        int lt = raw.indexOf('<', idx + key.length() + 2);
        int gt = (lt >= 0) ? raw.indexOf('>', lt) : -1;
        if (lt < 0 || gt < 0) {
            return 0L;
        }
        String chunk = raw.substring(lt + 1, gt);
        Matcher m = INT64_PATTERN.matcher(chunk);
        if (m.find()) {
            try {
                return Long.parseLong(m.group(1));
            } catch (NumberFormatException ignored) {
            }
        }
        // Bazi oynaticilar int64 etiketi olmadan dogrudan sayi yazar: <215000000>
        String digits = chunk.replaceAll("[^0-9]", "");
        if (!digits.isEmpty()) {
            try {
                return Long.parseLong(digits);
            } catch (NumberFormatException ignored) {
            }
        }
        return 0L;
    }

    private static String extractMetadataString(String raw, String key) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        int idx = raw.indexOf("'" + key + "':");
        if (idx < 0) {
            idx = raw.indexOf("\"" + key + "\":");
        }
        if (idx < 0) {
            return "";
        }
        int lt = raw.indexOf('<', idx + key.length() + 2);
        if (lt < 0) {
            return "";
        }
        return extractFirstGVariantString(raw, lt + 1);
    }

    private static String extractMetadataArtist(String raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        int idx = raw.indexOf("'xesam:artist':");
        if (idx < 0) {
            idx = raw.indexOf("\"xesam:artist\":");
        }
        if (idx < 0) {
            return "";
        }
        int openBracket = raw.indexOf('[', idx);
        int closeAngle = raw.indexOf('>', idx);
        if (openBracket < 0 || (closeAngle >= 0 && openBracket > closeAngle)) {
            return "";
        }
        int closeBracket = raw.indexOf(']', openBracket);
        if (closeBracket < 0) {
            return "";
        }
        String inside = raw.substring(openBracket + 1, closeBracket);
        List<String> artists = new ArrayList<>();
        int pos = 0;
        while (pos < inside.length()) {
            char c = inside.charAt(pos);
            if (c == '\'' || c == '"') {
                ParsedGVariant parsed = readQuotedString(inside, pos);
                if (!parsed.value.isBlank()) {
                    artists.add(parsed.value.trim());
                }
                pos = parsed.nextIndex;
            } else {
                pos++;
            }
        }
        return String.join(", ", artists);
    }

    private static String extractFirstGVariantString(String s, int fromIndex) {
        if (s == null || fromIndex < 0 || fromIndex >= s.length()) {
            return "";
        }
        for (int i = fromIndex; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '>' || c == ']') {
                return "";
            }
            if (c == '\'' || c == '"') {
                return readQuotedString(s, i).value.trim();
            }
        }
        return "";
    }

    private static ParsedGVariant readQuotedString(String s, int quoteStart) {
        char quote = s.charAt(quoteStart);
        StringBuilder sb = new StringBuilder();
        int i = quoteStart + 1;
        while (i < s.length()) {
            char c = s.charAt(i);
            if (c == '\\' && i + 1 < s.length()) {
                char next = s.charAt(++i);
                switch (next) {
                    case 'n' -> sb.append('\n');
                    case 'r' -> sb.append('\r');
                    case 't' -> sb.append('\t');
                    default -> sb.append(next);
                }
            } else if (c == quote) {
                return new ParsedGVariant(sb.toString(), i + 1);
            } else {
                sb.append(c);
            }
            i++;
        }
        return new ParsedGVariant(sb.toString(), s.length());
    }

    private record ParsedGVariant(String value, int nextIndex) {
    }

    private static String runGdbus(String... cmd) {
        try {
            Process proc = new ProcessBuilder(cmd).redirectErrorStream(true).start();
            StringBuilder sb = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(proc.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    sb.append(line).append('\n');
                }
            }
            proc.waitFor(1500, TimeUnit.MILLISECONDS);
            return sb.toString();
        } catch (Exception ex) {
            return "";
        }
    }

    private static String buildJson(
            boolean active,
            boolean playing,
            String title,
            String artist,
            String album,
            String player,
            long durationMs,
            long positionMs,
            String artB64,
            boolean artKeep
    ) {
        StringBuilder sb = new StringBuilder(256);
        sb.append('{')
                .append("\"active\":").append(active).append(',')
                .append("\"playing\":").append(playing).append(',')
                .append("\"title\":\"").append(escapeJson(title)).append("\",")
                .append("\"artist\":\"").append(escapeJson(artist)).append("\",")
                .append("\"album\":\"").append(escapeJson(album)).append("\",")
                .append("\"player\":\"").append(escapeJson(player)).append("\",")
                .append("\"durationMs\":").append(Math.max(0L, durationMs)).append(',')
                .append("\"positionMs\":").append(Math.max(0L, positionMs)).append(',')
                .append("\"artKeep\":").append(artKeep);
        if (!artKeep && artB64 != null) {
            sb.append(",\"artB64\":\"").append(artB64).append('"');
        }
        sb.append('}');
        return sb.toString();
    }

    private static String escapeJson(String s) {
        if (s == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder(s.length() + 8);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        return sb.toString();
    }
}
