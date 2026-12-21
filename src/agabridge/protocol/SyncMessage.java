package agabridge.protocol;

import agabridge.Language;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Cihazlar arasi gonderilecek mesaj zarfi (ek kutuphanesiz JSON serilestirmeli).
 */
public record SyncMessage(
        Type type,
        String id,
        String senderDevice,
        String token,
        String payload,
        long timestampEpochMs
) {
    public enum Type {
        KEY_EXCHANGE,
        PAIR_REQUEST,
        PAIR_OK,
        PAIR_REJECT,
        CLIP_TEXT,
        FILE_START,
        FILE_CHUNK,
        FILE_END,
        FILE_RESULT,
        MOUSE_EVENT,
        MOUSE_STATE,
        KEY_EVENT,
        GAMEPAD_EVENT,
        GAMEPAD_STATE,
        NOTIFICATION,
        BATTERY_STATE,
        MEDIA_STATE,
        MEDIA_COMMAND,
        SCREEN_CONTROL,
        SCREEN_TOUCH,
        SCREEN_STREAM,
        PING,
        PONG,
        DISCONNECT
    }

    public static SyncMessage create(Type type, String senderDevice, String token, String payload) {
        return create(type, senderDevice, token, payload, System.currentTimeMillis());
    }

    public static SyncMessage create(Type type, String senderDevice, String token, String payload, long timestampEpochMs) {
        return new SyncMessage(
                type,
                UUID.randomUUID().toString(),
                senderDevice == null ? "" : senderDevice,
                token == null ? "" : token,
                payload == null ? "" : payload,
                timestampEpochMs
        );
    }

    public String toJson() {
        return "{"
                + "\"type\":\"" + escapeJson(type.name()) + "\","
                + "\"id\":\"" + escapeJson(id) + "\","
                + "\"senderDevice\":\"" + escapeJson(senderDevice) + "\","
                + "\"token\":\"" + escapeJson(token) + "\","
                + "\"payload\":\"" + escapeJson(payload) + "\","
                + "\"timestampEpochMs\":" + timestampEpochMs
                + "}";
    }

    public static SyncMessage fromJson(String json) {
        if (json == null || json.isBlank()) {
            throw new IllegalArgumentException(Language.text("Bos JSON mesaji.", "Empty JSON message."));
        }
        String trimmed = json.trim();
        if (!trimmed.startsWith("{") || !trimmed.endsWith("}")) {
            throw new IllegalArgumentException(Language.text("Gecersiz JSON nesnesi.", "Invalid JSON object."));
        }
        Map<String, String> fields = parseFlatJsonObject(trimmed);
        Type type = Type.valueOf(fields.getOrDefault("type", ""));
        String id = fields.getOrDefault("id", "");
        String sender = fields.getOrDefault("senderDevice", "");
        String token = fields.getOrDefault("token", "");
        String payload = fields.getOrDefault("payload", "");
        long ts = Long.parseLong(fields.getOrDefault("timestampEpochMs", "0"));
        return new SyncMessage(type, id, sender, token, payload, ts);
    }

    private static Map<String, String> parseFlatJsonObject(String json) {
        Map<String, String> result = new LinkedHashMap<>();
        int i = 1;
        int len = json.length() - 1;

        while (i < len) {
            i = skipWhitespaceAndCommas(json, i, len);
            if (i >= len) {
                break;
            }
            if (json.charAt(i) != '"') {
                throw new IllegalArgumentException(Language.text("JSON anahtar baslangici bekleniyordu.", "Expected a JSON key."));
            }
            ParsedToken keyToken = readString(json, i);
            i = skipWhitespace(json, keyToken.nextIndex(), len);
            if (i >= len || json.charAt(i) != ':') {
                throw new IllegalArgumentException(Language.text("':' bekleniyordu.", "Expected a colon."));
            }
            i = skipWhitespace(json, i + 1, len);
            if (i >= len) {
                throw new IllegalArgumentException(Language.text("Deger eksik.", "Missing value."));
            }
            if (json.charAt(i) == '"') {
                ParsedToken valToken = readString(json, i);
                result.put(keyToken.value(), valToken.value());
                i = valToken.nextIndex();
            } else {
                int start = i;
                while (i < len && json.charAt(i) != ',' && !Character.isWhitespace(json.charAt(i))) {
                    i++;
                }
                result.put(keyToken.value(), json.substring(start, i));
            }
        }
        return result;
    }

    private static int skipWhitespaceAndCommas(String s, int i, int len) {
        while (i < len && (Character.isWhitespace(s.charAt(i)) || s.charAt(i) == ',')) {
            i++;
        }
        return i;
    }

    private static int skipWhitespace(String s, int i, int len) {
        while (i < len && Character.isWhitespace(s.charAt(i))) {
            i++;
        }
        return i;
    }

    private static ParsedToken readString(String s, int startQuote) {
        StringBuilder sb = new StringBuilder();
        int i = startQuote + 1;
        while (i < s.length()) {
            char c = s.charAt(i);
            if (c == '"') {
                return new ParsedToken(sb.toString(), i + 1);
            }
            if (c == '\\') {
                i++;
                if (i >= s.length()) {
                    throw new IllegalArgumentException(Language.text("Tamamlanmamis kacis dizisi.", "Incomplete escape sequence."));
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
                            throw new IllegalArgumentException(Language.text("Gecersiz unicode kacisi.", "Invalid Unicode escape."));
                        }
                        int codePoint = Integer.parseInt(s.substring(i + 1, i + 5), 16);
                        sb.append((char) codePoint);
                        i += 4;
                    }
                    default -> throw new IllegalArgumentException(Language.text("Bilinmeyen kacis karakteri: \\", "Unknown escape character: \\") + esc);
                }
            } else {
                sb.append(c);
            }
            i++;
        }
        throw new IllegalArgumentException(Language.text("Kapanmamis JSON metni.", "Unterminated JSON string."));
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

    private record ParsedToken(String value, int nextIndex) {
    }
}
