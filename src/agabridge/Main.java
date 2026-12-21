package agabridge;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;

import javax.swing.SwingUtilities;
import javax.swing.UIManager;

import agabridge.model.AppSettings;
import agabridge.model.ClipboardItem;
import agabridge.model.ClipboardItem.Source;
import agabridge.model.ConnectionState;
import agabridge.protocol.SyncMessage;
import agabridge.service.ClipboardService;
import agabridge.service.DesktopMediaService;
import agabridge.service.DesktopNotificationMonitor;
import agabridge.service.DesktopNotificationService;
import agabridge.service.IncomingFileReceiver;
import agabridge.service.InstanceCoordinator;
import agabridge.service.LanSyncTransport;
import agabridge.service.SettingsStore;
import agabridge.service.SyncTransport;
import agabridge.service.TransferHistoryStore;
import agabridge.service.TransferHistoryStore.Direction;
import agabridge.ui.MainFrame;
import agabridge.ui.Theme;

/**
 * Uygulama giris noktasi: normal masaustu penceresi veya --service ile arka plan servisi baslatir.
 * Tek-ornek (single-instance) koordinatoru ile GUI ve --service arasindaki port/Bluetooth cakismalarini engeller.
 */
public class Main {
    public static void main(String[] args) throws InterruptedException {
        boolean serviceMode = false;
        boolean startMinimizedArg = false;
        for (String arg : args) {
            if ("--service".equals(arg) || "--daemon".equals(arg) || "--headless".equals(arg)) {
                serviceMode = true;
            } else if ("--minimized".equals(arg) || "--tray".equals(arg)) {
                startMinimizedArg = true;
            }
        }

        if (serviceMode) {
            runHeadlessService();
            return;
        }

        InstanceCoordinator coordinator = new InstanceCoordinator();
        InstanceCoordinator.GuiStartupDecision decision = coordinator.prepareForGuiStartup(!startMinimizedArg);
        if (!decision.shouldStartGui()) {
            // Zaten acik (veya sistem tepsisinde gizli) olan AgaBridge penceresi varsa ikinci ornek acma.
            return;
        }

        System.setProperty("awt.useSystemAAFontSettings", "lcd");
        System.setProperty("swing.aatext", "true");

        final boolean forceMinimized = startMinimizedArg;
        SwingUtilities.invokeLater(() -> {
            try {
                UIManager.setLookAndFeel(UIManager.getCrossPlatformLookAndFeelClassName());
            } catch (Exception ignored) {
            }
            try {
                Theme.applyGlobalUIDefaults();
                MainFrame frame = new MainFrame(coordinator, forceMinimized);
                frame.setVisible(frame.shouldStartVisible());
            } catch (Throwable ex) {
                coordinator.stop();
                ex.printStackTrace();
                System.exit(1);
            }
        });
    }

