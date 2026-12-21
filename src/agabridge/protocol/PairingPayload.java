package agabridge.protocol;

import agabridge.Language;

import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * QR kod icinde tasinacak eslestirme verisini temsil eder.
 */
public record PairingPayload(
        int version,
        String host,
        int port,
        String pairingCode,
        String token,
        String deviceName
) {
    public String toQrUri() {
        return ProtocolConstants.URI_SCHEME
                + "?v=" + version
                + "&host=" + encode(host)
                + "&port=" + port
                + "&code=" + encode(pairingCode)
                + "&token=" + encode(token)
                + "&name=" + encode(deviceName);
    }

    public String toBluetoothQrUri(String btMacAddress) {
        String safeMac = btMacAddress == null ? "" : btMacAddress.trim().toUpperCase(Locale.ROOT);
        return ProtocolConstants.URI_SCHEME
                + "?v=" + version
                + "&mode=bt"
                + "&bt=" + encode(safeMac)
                + "&code=" + encode(pairingCode)
                + "&token=" + encode(token)
                + "&name=" + encode(deviceName);
    }

    public static PairingPayload parseQrUri(String uri) {
        if (uri == null || !uri.startsWith(ProtocolConstants.URI_SCHEME + "?")) {
            throw new IllegalArgumentException(Language.text("Gecersiz eslestirme URI formati.", "Invalid pairing URI."));
        }
        String query = uri.substring((ProtocolConstants.URI_SCHEME + "?").length());
        Map<String, String> params = new LinkedHashMap<>();
        for (String pair : query.split("&")) {
            int eq = pair.indexOf('=');
            if (eq > 0) {
                String k = decode(pair.substring(0, eq));
                String v = decode(pair.substring(eq + 1));
                params.put(k, v);
            }
        }
        int version = Integer.parseInt(params.getOrDefault("v", "1"));
        String host = requireNonBlank(params.get("host"), "host");
        int port = Integer.parseInt(requireNonBlank(params.get("port"), "port"));
        String code = requireNonBlank(params.get("code"), "code");
        String token = requireNonBlank(params.get("token"), "token");
        String name = params.getOrDefault("name", "Masaüstü-PC");
        return new PairingPayload(version, host, port, code, token, name);
    }

    private static String requireNonBlank(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(Language.text("Eksik eslestirme alani: ", "Missing pairing field: ") + field);
        }
        return value;
    }

    private static String encode(String value) {
        return URLEncoder.encode(value == null ? "" : value, StandardCharsets.UTF_8);
    }

    private static String decode(String value) {
        return URLDecoder.decode(value, StandardCharsets.UTF_8);
    }
}
