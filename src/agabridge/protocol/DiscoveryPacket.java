package agabridge.protocol;

import agabridge.Language;

/**
 * KDE Connect benzeri yerel ag UDP kesif paketi olusturucu ve cozumleyicisi.
 * Yalnızca cihaz adi, IP ve TCP portunu tasir; guvenlik token'i asla UDP ile yayinlanmaz.
 */
public record DiscoveryPacket(
        String kind,
        int version,
        String deviceName,
        String host,
        int tcpPort
) {
    public static final String KIND_ANNOUNCE = "ANNOUNCE";
    public static final String KIND_PROBE = "PROBE";

    public static DiscoveryPacket announce(String deviceName, String host, int tcpPort) {
        return new DiscoveryPacket(KIND_ANNOUNCE, ProtocolConstants.PROTOCOL_VERSION, deviceName, host, tcpPort);
    }

    public static DiscoveryPacket probe(String deviceName) {
        return new DiscoveryPacket(KIND_PROBE, ProtocolConstants.PROTOCOL_VERSION, deviceName, "", 0);
    }

    public String toJson() {
        return "{"
                + "\"app\":\"agabridge\","
                + "\"kind\":\"" + escape(kind) + "\","
                + "\"v\":" + version + ","
                + "\"deviceName\":\"" + escape(deviceName) + "\","
                + "\"host\":\"" + escape(host) + "\","
                + "\"tcpPort\":" + tcpPort
                + "}";
    }

    public static DiscoveryPacket fromJson(String json) {
        if (json == null || !json.contains("\"app\":\"agabridge\"")) {
            throw new IllegalArgumentException(Language.text("Gecersiz kesif paketi.", "Invalid discovery packet."));
        }
        String kind = extractString(json, "kind");
        String deviceName = extractString(json, "deviceName");
        String host = extractString(json, "host");
        int version = extractInt(json, "v", ProtocolConstants.PROTOCOL_VERSION);
        int tcpPort = extractInt(json, "tcpPort", ProtocolConstants.DEFAULT_PORT);
        if (kind.isEmpty()) {
            throw new IllegalArgumentException(Language.text("Kesif paketinde kind alani eksik.", "Missing discovery packet kind."));
        }
        return new DiscoveryPacket(kind, version, deviceName, host, tcpPort);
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
                char next = json.charAt(++i);
                switch (next) {
                    case '"', '\\', '/' -> sb.append(next);
                    case 'n' -> sb.append('\n');
                    case 'r' -> sb.append('\r');
                    case 't' -> sb.append('\t');
                    default -> sb.append(next);
                }
            } else {
                sb.append(c);
            }
            i++;
        }
        return "";
    }

    private static int extractInt(String json, String key, int fallback) {
        String pattern = "\"" + key + "\":";
        int start = json.indexOf(pattern);
        if (start < 0) {
            return fallback;
        }
        int i = start + pattern.length();
        StringBuilder num = new StringBuilder();
        while (i < json.length()) {
            char c = json.charAt(i);
            if (Character.isDigit(c)) {
                num.append(c);
                i++;
            } else {
                break;
            }
        }
        if (num.isEmpty()) {
            return fallback;
        }
        return Integer.parseInt(num.toString());
    }

    private static String escape(String s) {
        if (s == null) {
            return "";
        }
        return s.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
