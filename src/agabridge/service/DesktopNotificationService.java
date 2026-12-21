package agabridge.service;

import agabridge.Language;

import agabridge.protocol.SyncMessage;
import agabridge.ui.AppLogo;
import agabridge.ui.TrayBridge;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Telefondan gelen bildirim ve arama olaylarini masaustu sistem bildirimi olarak gosterir.
 */
public final class DesktopNotificationService {
    private DesktopNotificationService() {
    }

    public record ParsedNotification(String kind, String title, String body, String app) {
    }

    public static ParsedNotification parse(SyncMessage message) {
        String raw = message == null ? "" : message.payload();
        String sender = message == null ? "" : message.senderDevice();
        Map<String, String> fields = parseFlatJson(raw);

        String kind = fields.getOrDefault("kind", "GENERIC");
        String title = fields.getOrDefault("title", "").trim();
        String body = fields.getOrDefault("body", "").trim();
        String app = fields.getOrDefault("app", "").trim();

        if (title.isEmpty()) {
            if ("CALL_RINGING".equals(kind)) {
                title = Language.text("Gelen Arama", "Incoming call");
            } else if ("CALL_MISSED".equals(kind)) {
                title = Language.text("Cevapsız Arama", "Missed call");
            } else {
                title = app.isEmpty() ? Language.text("AgaBridge Bildirimi", "AgaBridge notification") : app;
            }
        }
        if (body.isEmpty()) {
            body = raw == null || raw.isBlank() ? sender : raw;
        }
        return new ParsedNotification(kind, title, body, app);
    }

    public static ParsedNotification showFromSyncMessage(SyncMessage message, TrayBridge trayBridge) {
        ParsedNotification parsed = parse(message);
        String sender = (message != null && message.senderDevice() != null && !message.senderDevice().isBlank())
                ? message.senderDevice()
                : "";
        String fullTitle = parsed.title();
        if ("APP_NOTIFICATION".equals(parsed.kind()) && !parsed.app().isEmpty()
                && !fullTitle.toLowerCase(Locale.ROOT).startsWith(parsed.app().toLowerCase(Locale.ROOT))) {
            fullTitle = parsed.app() + " — " + fullTitle;
        } else if (!sender.isEmpty() && !fullTitle.contains(sender)) {
            fullTitle = fullTitle + " — " + sender;
        }
        show(fullTitle, parsed.body(), "CALL_RINGING".equals(parsed.kind()), trayBridge);
        return parsed;
    }

    public static void show(String title, String body, boolean highPriority, TrayBridge trayBridge) {
        String safeTitle = (title == null || title.isBlank()) ? "AgaBridge" : title.trim();
        String safeBody = (body == null) ? "" : body.trim();

        Thread worker = new Thread(() -> {
            if (tryLinuxNotifySend(safeTitle, safeBody, highPriority)) {
                return;
            }
            if (trayBridge != null && trayBridge.isActive()) {
                trayBridge.showNotification(safeTitle, safeBody);
                return;
            }
            tryWindowsToastFallback(safeTitle, safeBody);
        }, "agabridge-notify");
        worker.setDaemon(true);
        worker.start();
    }

    private static boolean tryLinuxNotifySend(String title, String body, boolean highPriority) {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        if (!os.contains("linux")) {
            return false;
        }
        try {
            Path iconPath = ensureIconPath();
            List<String> cmd = new ArrayList<>();
            cmd.add("notify-send");
            cmd.add("-a");
            cmd.add("AgaBridge");
            cmd.add("-u");
            cmd.add("normal");
            cmd.add("-t");
            cmd.add(highPriority ? "12000" : "7000");
            cmd.add("-h");
            cmd.add("string:desktop-entry:agabridge");
            if (iconPath != null && Files.isRegularFile(iconPath)) {
                cmd.add("-i");
                cmd.add(iconPath.toAbsolutePath().toString());
            }
            cmd.add("--");
            cmd.add(title);
            cmd.add(body);

            Process proc = new ProcessBuilder(cmd).start();
            int exit = proc.waitFor();
            return exit == 0;
        } catch (Exception ex) {
            return false;
        }
    }