    private static void runHeadlessService() throws InterruptedException {
        System.setProperty("java.awt.headless", "true");

        InstanceCoordinator coordinator = new InstanceCoordinator();
        if (!coordinator.prepareForServiceStartup()) {
            System.out.println(Language.text("[AgaBridge Service] Halihazırda çalışan bir AgaBridge örneği var; çıkılıyor.", "[AgaBridge Service] Another instance is already running. Exiting."));
            return;
        }

        SettingsStore settingsStore = new SettingsStore();
        AppSettings settings = settingsStore.load();
        ClipboardService clipboardService = new ClipboardService();
        clipboardService.setMaxHistoryItems(settings.maxHistoryItems());
        LanSyncTransport transport = new LanSyncTransport();

        final boolean[] wasConnected = {false};
        clipboardService.addDesktopCopyListener(item -> {
            if (transport.sendClipboard(item.content(), item.epochMs())) {
                clipboardService.markItemSynced(item);
            }
        });

        DesktopNotificationMonitor notificationMonitor = new DesktopNotificationMonitor((appName, summary, body) ->
                transport.sendNotification("DESKTOP_NOTIFICATION", summary, body, appName)
        );
        DesktopMediaService mediaService = new DesktopMediaService(
                () -> transport.getState().connected(),
                transport::sendMediaState
        );
        TransferHistoryStore transferHistory = new TransferHistoryStore();
        IncomingFileReceiver incomingFileReceiver = new IncomingFileReceiver(new IncomingFileReceiver.Listener() {
            @Override
            public void onTransferStarted(String fileName, long expectedBytes) {
                System.out.println(Language.text("[AgaBridge Service] Dosya alınıyor: ", "[AgaBridge Service] Receiving file: ") + fileName);
            }

            @Override
            public void onTransferCompleted(String fileName, long finalBytes, java.nio.file.Path savedPath, boolean success) {
                try {
                    transferHistory.append(new TransferHistoryStore.Entry(fileName, finalBytes, Direction.INCOMING,
                            success ? "Tamamlandı" : "Başarısız", System.currentTimeMillis(), success ? savedPath : null));
                } catch (java.io.IOException ex) {
                    System.err.println(Language.text("[AgaBridge Service] Aktarım geçmişi kaydedilemedi: ", "[AgaBridge Service] Could not save transfer history: ") + ex.getMessage());
                }
                System.out.println(success
                        ? Language.text("[AgaBridge Service] Dosya kaydedildi: ", "[AgaBridge Service] File saved: ") + savedPath
                        : Language.text("[AgaBridge Service] Dosya kaydedilemedi: ", "[AgaBridge Service] Could not save file: ") + fileName);
            }

            @Override
            public void onTransferError(String message) {
                System.out.println("[AgaBridge Service] " + message);
            }
        });

        transport.addListener(new SyncTransport.Listener() {
            @Override
            public void onConnectionStateChanged(ConnectionState newState) {
                if (newState.connected() && !wasConnected[0]) {
                    mediaService.pushCurrentStateNow();
                    List<ClipboardItem> pending = clipboardService.getUnsyncedDesktopItemsChronological();
                    for (ClipboardItem item : pending) {
                        if (transport.sendClipboard(item.content(), item.epochMs())) {
                            clipboardService.markItemSynced(item);
                        } else {
                            break;
                        }
                    }
                } else if (!newState.connected() && wasConnected[0]) {
                    incomingFileReceiver.cancelAll();
                }
                wasConnected[0] = newState.connected();
            }

            @Override
            public void onMessageReceived(SyncMessage message) {
                if (message.type() == SyncMessage.Type.CLIP_TEXT) {
                    clipboardService.addItem(message.payload(), Source.PHONE, message.timestampEpochMs(), true);
                    clipboardService.writeSystemText(message.payload());
                } else if (message.type() == SyncMessage.Type.FILE_START) {
                    incomingFileReceiver.handleStart(message.payload());
                } else if (message.type() == SyncMessage.Type.FILE_CHUNK) {
                    incomingFileReceiver.handleChunk(message.payload());
                } else if (message.type() == SyncMessage.Type.FILE_END) {
                    incomingFileReceiver.handleEnd(message.payload(), transport.fileReceiptSender());
                } else if (message.type() == SyncMessage.Type.NOTIFICATION) {
                    if (settings.notifyOnReceive()) {
                        DesktopNotificationService.showFromSyncMessage(message, null);
                    }
                } else if (message.type() == SyncMessage.Type.MEDIA_COMMAND) {
                    mediaService.handleCommand(message.payload());
                }
            }

            @Override
            public void onTransportStatus(String statusMessage) {
                System.out.println("[AgaBridge Service] " + statusMessage);
            }
        });

        CountDownLatch keepAlive = new CountDownLatch(1);
        AtomicBoolean stopped = new AtomicBoolean(false);
        Runnable shutdownAll = () -> {
            if (!stopped.compareAndSet(false, true)) {
                return;
            }
            coordinator.stop();
            notificationMonitor.stop();
            mediaService.stop();
            incomingFileReceiver.shutdown();
            clipboardService.shutdown();
            transport.stop();
            keepAlive.countDown();
        };

        coordinator.start(InstanceCoordinator.Mode.SERVICE, null, () -> {
            System.out.println(Language.text("[AgaBridge Service] Masaüstü arayüzü açıldığı için portlar devrediliyor.", "[AgaBridge Service] Handing ports over to the desktop app."));
            shutdownAll.run();
        });

        clipboardService.setAutoMonitoring(settings.autoSync());
        if (settings.forwardDesktopNotifications()) {
            notificationMonitor.start();
        }
        mediaService.start();
        transport.start(settings);

        Runtime.getRuntime().addShutdownHook(new Thread(shutdownAll));
        keepAlive.await();
    }
}
