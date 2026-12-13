package agabridge.protocol;

/**
 * Masaustu ve mobil uygulama arasindaki ortak protokol sabitleri.
 */
public final class ProtocolConstants {
    public static final int PROTOCOL_VERSION = 1;
    public static final int DEFAULT_PORT = 8765;
    public static final int DISCOVERY_PORT = 8766;
    public static final String URI_SCHEME = "agabridge://pair";
    public static final String BLUETOOTH_SERVICE_UUID = "e4c9f8b0-7d2a-4c3e-9a1b-5f6e7d8c9a0b";
    public static final int MAX_CLIPBOARD_LENGTH = 65_536;

    private ProtocolConstants() {
    }
}
