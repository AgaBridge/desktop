package agabridge.model;

import agabridge.protocol.PairingPayload;
import agabridge.protocol.ProtocolConstants;

/**
 * Aktif baglanti ve eslestirme oturumu durumu.
 */
public record ConnectionState(
        boolean connected,
        String connectedDeviceName,
        ConnectionMode mode,
        PairingPayload pairingPayload
) {
    public static ConnectionState disconnected(ConnectionMode mode, PairingPayload payload) {
        return new ConnectionState(false, "", mode, payload);
    }

    public static ConnectionState initial() {
        PairingPayload empty = new PairingPayload(
                ProtocolConstants.PROTOCOL_VERSION,
                "127.0.0.1",
                ProtocolConstants.DEFAULT_PORT,
                "000-000",
                "",
                "Masaüstü-PC"
        );
        return disconnected(ConnectionMode.QR_WIFI, empty);
    }
}
