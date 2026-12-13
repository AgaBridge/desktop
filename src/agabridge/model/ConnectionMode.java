package agabridge.model;

/**
 * Desteklenen cihaz baglanti yontemleri.
 */
public enum ConnectionMode {
    QR_WIFI("Yerel Ağ"),
    BLUETOOTH("Bluetooth");

    private final String label;

    ConnectionMode(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
