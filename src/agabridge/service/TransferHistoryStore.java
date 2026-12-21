package agabridge.service;

import agabridge.Language;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;

/** Local metadata only: transferred file contents never go into the history. */
public final class TransferHistoryStore {
    public static final int LIMIT = 100;
    private static final long MAX_STORE_BYTES = 4 * 1024 * 1024;

    public enum Direction { INCOMING, OUTGOING }

    public record Entry(String fileName, long bytes, Direction direction, String status, long epochMs, Path receivedPath) {
        public Entry {
            if (direction != Direction.INCOMING) receivedPath = null;
            if (receivedPath != null) receivedPath = receivedPath.toAbsolutePath().normalize();
        }
    }

    private final Path path;
    private final List<Entry> entries = new ArrayList<>();
    private boolean loaded;

    public TransferHistoryStore() {
        this(Path.of(System.getProperty("user.home"), ".agabridge", "transfers.properties"));
    }

    public TransferHistoryStore(Path path) {
        this.path = path.toAbsolutePath();
    }

    public synchronized List<Entry> snapshot() throws IOException {
        loadIfNeeded();
        return List.copyOf(entries);
    }

    public synchronized void append(Entry entry) throws IOException {
        loadIfNeeded();
        entries.add(0, entry);
        if (entries.size() > LIMIT) entries.removeLast();
        save();
    }

    private void loadIfNeeded() throws IOException {
        if (loaded) return;
        if (Files.exists(path)) {
            if (Files.size(path) > MAX_STORE_BYTES) throw new IOException(Language.text("Aktarım geçmişi dosyası çok büyük.", "Transfer history file too large."));
            Properties props = new Properties();
            try (var reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
                props.load(reader);
            } catch (IllegalArgumentException ex) {
                throw new IOException(Language.text("Aktarım geçmişi okunamadı.", "Cannot read transfer history."), ex);
            }
            for (int i = 0; i < LIMIT; i++) {
                String key = i + ".";
                String name = props.getProperty(key + "name");
                if (name == null) continue;
                try {
                    String received = props.getProperty(key + "received", "");
                    Path receivedPath = received.isEmpty() ? null : Path.of(received);
                    if (receivedPath != null && !receivedPath.isAbsolute()) receivedPath = null;
                    entries.add(new Entry(name, Long.parseLong(props.getProperty(key + "bytes", "")),
                            Direction.valueOf(props.getProperty(key + "direction", "")),
                            props.getProperty(key + "status", ""),
                            Long.parseLong(props.getProperty(key + "time", "")), receivedPath));
                } catch (IllegalArgumentException ignored) {
                    // Skip just the invalid row and retain the other locally stored entries.
                }
            }
        }
        loaded = true;
    }

    private void save() throws IOException {
        Properties props = new Properties();
        for (int i = 0; i < entries.size(); i++) {
            Entry entry = entries.get(i);
            String key = i + ".";
            props.setProperty(key + "name", entry.fileName());
            props.setProperty(key + "bytes", Long.toString(entry.bytes()));
            props.setProperty(key + "direction", entry.direction().name());
            props.setProperty(key + "status", entry.status());
            props.setProperty(key + "time", Long.toString(entry.epochMs()));
            if (entry.receivedPath() != null) {
                props.setProperty(key + "received", entry.receivedPath().toString());
            }
        }

        Path dir = path.getParent();
        Files.createDirectories(dir);
        Path temporary = Files.createTempFile(dir, ".transfers-", ".tmp");
        try {
            try (var writer = Files.newBufferedWriter(temporary, StandardCharsets.UTF_8)) {
                props.store(writer, "AgaBridge desktop transfer history");
            }
            try {
                Files.move(temporary, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException ex) {
                Files.move(temporary, path, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temporary);
        }
    }
}
