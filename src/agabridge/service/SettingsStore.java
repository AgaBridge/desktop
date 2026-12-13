package agabridge.service;

import agabridge.model.AppSettings;
import agabridge.model.ConnectionMode;
import agabridge.protocol.ProtocolConstants;
import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/**
 * Kullanici ayarlarini yerel diskte (~/.agabridge/settings.properties) saklar.
 */
public class SettingsStore {
    private final Path settingsPath;

    public SettingsStore() {
        this(Path.of(System.getProperty("user.home"), ".agabridge", "settings.properties"));
    }

    public SettingsStore(Path settingsPath) {
        this.settingsPath = settingsPath;
    }

    public AppSettings load() {
        AppSettings defaults = AppSettings.defaults();
        if (!Files.exists(settingsPath)) {
            return defaults;
        }
        Properties props = new Properties();
        try (Reader reader = Files.newBufferedReader(settingsPath, StandardCharsets.UTF_8)) {
            props.load(reader);
        } catch (IOException ex) {
            return defaults;
        }

        String deviceName = props.getProperty("deviceName", defaults.deviceName()).trim();
        if (deviceName.isEmpty()) {
            deviceName = defaults.deviceName();
        }

        ConnectionMode mode;
        try {
            mode = ConnectionMode.valueOf(props.getProperty("defaultMode", defaults.defaultMode().name()));
        } catch (IllegalArgumentException ex) {
            mode = defaults.defaultMode();
        }

        int port = parseIntOrDefault(props.getProperty("port"), defaults.port(), 1024, 65535);
        boolean autoSync = Boolean.parseBoolean(props.getProperty("autoSync", String.valueOf(defaults.autoSync())));
        boolean notify = Boolean.parseBoolean(props.getProperty("notifyOnReceive", String.valueOf(defaults.notifyOnReceive())));
        boolean minimized = Boolean.parseBoolean(props.getProperty("startMinimized", String.valueOf(defaults.startMinimized())));
        int maxHistory = parseIntOrDefault(props.getProperty("maxHistoryItems"), defaults.maxHistoryItems(), 1, 500);
        boolean showLatency = Boolean.parseBoolean(props.getProperty("showLatency", String.valueOf(defaults.showLatency())));
        int uiZoomPercent = parseIntOrDefault(props.getProperty("uiZoomPercent"), defaults.uiZoomPercent(), 85, 140);
        boolean alwaysOnTop = Boolean.parseBoolean(props.getProperty("alwaysOnTop", String.valueOf(defaults.alwaysOnTop())));
        boolean sidebarExpanded = Boolean.parseBoolean(props.getProperty("sidebarExpanded", String.valueOf(defaults.sidebarExpanded())));
        boolean forwardDesktopNotifications = Boolean.parseBoolean(
                props.getProperty("forwardDesktopNotifications", String.valueOf(defaults.forwardDesktopNotifications()))
        );

        return new AppSettings(
                deviceName,
                mode,
                port,
                autoSync,
                notify,
                minimized,
                maxHistory,
                showLatency,
                uiZoomPercent,
                alwaysOnTop,
                sidebarExpanded,
                forwardDesktopNotifications
        );
    }

    public void save(AppSettings settings) throws IOException {
        Path parent = settingsPath.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }

        Properties props = new Properties();
        props.setProperty("deviceName", settings.deviceName());
        props.setProperty("defaultMode", settings.defaultMode().name());
        props.setProperty("port", String.valueOf(settings.port()));
        props.setProperty("autoSync", String.valueOf(settings.autoSync()));
        props.setProperty("notifyOnReceive", String.valueOf(settings.notifyOnReceive()));
        props.setProperty("startMinimized", String.valueOf(settings.startMinimized()));
        props.setProperty("maxHistoryItems", String.valueOf(settings.maxHistoryItems()));
        props.setProperty("showLatency", String.valueOf(settings.showLatency()));
        props.setProperty("uiZoomPercent", String.valueOf(sanitizeZoom(settings.uiZoomPercent(), 100)));
        props.setProperty("alwaysOnTop", String.valueOf(settings.alwaysOnTop()));
        props.setProperty("sidebarExpanded", String.valueOf(settings.sidebarExpanded()));
        props.setProperty("forwardDesktopNotifications", String.valueOf(settings.forwardDesktopNotifications()));

        try (Writer writer = Files.newBufferedWriter(settingsPath, StandardCharsets.UTF_8)) {
            props.store(writer, "AgaBridge Desktop Settings");
        }
    }

    private static int parseIntOrDefault(String raw, int fallback, int min, int max) {
        if (raw == null) {
            return fallback;
        }
        try {
            int val = Integer.parseInt(raw.trim());
            return (val >= min && val <= max) ? val : fallback;
        } catch (NumberFormatException ex) {
            return fallback;
        }
    }

    public static int sanitizePort(String raw, int fallback) {
        return parseIntOrDefault(raw, fallback > 0 ? fallback : ProtocolConstants.DEFAULT_PORT, 1024, 65535);
    }

    public static int sanitizeMaxHistory(String raw, int fallback) {
        return parseIntOrDefault(raw, fallback > 0 ? fallback : 100, 1, 500);
    }

    public static int sanitizeZoom(int zoom, int fallback) {
        return (zoom >= 85 && zoom <= 140) ? zoom : fallback;
    }
}
