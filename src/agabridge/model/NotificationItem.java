package agabridge.model;

import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

/**
 * Senkronize edilen tek bir bildirim veya arama kaydini temsil eder.
 */
public record NotificationItem(
        String app,
        String title,
        String body,
        String kind,
        Source source,
        long epochMs
) {
    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("HH:mm");

    public enum Source {
        PHONE("Telefon"),
        DESKTOP("Masaüstü");

        private final String label;

        Source(String label) {
            this.label = label;
        }

        public String getLabel() {
            return label;
        }
    }

    public String formattedTime() {
        LocalTime time = Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()).toLocalTime();
        return time.format(TIME_FORMAT);
    }

    public String copyableText() {
        if (title == null || title.isBlank()) {
            return body == null ? "" : body;
        }
        if (body == null || body.isBlank() || body.equals(title)) {
            return title;
        }
        return title + " — " + body;
    }
}