    private static boolean tryWindowsToastFallback(String title, String body) {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        if (!os.contains("win")) {
            return false;
        }
        try {
            String escTitle = escapePowerShellSingle(escapeXml(title));
            String escBody = escapePowerShellSingle(escapeXml(body));
            Path logo = ensureIconPath();
            String template = logo == null ? "ToastText02" : "ToastImageAndText02";
            String image = logo == null ? "" : "<image id=\"1\" src=\""
                    + escapePowerShellSingle(escapeXml(logo.toUri().toASCIIString())) + "\"/>";
            String ps = "[Windows.UI.Notifications.ToastNotificationManager, Windows.UI.Notifications, ContentType = WindowsRuntime] | Out-Null; "
                    + "[Windows.Data.Xml.Dom.XmlDocument, Windows.Data.Xml.Dom.XmlDocument, ContentType = WindowsRuntime] | Out-Null; "
                    + "$xml = New-Object Windows.Data.Xml.Dom.XmlDocument; "
                    + "$xml.LoadXml('<toast><visual><binding template=\"" + template + "\">" + image + "<text id=\"1\">" + escTitle
                    + "</text><text id=\"2\">" + escBody + "</text></binding></visual></toast>'); "
                    + "$toast = [Windows.UI.Notifications.ToastNotification]::new($xml); "
                    + "[Windows.UI.Notifications.ToastNotificationManager]::CreateToastNotifier('AgaBridge').Show($toast)";
            Process proc = new ProcessBuilder(
                    "powershell.exe",
                    "-NoProfile",
                    "-WindowStyle", "Hidden",
                    "-ExecutionPolicy", "Bypass",
                    "-Command", ps
            ).redirectErrorStream(true).start();
            boolean finished = proc.waitFor(6, java.util.concurrent.TimeUnit.SECONDS);
            if (!finished) {
                proc.destroyForcibly();
                return false;
            }
            return proc.exitValue() == 0;
        } catch (Exception ignored) {
            return false;
        }
    }

    private static String escapeXml(String s) {
        if (s == null) {
            return "";
        }
        return s.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&apos;");
    }

    private static String escapePowerShellSingle(String s) {
        return s == null ? "" : s.replace("'", "''");
    }

    private static Path ensureIconPath() {
        try {
            return AppLogo.currentIconPath();
        } catch (Exception ignored) {
            return null;
        }
    }

    private static Map<String, String> parseFlatJson(String json) {
        Map<String, String> result = new LinkedHashMap<>();
        if (json == null) {
            return result;
        }
        String trimmed = json.trim();
        if (!trimmed.startsWith("{") || !trimmed.endsWith("}")) {
            return result;
        }
        int i = 1;
        int len = trimmed.length() - 1;
        while (i < len) {
            while (i < len && (Character.isWhitespace(trimmed.charAt(i)) || trimmed.charAt(i) == ',')) {
                i++;
            }
            if (i >= len || trimmed.charAt(i) != '"') {
                break;
            }
            String[] keyRes = readString(trimmed, i);
            if (keyRes == null) {
                break;
            }
            String key = keyRes[0];
            i = Integer.parseInt(keyRes[1]);
            while (i < len && Character.isWhitespace(trimmed.charAt(i))) {
                i++;
            }
            if (i >= len || trimmed.charAt(i) != ':') {
                break;
            }
            i++;
            while (i < len && Character.isWhitespace(trimmed.charAt(i))) {
                i++;
            }
            if (i >= len) {
                break;
            }
            if (trimmed.charAt(i) == '"') {
                String[] valRes = readString(trimmed, i);
                if (valRes == null) {
                    break;
                }
                result.put(key, valRes[0]);
                i = Integer.parseInt(valRes[1]);
            } else {
                int start = i;
                while (i < len && trimmed.charAt(i) != ',' && !Character.isWhitespace(trimmed.charAt(i))) {
                    i++;
                }
                result.put(key, trimmed.substring(start, i));
            }
        }
        return result;
    }

    private static String[] readString(String s, int startQuote) {
        StringBuilder sb = new StringBuilder();
        int i = startQuote + 1;
        while (i < s.length()) {
            char c = s.charAt(i);
            if (c == '"') {
                return new String[]{sb.toString(), String.valueOf(i + 1)};
            }
            if (c == '\\') {
                i++;
                if (i >= s.length()) {
                    return null;
                }
                char esc = s.charAt(i);
                switch (esc) {
                    case '"', '\\', '/' -> sb.append(esc);
                    case 'b' -> sb.append('\b');
                    case 'f' -> sb.append('\f');
                    case 'n' -> sb.append('\n');
                    case 'r' -> sb.append('\r');
                    case 't' -> sb.append('\t');
                    case 'u' -> {
                        if (i + 4 >= s.length()) {
                            return null;
                        }
                        sb.append((char) Integer.parseInt(s.substring(i + 1, i + 5), 16));
                        i += 4;
                    }
                    default -> sb.append(esc);
                }
            } else {
                sb.append(c);
            }
            i++;
        }
        return null;
    }
}
