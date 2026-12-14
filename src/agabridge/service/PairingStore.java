package agabridge.service;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/**
 * Eslestirme kodu ve guvenlik anahtarini (~/.agabridge/pairing.properties) kalici olarak saklar.
 * Masaustu yeniden baslatildiginda telefonun tekrar QR okutmadan otomatik baglanabilmesini saglar.
 */
public class PairingStore {
    public record StoredPairing(String pairingCode, String token, String lastPeerDevice) {
        public boolean isValid() {
            return pairingCode != null && !pairingCode.isBlank() && token != null && !token.isBlank();
        }
    }

    private final Path pairingPath;

    public PairingStore() {
        this(Path.of(System.getProperty("user.home"), ".agabridge", "pairing.properties"));
    }

    public PairingStore(Path pairingPath) {
        this.pairingPath = pairingPath;
    }

    public StoredPairing load() {
        if (!Files.exists(pairingPath)) {
            return new StoredPairing("", "", "");
        }
        Properties props = new Properties();
        try (Reader reader = Files.newBufferedReader(pairingPath, StandardCharsets.UTF_8)) {
            props.load(reader);
        } catch (IOException ex) {
            return new StoredPairing("", "", "");
        }
        String code = props.getProperty("pairingCode", "").trim();
        String token = props.getProperty("token", "").trim();
        String peer = props.getProperty("lastPeerDevice", "").trim();
        return new StoredPairing(code, token, peer);
    }

    public void save(StoredPairing pairing) {
        try {
            Path parent = pairingPath.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
                SecureFilePermissions.restrictDirectoryToOwner(parent);
            }
            Properties props = new Properties();
            props.setProperty("pairingCode", pairing.pairingCode() == null ? "" : pairing.pairingCode());
            props.setProperty("token", pairing.token() == null ? "" : pairing.token());
            props.setProperty("lastPeerDevice", pairing.lastPeerDevice() == null ? "" : pairing.lastPeerDevice());

            try (Writer writer = Files.newBufferedWriter(pairingPath, StandardCharsets.UTF_8)) {
                props.store(writer, "AgaBridge Persistent Pairing State");
            }
            SecureFilePermissions.restrictFileToOwner(pairingPath);
        } catch (IOException ignored) {
            // Disk yazma hatasi ag sunucusunun calismasini durdurmaz.
        }
    }
}
