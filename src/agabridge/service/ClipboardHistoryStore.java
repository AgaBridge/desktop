package agabridge.service;

import agabridge.model.ClipboardItem;
import agabridge.model.ClipboardItem.Source;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Pano gecmisini (~/.agabridge/history.jsonl) satir bazli JSON olarak kalici saklar.
 */
public class ClipboardHistoryStore {
    private final Path historyPath;

    public ClipboardHistoryStore() {
        this(Path.of(System.getProperty("user.home"), ".agabridge", "history.jsonl"));
    }

    public ClipboardHistoryStore(Path historyPath) {
        this.historyPath = historyPath;
    }

    public List<ClipboardItem> load() {
        List<ClipboardItem> items = new ArrayList<>();
        if (!Files.exists(historyPath)) {
            return items;
        }
        try {
            List<String> lines = Files.readAllLines(historyPath, StandardCharsets.UTF_8);
            for (String line : lines) {
                if (line == null || line.isBlank()) {
                    continue;
                }
                ClipboardItem item = parseLine(line);
                if (item != null) {
                    items.add(item);
                }
            }
        } catch (IOException ignored) {
        }
        return items;
    }

    public void save(List<ClipboardItem> items) {
        try {
            Path parent = historyPath.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
                SecureFilePermissions.restrictDirectoryToOwner(parent);
            }
            List<String> lines = new ArrayList<>(items.size());
            for (ClipboardItem item : items) {
                lines.add(toJsonLine(item));
            }
            Files.write(historyPath, lines, StandardCharsets.UTF_8);
            SecureFilePermissions.restrictFileToOwner(historyPath);
        } catch (IOException ignored) {
        }
    }

    private static String toJsonLine(ClipboardItem item) {
        return "{"
                + "\"source\":\"" + item.source().name() + "\","
                + "\"epochMs\":" + item.epochMs() + ","
                + "\"synced\":" + item.synced() + ","
                + "\"content\":\"" + escapeJson(item.content()) + "\""
                + "}";
    }

    private static ClipboardItem parseLine(String line) {
        try {
            String srcRaw = extractString(line, "source");
            Source source = Source.valueOf(srcRaw);
            long epochMs = extractLong(line, "epochMs", System.currentTimeMillis());
            boolean synced = extractBoolean(line, "synced", true);
            String content = extractString(line, "content");
            if (content.isBlank()) {
                return null;
            }
            return new ClipboardItem(content, source, epochMs, synced);
        } catch (Exception ex) {
            return null;
        }
    }

    private static String extractString(String json, String key) {
        String pattern = "\"" + key + "\":\"";
        int start = json.indexOf(pattern);
        if (start < 0) {
            return "";
        }
        int i = start + pattern.length();
        StringBuilder sb = new StringBuilder();
        while (i < json.length()) {
            char c = json.charAt(i);
            if (c == '"') {
                return sb.toString();
            }
            if (c == '\\' && i + 1 < json.length()) {
                char esc = json.charAt(++i);
                switch (esc) {
                    case '"', '\\', '/' -> sb.append(esc);
                    case 'b' -> sb.append('\b');
                    case 'f' -> sb.append('\f');
                    case 'n' -> sb.append('\n');
                    case 'r' -> sb.append('\r');
                    case 't' -> sb.append('\t');
                    case 'u' -> {
                        if (i + 4 < json.length()) {
                            sb.append((char) Integer.parseInt(json.substring(i + 1, i + 5), 16));
                            i += 4;
                        }
                    }
                    default -> sb.append(esc);
                }
            } else {
                sb.append(c);
            }
            i++;
        }
        return sb.toString();
    }

    private static long extractLong(String json, String key, long fallback) {
        String pattern = "\"" + key + "\":";
        int start = json.indexOf(pattern);
        if (start < 0) {
            return fallback;
        }
        int i = start + pattern.length();
        StringBuilder num = new StringBuilder();
        while (i < json.length() && Character.isDigit(json.charAt(i))) {
            num.append(json.charAt(i++));
        }
        return num.isEmpty() ? fallback : Long.parseLong(num.toString());
    }

    private static boolean extractBoolean(String json, String key, boolean fallback) {
        String pattern = "\"" + key + "\":";
        int start = json.indexOf(pattern);
        if (start < 0) {
            return fallback;
        }
        String rest = json.substring(start + pattern.length()).trim();
        if (rest.startsWith("true")) {
            return true;
        }
        if (rest.startsWith("false")) {
            return false;
        }
        return fallback;
    }

    private static String escapeJson(String value) {
        if (value == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\b' -> sb.append("\\b");
                case '\f' -> sb.append("\\f");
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
