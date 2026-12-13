package agabridge.model;

import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

/**
 * Pano gecmisindeki tek bir kopyalanmis icerigi, zaman damgasini ve senkron durumunu temsil eder.
 */
public record ClipboardItem(
        String content,
        Source source,
        long epochMs,
        boolean synced
) {
    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("HH:mm:ss");

    public enum Source {
        DESKTOP("Masaüstü"),
        PHONE("Telefon");

        private final String label;

        Source(String label) {
            this.label = label;
        }

        public String getLabel() {
            return label;
        }
    }

    public static ClipboardItem now(String content, Source source, boolean synced) {
        return new ClipboardItem(content, source, System.currentTimeMillis(), synced);
    }

    public ClipboardItem withSynced(boolean newSynced) {
        return new ClipboardItem(content, source, epochMs, newSynced);
    }

    public String formattedTime() {
        LocalTime time = Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()).toLocalTime();
        return time.format(TIME_FORMAT);
    }
}
