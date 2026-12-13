package agabridge.model;

import agabridge.protocol.ProtocolConstants;

/**
 * Kullanicinin kalici uygulama ayarlari.
 */
public record AppSettings(
        String deviceName,
        ConnectionMode defaultMode,
        int port,
        boolean autoSync,
        boolean notifyOnReceive,
        boolean startMinimized,
        int maxHistoryItems,
        boolean showLatency,
        int uiZoomPercent,
        boolean alwaysOnTop,
        boolean sidebarExpanded,
        boolean forwardDesktopNotifications
) {
    public AppSettings(
            String deviceName,
            ConnectionMode defaultMode,
            int port,
            boolean autoSync,
            boolean notifyOnReceive,
            boolean startMinimized,
            int maxHistoryItems
    ) {
        this(deviceName, defaultMode, port, autoSync, notifyOnReceive, startMinimized, maxHistoryItems, true, 100, false, false, true);
    }

    public AppSettings(
            String deviceName,
            ConnectionMode defaultMode,
            int port,
            boolean autoSync,
            boolean notifyOnReceive,
            boolean startMinimized,
            int maxHistoryItems,
            boolean showLatency
    ) {
        this(deviceName, defaultMode, port, autoSync, notifyOnReceive, startMinimized, maxHistoryItems, showLatency, 100, false, false, true);
    }

    public AppSettings(
            String deviceName,
            ConnectionMode defaultMode,
            int port,
            boolean autoSync,
            boolean notifyOnReceive,
            boolean startMinimized,
            int maxHistoryItems,
            boolean showLatency,
            int uiZoomPercent,
            boolean alwaysOnTop,
            boolean sidebarExpanded
    ) {
        this(deviceName, defaultMode, port, autoSync, notifyOnReceive, startMinimized, maxHistoryItems, showLatency, uiZoomPercent, alwaysOnTop, sidebarExpanded, true);
    }

    public AppSettings withShowLatency(boolean enabled) {
        return new AppSettings(deviceName, defaultMode, port, autoSync, notifyOnReceive, startMinimized, maxHistoryItems, enabled, uiZoomPercent, alwaysOnTop, sidebarExpanded, forwardDesktopNotifications);
    }

    public AppSettings withUiZoomPercent(int zoom) {
        int clamped = Math.max(85, Math.min(140, zoom));
        return new AppSettings(deviceName, defaultMode, port, autoSync, notifyOnReceive, startMinimized, maxHistoryItems, showLatency, clamped, alwaysOnTop, sidebarExpanded, forwardDesktopNotifications);
    }

    public AppSettings withAlwaysOnTop(boolean onTop) {
        return new AppSettings(deviceName, defaultMode, port, autoSync, notifyOnReceive, startMinimized, maxHistoryItems, showLatency, uiZoomPercent, onTop, sidebarExpanded, forwardDesktopNotifications);
    }

    public AppSettings withSidebarExpanded(boolean expanded) {
        return new AppSettings(deviceName, defaultMode, port, autoSync, notifyOnReceive, startMinimized, maxHistoryItems, showLatency, uiZoomPercent, alwaysOnTop, expanded, forwardDesktopNotifications);
    }

    public static AppSettings defaults() {
        return new AppSettings(
                "Masaüstü-PC",
                ConnectionMode.QR_WIFI,
                ProtocolConstants.DEFAULT_PORT,
                true,
                true,
                false,
                100,
                true,
                100,
                false,
                false,
                true
        );
    }
}
