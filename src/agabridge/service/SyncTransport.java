package agabridge.service;

import agabridge.Language;

import agabridge.model.AppSettings;
import agabridge.model.ConnectionMode;
import agabridge.model.ConnectionState;
import agabridge.protocol.SyncMessage;
import agabridge.protocol.FileReceipts;
import java.io.File;
import java.io.InputStream;
import java.net.Socket;
import java.util.function.BiConsumer;

/**
 * Masaustu ve telefon arasindaki gercek senkronizasyon katmani arayuzu.
 */
public interface SyncTransport {
    interface ScreenStreamHandler {
        void onIncomingStream(
                Socket socket,
                InputStream rawIn,
                byte[] videoAesKey,
                byte[] videoIvPrefix,
                int width,
                int height,
                int fps
        );
    }

    interface Listener {
        void onConnectionStateChanged(ConnectionState newState);

        void onMessageReceived(SyncMessage message);

        void onTransportStatus(String statusMessage);
    }

    void start(AppSettings settings);

    void stop();

    void updateSettings(AppSettings settings);

    void setMode(ConnectionMode mode);

    void regeneratePairing();

    void disconnect();

    boolean sendClipboard(String text, long timestampEpochMs);

    FileReceipts.Result sendFile(File file, BiConsumer<Long, Long> progressCallback);

    default BiConsumer<String, Boolean> fileReceiptSender() {
        return (id, saved) -> {};
    }

    boolean sendMouseState(boolean enabled);

    boolean sendGamepadState(boolean enabled);

    boolean sendPing(String payload);

    default boolean sendNotification(String kind, String title, String body, String app) {
        return false;
    }

    default boolean sendMediaState(String jsonPayload) {
        return false;
    }

    default boolean sendMediaCommand(String command) {
        return false;
    }

    default boolean sendScreenControl(String payload) {
        return false;
    }

    default boolean sendScreenTouch(String payload) {
        return false;
    }

    default void setScreenStreamHandler(ScreenStreamHandler handler) {
    }

    default String getBluetoothStatus() {
        return Language.text("Bluetooth kapalı", "Bluetooth is off");
    }

    default boolean isBluetoothAvailable() {
        return false;
    }

    default String getBluetoothAddress() {
        return "";
    }

    default String getListenError() {
        return "";
    }

    default boolean sendClipboard(String text) {
        return sendClipboard(text, System.currentTimeMillis());
    }

    default int getPhoneBatteryPercent() {
        return -1;
    }

    ConnectionState getState();

    void addListener(Listener listener);
}
