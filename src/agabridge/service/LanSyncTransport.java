package agabridge.service;

import agabridge.Language;

import agabridge.model.AppSettings;
import agabridge.model.ConnectionMode;
import agabridge.model.ConnectionState;
import agabridge.protocol.DiscoveryPacket;
import agabridge.protocol.PairingPayload;
import agabridge.protocol.ProtocolConstants;
import agabridge.protocol.SessionCrypto;
import agabridge.protocol.SyncMessage;
import agabridge.protocol.FileReceipts;
import agabridge.protocol.FileReceipts.Result;
import agabridge.protocol.SyncMessage.Type;
import agabridge.service.PairingStore.StoredPairing;
import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.util.Arrays;
import java.util.Base64;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.SecureRandom;
import java.util.Enumeration;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/**
 * Yerel Wi-Fi agi uzerinde kalici eslestirme ve KDE Connect tarzi UDP kesif destekli TCP sunucusu.
 */
public class LanSyncTransport implements SyncTransport {
    private static final String HEX_CHARS = "0123456789abcdef";

    private final SecureRandom random = new SecureRandom();
    private final List<Listener> listeners = new CopyOnWriteArrayList<>();
    private final Object writeLock = new Object();
    private final PairingStore pairingStore;
    private final int discoveryPort;
    private final boolean enableBluetoothBridge;
    private final BluetoothBridgeService bluetoothBridge = new BluetoothBridgeService();

    private AppSettings settings = AppSettings.defaults();
    private volatile ConnectionState state = ConnectionState.initial();
    private volatile String listenError = "";

    private static final int HANDSHAKE_TIMEOUT_MS = 12_000;
    private static final int SESSION_READ_TIMEOUT_MS = 55_000;
    private static final long KEEPALIVE_INTERVAL_SEC = 20L;
    private static final long IP_WATCH_INTERVAL_SEC = 5L;
    private static final int MAX_HANDSHAKE_LINE_BYTES = 16_384;
    private static final int MAX_SESSION_LINE_BYTES = 2 * 1024 * 1024;
    private static final int MAX_CONCURRENT_CLIENTS = 8;
    private static final int MAX_STREAM_NONCES_PER_SESSION = 512;

    private enum AuthMatch {
        NONE,
        TOKEN,
        CODE
    }

    private final Semaphore clientSlots = new Semaphore(MAX_CONCURRENT_CLIENTS);
    private final Set<String> usedVideoStreamNonces = new LinkedHashSet<>();

    private volatile boolean running = false;
    private volatile ScreenStreamHandler screenStreamHandler;
    private ServerSocket serverSocket;
    private DatagramSocket discoverySocket;
    private ExecutorService acceptExecutor;
    private ScheduledExecutorService maintenanceExecutor;
    private final FileReceipts fileReceipts = new FileReceipts();
    private Socket activeClientSocket;
    private int phoneBatteryPercent = -1;
    private volatile PrintWriter activeClientWriter;
    private SessionCrypto activeClientCrypto;
    private int failedAuthAttempts = 0;
    private long authLockoutUntilMs = 0L;

    public LanSyncTransport() {
        this(new PairingStore(), ProtocolConstants.DISCOVERY_PORT, true);
    }

    public LanSyncTransport(PairingStore pairingStore) {
        this(pairingStore, ProtocolConstants.DISCOVERY_PORT, true);
    }

    public LanSyncTransport(PairingStore pairingStore, int discoveryPort) {
        this(pairingStore, discoveryPort, false);
    }

    public LanSyncTransport(PairingStore pairingStore, int discoveryPort, boolean enableBluetoothBridge) {
        this.pairingStore = pairingStore;
        this.discoveryPort = discoveryPort;
        this.enableBluetoothBridge = enableBluetoothBridge;
    }

    @Override
    public synchronized void start(AppSettings settings) {
        this.settings = settings;
        PairingPayload payload = loadOrCreatePairingPayload();
        this.state = ConnectionState.disconnected(settings.defaultMode(), payload);
        startServerSocket(settings.port());
        startUdpDiscovery();
        startMaintenanceTasks();
        int boundPort = getBoundPort();
        if (enableBluetoothBridge && running && boundPort > 0) {
            startBluetoothBridgeAsync(boundPort);
        }
        broadcastAnnouncement();
        notifyStateChanged();
    }

    private void startBluetoothBridgeAsync(int tcpPort) {
        ensureExecutor();
        acceptExecutor.submit(() -> {
            if (!running) {
                return;
            }
            bluetoothBridge.start(tcpPort, status -> {
                notifyStatus(status);
                notifyStateChanged();
            });
        });
    }

    private void startMaintenanceTasks() {
        stopMaintenanceTasks();
        if (!running) {
            return;
        }
        maintenanceExecutor = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "agabridge-lan-maintenance");
            t.setDaemon(true);
            return t;
        });
        maintenanceExecutor.scheduleWithFixedDelay(
                this::refreshLocalIpIfChanged,
                IP_WATCH_INTERVAL_SEC,
                IP_WATCH_INTERVAL_SEC,
                TimeUnit.SECONDS
        );
        maintenanceExecutor.scheduleWithFixedDelay(
                this::sendKeepalivePingIfConnected,
                KEEPALIVE_INTERVAL_SEC,
                KEEPALIVE_INTERVAL_SEC,
                TimeUnit.SECONDS
        );
    }

    private void stopMaintenanceTasks() {
        if (maintenanceExecutor != null) {
            maintenanceExecutor.shutdownNow();
            maintenanceExecutor = null;
        }
    }

    private void refreshLocalIpIfChanged() {
        if (!running) {
            return;
        }
        String freshIp = detectLocalLanIp();
        boolean changed = false;
        synchronized (this) {
            PairingPayload current = state.pairingPayload();
            if (current != null && !freshIp.equals("127.0.0.1") && !freshIp.equals(current.host())) {
                PairingPayload updated = new PairingPayload(
                        current.version(),
                        freshIp,
                        current.port(),
                        current.pairingCode(),
                        current.token(),
                        current.deviceName()
                );
                state = new ConnectionState(state.connected(), state.connectedDeviceName(), state.mode(), updated);
                changed = true;
            }
        }
        if (changed) {
            notifyStateChanged();
            broadcastAnnouncement();
        }
    }

    private void sendKeepalivePingIfConnected() {
        if (!running) {
            return;
        }
        boolean connectedNow;
        synchronized (this) {
            connectedNow = state.connected() && activeClientWriter != null;
        }
        if (connectedNow) {
            sendPing("ka:" + System.currentTimeMillis());
        }
    }

    @Override
    public String getBluetoothStatus() {
        return bluetoothBridge.getStatusText();
    }

    @Override
    public boolean isBluetoothAvailable() {
        return bluetoothBridge.isAvailable();
    }

    @Override
    public String getBluetoothAddress() {
        return bluetoothBridge.getAdapterAddress();
    }

    @Override
    public String getListenError() {
        return listenError;
    }

    @Override
    public synchronized void stop() {
        running = false;
        stopMaintenanceTasks();
        closeActiveClient();
        closeServerSocket();
        closeDiscoverySocket();
        bluetoothBridge.stop();
        if (acceptExecutor != null) {
            acceptExecutor.shutdownNow();
            acceptExecutor = null;
        }
        this.state = ConnectionState.disconnected(state.mode(), state.pairingPayload());
        notifyStateChanged();
    }

    @Override
    public synchronized void updateSettings(AppSettings newSettings) {
        boolean portChanged = newSettings.port() != this.settings.port();
        this.settings = newSettings;

        PairingPayload current = state.pairingPayload();
        PairingPayload updated = new PairingPayload(
                ProtocolConstants.PROTOCOL_VERSION,
                detectLocalLanIp(),
                newSettings.port(),
                current.pairingCode(),
                current.token(),
                newSettings.deviceName()
        );
        this.state = new ConnectionState(state.connected(), state.connectedDeviceName(), state.mode(), updated);

        if (portChanged && running) {
            closeActiveClient();
            closeServerSocket();
            this.state = ConnectionState.disconnected(state.mode(), updated);
            startServerSocket(newSettings.port());
            int boundPort = getBoundPort();
            if (enableBluetoothBridge && running && boundPort > 0) {
                startBluetoothBridgeAsync(boundPort);
            }
        }
        broadcastAnnouncement();
        notifyStateChanged();
    }

    @Override
    public synchronized void setMode(ConnectionMode mode) {
        this.state = new ConnectionState(state.connected(), state.connectedDeviceName(), mode, state.pairingPayload());
        notifyStateChanged();
    }

    @Override
    public synchronized void regeneratePairing() {
        if (activeClientWriter != null) {
            sendRawMessage(SyncMessage.create(
                    Type.DISCONNECT,
                    settings.deviceName(),
                    state.pairingPayload().token(),
                    Language.text("Eşleştirme anahtarı yenilendi.", "Pairing key renewed.")
            ));
        }
        closeActiveClient();
        PairingPayload payload = buildNewPairingPayload();
        pairingStore.save(new StoredPairing(payload.pairingCode(), payload.token(), ""));
        this.state = ConnectionState.disconnected(state.mode(), payload);
        broadcastAnnouncement();
        notifyStateChanged();
        notifyStatus(Language.text("Yeni eşleştirme kodu oluşturuldu: ", "New pairing code: ") + payload.pairingCode());
    }

    @Override
    public synchronized void disconnect() {
        if (activeClientWriter != null) {
            sendRawMessage(SyncMessage.create(
                    Type.DISCONNECT,
                    settings.deviceName(),
                    state.pairingPayload().token(),
                    Language.text("Sunucu bağlantıyı kapattı.", "Server closed the connection.")
            ));
        }
        closeActiveClient();
        this.state = ConnectionState.disconnected(state.mode(), state.pairingPayload());
        notifyStateChanged();
        notifyStatus(Language.text("Cihaz bağlantısı kesildi. Sunucu dinlemeye devam ediyor.", "Device disconnected. Server is still listening."));
    }

    @Override
    public synchronized boolean sendClipboard(String text, long timestampEpochMs) {
        if (text == null || text.isBlank()) {
            return false;
        }
        if (text.length() > ProtocolConstants.MAX_CLIPBOARD_LENGTH) {
            notifyStatus(Language.text("Metin çok uzun olduğu için gönderilmedi (sınır: ", "Text too long (limit: ") + ProtocolConstants.MAX_CLIPBOARD_LENGTH + Language.text(" karakter).", " characters)."));
            return false;
        }
        if (activeClientWriter != null && state.connected()) {
            SyncMessage msg = SyncMessage.create(
                    Type.CLIP_TEXT,
                    settings.deviceName(),
                    state.pairingPayload().token(),
                    text,
                    timestampEpochMs
            );
            if (sendRawMessage(msg)) {
                notifyStatus(state.connectedDeviceName() + Language.text(" cihazına gönderildi (", " received the text (") + text.length() + Language.text(" karakter).", " characters)."));
                return true;
            } else {
                notifyStatus(Language.text("Gönderim başarısız, bağlantı koptu.", "Could not send. Connection lost."));
                handleClientDisconnected();
                return false;
            }
        } else {
            notifyStatus(Language.text("Geçmişe kaydedildi; cihaz bağlanınca senkronize edilecek.", "Saved to history. Will sync when connected."));
            return false;
        }
    }

    @Override
    public Result sendFile(File file, BiConsumer<Long, Long> progressCallback) {
        if (file == null || !file.isFile() || !file.canRead()) {
            notifyStatus(Language.text("Dosya okunamadı.", "Cannot read file."));
            return Result.SEND_FAILED;
        }
        String fileId = UUID.randomUUID().toString();
        Socket peer;
        String token;
        String sender;
        java.util.concurrent.CompletableFuture<Result> receipt;
        synchronized (this) {
            if (!state.connected() || activeClientSocket == null) {
                notifyStatus(Language.text("Dosya göndermek için önce telefona bağlanın.", "Connect your phone before sending a file."));
                return Result.SEND_FAILED;
            }
            peer = activeClientSocket;
            token = state.pairingPayload().token();
            sender = settings.deviceName();
            receipt = fileReceipts.track(fileId);
        }
        String name = file.getName().replace("|", "_");
        long totalBytes = file.length();
        try {
            notifyStatus(name + Language.text(" gönderiliyor...", " is being sent..."));
            if (!sendFileMessage(peer, Type.FILE_START, sender, token, fileId + "|" + name + "|" + totalBytes)) {
                return Result.SEND_FAILED;
            }
            byte[] buffer = new byte[49_152];
            long sent = 0;
            try (BufferedInputStream in = new BufferedInputStream(new FileInputStream(file))) {
                int count;
                while ((count = in.read(buffer)) != -1) {
                    byte[] chunk = count == buffer.length ? buffer : Arrays.copyOf(buffer, count);
                    if (!sendFileMessage(peer, Type.FILE_CHUNK, sender, token,
                            fileId + "|" + Base64.getEncoder().encodeToString(chunk))) {
                        return Result.SEND_FAILED;
                    }
                    sent += count;
                    if (progressCallback != null) progressCallback.accept(sent, totalBytes);
                }
            } catch (IOException ex) {
                notifyStatus(Language.text("Dosya okuma hatası: ", "File read error: ") + ex.getMessage());
                return Result.SEND_FAILED;
            }
            if (!sendFileMessage(peer, Type.FILE_END, sender, token, fileId)) {
                return Result.SEND_FAILED;
            }
            notifyStatus(Language.text("Karşı cihazdan kayıt onayı bekleniyor: ", "Waiting for the other device to confirm saving: ") + name);
            Result result = fileReceipts.await(receipt);
            notifyStatus(switch (result) {
                case SAVED -> name + Language.text(" karşı cihazda kaydedildi.", " saved on the other device.");
                case REJECTED -> name + Language.text(" karşı cihazda kaydedilemedi.", " could not be saved on the other device.");
                case UNCONFIRMED -> name + Language.text(" için kayıt onayı alınamadı.", " was not confirmed saved.");
                case SEND_FAILED -> name + Language.text(" gönderilemedi.", " could not be sent.");
            });
            return result;
        } finally {
            fileReceipts.forget(fileId, receipt);
        }
    }

    private synchronized boolean sendFileMessage(Socket peer, Type type, String sender, String token, String payload) {
        if (activeClientSocket != peer || !state.connected()) return false;
        if (sendRawMessage(SyncMessage.create(type, sender, token, payload))) return true;
        handleClientDisconnected();
        return false;
    }

    @Override
    public synchronized BiConsumer<String, Boolean> fileReceiptSender() {
        Socket peer = activeClientSocket;
        String sender = settings.deviceName();
        String token = state.pairingPayload().token();
        return (fileId, saved) -> {
            if (peer != null) sendFileMessage(peer, Type.FILE_RESULT, sender, token,
                    FileReceipts.payload(fileId, saved));
        };
    }

    @Override
    public synchronized boolean sendNotification(String kind, String title, String body, String app) {
        if (activeClientWriter == null || !state.connected()) {
            return false;
        }
        String payload = "{"
                + "\"kind\":\"" + escapeJsonField(kind == null ? "DESKTOP_NOTIFICATION" : kind) + "\","
                + "\"title\":\"" + escapeJsonField(title == null ? "" : title) + "\","
                + "\"body\":\"" + escapeJsonField(body == null ? "" : body) + "\","
                + "\"app\":\"" + escapeJsonField(app == null ? "" : app) + "\""
                + "}";
        SyncMessage msg = SyncMessage.create(
                Type.NOTIFICATION,
                settings.deviceName(),
                state.pairingPayload().token(),
                payload
        );
        if (!sendRawMessage(msg)) {
            handleClientDisconnected();
            return false;
        }
        return true;
    }

    @Override
    public synchronized boolean sendMediaState(String jsonPayload) {
        if (activeClientWriter == null || !state.connected() || jsonPayload == null) {
            return false;
        }
        SyncMessage msg = SyncMessage.create(
                Type.MEDIA_STATE,
                settings.deviceName(),
                state.pairingPayload().token(),
                jsonPayload
        );
        if (!sendRawMessage(msg)) {
            handleClientDisconnected();
            return false;
        }
        return true;
    }

    @Override
    public void setScreenStreamHandler(ScreenStreamHandler handler) {
        this.screenStreamHandler = handler;
    }

    @Override
    public synchronized boolean sendScreenControl(String payload) {
        if (activeClientWriter == null || !state.connected() || payload == null) {
            return false;
        }
        SyncMessage msg = SyncMessage.create(
                Type.SCREEN_CONTROL,
                settings.deviceName(),
                state.pairingPayload().token(),
                payload
        );
        if (!sendRawMessage(msg)) {
            handleClientDisconnected();
            return false;
        }
        return true;
    }

    @Override
    public synchronized boolean sendScreenTouch(String payload) {
        if (activeClientWriter == null || !state.connected() || payload == null || payload.isBlank()) {
            return false;
        }
        SyncMessage msg = SyncMessage.create(
                Type.SCREEN_TOUCH,
                settings.deviceName(),
                state.pairingPayload().token(),
                payload
        );
        if (!sendRawMessage(msg)) {
            handleClientDisconnected();
            return false;
        }
        return true;
    }

    @Override
    public synchronized boolean sendMediaCommand(String command) {
        if (activeClientWriter == null || !state.connected() || command == null || command.isBlank()) {
            return false;
        }
        SyncMessage msg = SyncMessage.create(
                Type.MEDIA_COMMAND,
                settings.deviceName(),
                state.pairingPayload().token(),
                command.trim()
        );
        if (!sendRawMessage(msg)) {
            handleClientDisconnected();
            return false;
        }
        return true;
    }

    private static String escapeJsonField(String s) {
        StringBuilder sb = new StringBuilder(s.length() + 8);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\b' -> sb.append("\\b");
                case '\f' -> sb.append("\\f");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        return sb.toString();
    }

    @Override
    public synchronized boolean sendMouseState(boolean enabled) {
        if (activeClientWriter == null || !state.connected()) {
            return false;
        }
        SyncMessage msg = SyncMessage.create(
                Type.MOUSE_STATE,
                settings.deviceName(),
                state.pairingPayload().token(),
                enabled ? "ENABLED" : "DISABLED"
        );
        if (!sendRawMessage(msg)) {
            handleClientDisconnected();
            return false;
        }
        return true;
    }


    @Override
    public synchronized boolean sendGamepadState(boolean enabled) {
        if (activeClientWriter == null || !state.connected()) {
            return false;
        }
        SyncMessage msg = SyncMessage.create(
                Type.GAMEPAD_STATE,
                settings.deviceName(),
                state.pairingPayload().token(),
                enabled ? "ENABLED" : "DISABLED"
        );
        if (!sendRawMessage(msg)) {
            handleClientDisconnected();
            return false;
        }
        return true;
    }


    @Override
    public synchronized boolean sendPing(String payload) {
        if (activeClientWriter == null || !state.connected()) {
            return false;
        }
        SyncMessage msg = SyncMessage.create(
                Type.PING,
                settings.deviceName(),
                state.pairingPayload().token(),
                payload == null ? "" : payload
        );
        if (!sendRawMessage(msg)) {
            handleClientDisconnected();
            return false;
        }
        return true;
    }

    @Override
    public synchronized ConnectionState getState() {
        return state;
    }

    @Override
    public synchronized int getPhoneBatteryPercent() {
        return phoneBatteryPercent;
    }

    public synchronized int getBoundPort() {
        return (serverSocket != null && !serverSocket.isClosed()) ? serverSocket.getLocalPort() : -1;
    }

    public synchronized int getBoundDiscoveryPort() {
        return (discoverySocket != null && !discoverySocket.isClosed()) ? discoverySocket.getLocalPort() : discoveryPort;
    }

    @Override
    public void addListener(Listener listener) {
        listeners.add(listener);
    }

    private void startServerSocket(int port) {
        try {
            ServerSocket ss = new ServerSocket();
            ss.setReuseAddress(true);
            ss.bind(new InetSocketAddress(port));
            serverSocket = ss;
            listenError = "";
            running = true;
            ensureExecutor();
            int actualPort = serverSocket.getLocalPort();
            if (actualPort != state.pairingPayload().port()) {
                PairingPayload p = state.pairingPayload();
                state = new ConnectionState(
                        state.connected(),
                        state.connectedDeviceName(),
                        state.mode(),
                        new PairingPayload(p.version(), p.host(), actualPort, p.pairingCode(), p.token(), p.deviceName())
                );
            }
            acceptExecutor.submit(this::acceptLoop);
            notifyStatus(Language.text("Yerel ağ sunucusu dinliyor: ", "Listening on the local network: ") + state.pairingPayload().host() + ":" + actualPort);
        } catch (IOException ex) {
            running = false;
            listenError = "Port " + port + Language.text(" dinlenemedi (", " could not be opened (") + ex.getMessage() + Language.text("). Başka bir AgaBridge çalışıyor olabilir.", "). Another instance of AgaBridge may be running.");
            notifyStatus(listenError);
        }
    }

    private void startUdpDiscovery() {
        if (discoveryPort < 0) {
            return;
        }
        try {
            discoverySocket = new DatagramSocket(null);
            discoverySocket.setReuseAddress(true);
            discoverySocket.setBroadcast(true);
            discoverySocket.bind(new InetSocketAddress(discoveryPort));
            ensureExecutor();
            acceptExecutor.submit(this::discoveryLoop);
        } catch (IOException ignored) {
            // Kesif portu baska bir ornek tarafindan kullaniliyorsa TCP sunucusu calismaya devam eder.
            discoverySocket = null;
        }
    }

    private void discoveryLoop() {
        byte[] buffer = new byte[1024];
        while (running && discoverySocket != null && !discoverySocket.isClosed()) {
            try {
                DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
                discoverySocket.receive(packet);
                String raw = new String(packet.getData(), packet.getOffset(), packet.getLength(), StandardCharsets.UTF_8);
                DiscoveryPacket incoming = DiscoveryPacket.fromJson(raw);
                if (DiscoveryPacket.KIND_PROBE.equals(incoming.kind())) {
                    sendAnnouncementTo(packet.getAddress(), packet.getPort());
                    if (discoveryPort > 0 && packet.getPort() != discoveryPort) {
                        sendAnnouncementTo(packet.getAddress(), discoveryPort);
                    }
                }
            } catch (Exception ignored) {
            }
        }
    }

    private void broadcastAnnouncement() {
        if (!running || discoveryPort <= 0) {
            return;
        }
        ensureExecutor();
        acceptExecutor.submit(() -> {
            byte[] data = currentAnnouncementBytes();
            if (data == null) {
                return;
            }
            InetAddress globalBroadcast = null;
            try {
                globalBroadcast = InetAddress.getByName("255.255.255.255");
            } catch (IOException ignored) {
            }

            // Windows/Linux coklu ag adaptorlerinde (WSL, Hyper-V, VPN vb.) paketin gercek LAN/Wi-Fi
            // arayuzunden cikmasi icin her fiziksel IPv4 arayuzunun kendi kaynak IP'si uzerinden gonder.
            boolean sentViaInterface = false;
            try {
                Enumeration<NetworkInterface> interfaces = NetworkInterface.getNetworkInterfaces();
                while (interfaces != null && interfaces.hasMoreElements()) {
                    NetworkInterface nif = interfaces.nextElement();
                    if (!nif.isUp() || nif.isLoopback() || nif.isVirtual() || isLikelyVirtualAdapter(nif)) {
                        continue;
                    }
                    for (InterfaceAddress ifAddr : nif.getInterfaceAddresses()) {
                        InetAddress local = ifAddr.getAddress();
                        if (!(local instanceof Inet4Address localIpv4) || localIpv4.isLoopbackAddress()) {
                            continue;
                        }
                        byte[] perIfaceData = currentAnnouncementBytesForPeer(localIpv4);
                        byte[] payloadBytes = perIfaceData != null ? perIfaceData : data;
                        try (DatagramSocket ifaceSocket = new DatagramSocket(new InetSocketAddress(localIpv4, 0))) {
                            ifaceSocket.setBroadcast(true);
                            InetAddress subnetBcast = ifAddr.getBroadcast();
                            if (subnetBcast != null) {
                                try {
                                    ifaceSocket.send(new DatagramPacket(payloadBytes, payloadBytes.length, subnetBcast, discoveryPort));
                                    sentViaInterface = true;
                                } catch (IOException ignored) {
                                }
                            }
                            if (globalBroadcast != null) {
                                try {
                                    ifaceSocket.send(new DatagramPacket(payloadBytes, payloadBytes.length, globalBroadcast, discoveryPort));
                                    sentViaInterface = true;
                                } catch (IOException ignored) {
                                }
                            }
                        } catch (IOException ignored) {
                        }
                    }
                }
            } catch (Exception ignored) {
            }

            if (!sentViaInterface) {
                try (DatagramSocket sender = new DatagramSocket()) {
                    sender.setBroadcast(true);
                    for (InetAddress broadcastAddr : collectBroadcastAddresses()) {
                        try {
                            sender.send(new DatagramPacket(data, data.length, broadcastAddr, discoveryPort));
                        } catch (IOException ignored) {
                        }
                    }
                } catch (IOException ignored) {
                }
            }
        });
    }

    private void sendAnnouncementTo(InetAddress address, int port) {
        DatagramSocket socket = discoverySocket;
        if (socket == null || socket.isClosed()) {
            return;
        }
        byte[] data = currentAnnouncementBytesForPeer(address);
        if (data == null) {
            return;
        }
        try {
            socket.send(new DatagramPacket(data, data.length, address, port));
        } catch (IOException ignored) {
        }
    }

    private synchronized byte[] currentAnnouncementBytes() {
        return currentAnnouncementBytesForPeer(null);
    }

    private synchronized byte[] currentAnnouncementBytesForPeer(InetAddress peerAddress) {
        PairingPayload payload = state.pairingPayload();
        String freshIp = detectLocalLanIp();
        if (!freshIp.equals("127.0.0.1") && !freshIp.equals(payload.host())) {
            payload = new PairingPayload(
                    payload.version(),
                    freshIp,
                    payload.port(),
                    payload.pairingCode(),
                    payload.token(),
                    payload.deviceName()
            );
            state = new ConnectionState(state.connected(), state.connectedDeviceName(), state.mode(), payload);
            notifyStateChanged();
        }
        int boundPort = getBoundPort();
        if (boundPort <= 0) {
            return null;
        }
        String announceHost = payload.host();
        if (peerAddress instanceof Inet4Address peerIpv4 && !peerIpv4.isLoopbackAddress()) {
            String sameSubnetIp = findLocalIpInSameSubnet(peerIpv4);
            if (sameSubnetIp != null && !sameSubnetIp.isEmpty()) {
                announceHost = sameSubnetIp;
            }
        }
        DiscoveryPacket packet = DiscoveryPacket.announce(payload.deviceName(), announceHost, boundPort);
        return packet.toJson().getBytes(StandardCharsets.UTF_8);
    }

    private static Set<InetAddress> collectBroadcastAddresses() {
        Set<InetAddress> targets = new LinkedHashSet<>();
        try {
            targets.add(InetAddress.getByName("255.255.255.255"));
            Enumeration<NetworkInterface> interfaces = NetworkInterface.getNetworkInterfaces();
            while (interfaces != null && interfaces.hasMoreElements()) {
                NetworkInterface nif = interfaces.nextElement();
                if (!nif.isUp() || nif.isLoopback() || nif.isVirtual() || isLikelyVirtualAdapter(nif)) {
                    continue;
                }
                for (InterfaceAddress ifAddr : nif.getInterfaceAddresses()) {
                    InetAddress broadcast = ifAddr.getBroadcast();
                    if (broadcast != null) {
                        targets.add(broadcast);
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return targets;
    }

    private void ensureExecutor() {
        if (acceptExecutor == null || acceptExecutor.isShutdown()) {
            acceptExecutor = Executors.newCachedThreadPool(r -> {
                Thread t = new Thread(r, "agabridge-lan-transport");
                t.setDaemon(true);
                return t;
            });
        }
    }

    private void acceptLoop() {
        while (running && serverSocket != null && !serverSocket.isClosed()) {
            try {
                Socket client = serverSocket.accept();
                if (!clientSlots.tryAcquire()) {
                    try {
                        client.close();
                    } catch (IOException ignored) {
                    }
                    continue;
                }
                if (acceptExecutor != null && !acceptExecutor.isShutdown()) {
                    try {
                        acceptExecutor.submit(() -> handleClient(client));
                    } catch (Exception ex) {
                        clientSlots.release();
                        try {
                            client.close();
                        } catch (IOException ignored) {
                        }
                    }
                } else {
                    clientSlots.release();
                    client.close();
                }
            } catch (IOException ex) {
                if (running) {
                    notifyStatus(Language.text("Bağlantı kabul hatası: ", "Could not accept connection: ") + ex.getMessage());
                }
            }
        }
    }

    private void handleClient(Socket client) {
        try (Socket socket = client) {
            try {
                socket.setTcpNoDelay(true);
                socket.setKeepAlive(true);
                socket.setSoTimeout(HANDSHAKE_TIMEOUT_MS);
            } catch (IOException ignored) {
            }

            InputStream rawIn = socket.getInputStream();
            OutputStream rawOut = socket.getOutputStream();

            // Ilk satir BufferedInputStream olusturulmadan bayt bayt okunur; boylece SCREEN_STREAM ikili baytlari tampona takilmaz.
            String helloLine = readUtf8Line(rawIn, MAX_HANDSHAKE_LINE_BYTES);
            if (helloLine == null) {
                return;
            }
            SyncMessage firstMsg;
            try {
                firstMsg = SyncMessage.fromJson(helloLine);
            } catch (Exception ex) {
                return;
            }

            if (firstMsg.type() == Type.SCREEN_STREAM) {
                handleIncomingScreenStream(socket, rawIn, rawOut, firstMsg);
                return;
            }

            BufferedInputStream bufferedIn = new BufferedInputStream(rawIn, 16_384);
            PrintWriter writer = new PrintWriter(new OutputStreamWriter(rawOut, StandardCharsets.UTF_8), true);

            if (firstMsg.type() != Type.KEY_EXCHANGE) {
                writer.println(SyncMessage.create(Type.PAIR_REJECT, settings.deviceName(), "", "Şifreli el sıkışma gerekli.").toJson());
                return;
            }

            SessionCrypto crypto;
            try {
                KeyPair serverKp = SessionCrypto.generateEphemeralKeyPair();
                byte[] serverNonce = SessionCrypto.randomNonce(16);
                crypto = SessionCrypto.establish(serverKp, serverNonce, firstMsg.payload(), true);
                SyncMessage serverHello = SyncMessage.create(
                        Type.KEY_EXCHANGE,
                        settings.deviceName(),
                        "",
                        SessionCrypto.encodeHelloPayload(serverKp, serverNonce)
                );
                writer.println(serverHello.toJson());
            } catch (GeneralSecurityException | IllegalArgumentException ex) {
                writer.println(SyncMessage.create(Type.PAIR_REJECT, settings.deviceName(), "", "Anahtar anlaşması başarısız.").toJson());
                return;
            }

            // 2. Sifreli tunel icinde PAIR_REQUEST kimlik dogrulamasi (HMAC + channel binding)
            String encryptedAuthLine = readUtf8Line(bufferedIn, MAX_HANDSHAKE_LINE_BYTES);
            if (encryptedAuthLine == null) {
                return;
            }
            SyncMessage authMsg;
            try {
                String plainAuth = crypto.decryptLine(encryptedAuthLine);
                authMsg = SyncMessage.fromJson(plainAuth);
            } catch (Exception ex) {
                return;
            }

            long now = System.currentTimeMillis();
            synchronized (this) {
                if (now < authLockoutUntilMs) {
                    long remainSec = Math.max(1L, (authLockoutUntilMs - now + 999L) / 1000L);
                    sendEncryptedDirect(writer, crypto, SyncMessage.create(
                            Type.PAIR_REJECT,
                            settings.deviceName(),
                            "",
                            "Çok fazla hatalı deneme. " + remainSec + " sn sonra tekrar deneyin."
                    ));
                    return;
                }
            }

            AuthMatch authMatch = authenticateEncryptedCredential(authMsg, crypto);
            if (authMsg.type() != Type.PAIR_REQUEST || authMatch == AuthMatch.NONE) {
                synchronized (this) {
                    failedAuthAttempts++;
                    if (failedAuthAttempts >= 5) {
                        authLockoutUntilMs = System.currentTimeMillis() + 30_000L;
                        failedAuthAttempts = 0;
                    }
                }
                sendEncryptedDirect(writer, crypto, SyncMessage.create(
                        Type.PAIR_REJECT,
                        settings.deviceName(),
                        "",
                        "Eşleştirme kodu veya token hatalı."
                ));
                notifyStatus(Language.text("Yetkisiz bağlantı denemesi reddedildi.", "Unauthorized connection attempt rejected."));
                return;
            }

            socket.setSoTimeout(SESSION_READ_TIMEOUT_MS);
            String peerName = authMsg.senderDevice().isBlank() ? "Android Cihaz" : authMsg.senderDevice();
            String sessionToken;
            PairingPayload p;
            synchronized (this) {
                p = state.pairingPayload();
                sessionToken = p.token();
            }

            String serverProof;
            try {
                if (authMatch == AuthMatch.CODE) {
                    String expectedCode = p.pairingCode().replace("-", "").trim();
                    serverProof = crypto.computeAuthProof(expectedCode, "SERVER_OK_CODE:" + sessionToken);
                } else {
                    serverProof = crypto.computeAuthProof(sessionToken, "SERVER_OK:");
                }
            } catch (GeneralSecurityException ex) {
                return;
            }

            // PAIR_OK'i diger thread'lerin medya/pano/ping gondermesinden ONCE kesin ilk mesaj olarak yaz.
            if (!sendEncryptedDirect(writer, crypto, SyncMessage.create(Type.PAIR_OK, settings.deviceName(), sessionToken, serverProof))) {
                return;
            }

            synchronized (this) {
                failedAuthAttempts = 0;
                authLockoutUntilMs = 0L;
                closeActiveClient();
                activeClientSocket = socket;
                phoneBatteryPercent = -1;
                synchronized (writeLock) {
                    activeClientWriter = writer;
                    activeClientCrypto = crypto;
                }
                pairingStore.save(new StoredPairing(p.pairingCode(), p.token(), peerName));
                ConnectionMode activeMode = (enableBluetoothBridge
                        && socket.getInetAddress() != null
                        && socket.getInetAddress().isLoopbackAddress())
                        ? ConnectionMode.BLUETOOTH
                        : ConnectionMode.QR_WIFI;
                state = new ConnectionState(true, peerName, activeMode, p);
            }
            notifyStateChanged();
            notifyStatus(peerName + Language.text(" bağlandı (AES-256-GCM şifreli).", " connected (AES-256-GCM encrypted)."));

            String wireLine;
            while (running && (wireLine = readUtf8Line(bufferedIn, MAX_SESSION_LINE_BYTES)) != null) {
                String plainLine;
                try {
                    plainLine = crypto.decryptLine(wireLine);
                } catch (GeneralSecurityException | IllegalArgumentException ex) {
                    notifyStatus(Language.text("Şifre doğrulama hatası nedeniyle bağlantı sonlandırıldı.", "Disconnected because message authentication failed."));
                    break;
                }
                if (!processClientLine(socket, plainLine, writer, crypto, sessionToken)) {
                    break;
                }
            }
        } catch (IOException ignored) {
        } finally {
            synchronized (this) {
                if (activeClientSocket == client) {
                    handleClientDisconnected();
                }
            }
            clientSlots.release();
        }
    }

    private boolean processClientLine(Socket client, String line, PrintWriter writer, SessionCrypto crypto, String expectedToken) {
        SyncMessage msg;
        try {
            msg = SyncMessage.fromJson(line);
        } catch (Exception ex) {
            return true;
        }

        if (!expectedToken.equals(msg.token())) {
            return true;
        }

        switch (msg.type()) {
            case FILE_RESULT -> {
                synchronized (this) {
                    if (client == activeClientSocket) fileReceipts.receive(msg.payload());
                }
            }
            case BATTERY_STATE -> {
                String payload = msg.payload();
                if (!payload.matches("0|[1-9][0-9]?|100")) {
                    return true;
                }
                synchronized (this) {
                    if (activeClientSocket != client || !state.connected()) {
                        return true;
                    }
                    phoneBatteryPercent = Integer.parseInt(payload);
                }
                for (Listener listener : listeners) {
                    listener.onMessageReceived(msg);
                }
            }
            case CLIP_TEXT, FILE_START, FILE_CHUNK, FILE_END, MOUSE_EVENT, KEY_EVENT, GAMEPAD_EVENT, NOTIFICATION, MEDIA_STATE, MEDIA_COMMAND, SCREEN_CONTROL, PONG -> {
                for (Listener listener : listeners) {
                    listener.onMessageReceived(msg);
                }
            }
            case PING -> sendEncryptedDirect(
                    writer,
                    crypto,
                    SyncMessage.create(Type.PONG, settings.deviceName(), expectedToken, msg.payload())
            );
            case DISCONNECT -> {
                synchronized (this) {
                    if (activeClientSocket == client) {
                        handleClientDisconnected();
                    }
                }
                return false;
            }
            default -> {
            }
        }
        return true;
    }

    private void handleIncomingScreenStream(Socket socket, InputStream rawIn, OutputStream rawOut, SyncMessage streamReq) throws IOException {
        String[] parts = streamReq.payload() == null ? new String[0] : streamReq.payload().split("\\|");
        String streamNonce = parts.length >= 3 ? parts[2].trim() : "";
        if (!isValidHexNonce(streamNonce)) {
            rawOut.write("ERR\n".getBytes(StandardCharsets.UTF_8));
            rawOut.flush();
            return;
        }

        byte[] videoAesKey;
        byte[] videoIvPrefix;
        ScreenStreamHandler handler = this.screenStreamHandler;
        synchronized (this) {
            if (!state.connected()
                    || activeClientCrypto == null
                    || handler == null
                    || usedVideoStreamNonces.size() >= MAX_STREAM_NONCES_PER_SESSION
                    || !usedVideoStreamNonces.add(streamNonce)) {
                rawOut.write("ERR\n".getBytes(StandardCharsets.UTF_8));
                rawOut.flush();
                return;
            }
            if (!activeClientCrypto.verifyAuthProof(
                    state.pairingPayload().token(),
                    "VIDEO_STREAM:" + streamNonce,
                    streamReq.token())) {
                usedVideoStreamNonces.remove(streamNonce);
                rawOut.write("ERR\n".getBytes(StandardCharsets.UTF_8));
                rawOut.flush();
                return;
            }
            try {
                videoAesKey = activeClientCrypto.deriveSubKey("AgaBridge-Video-AES256-GCM-v2|" + streamNonce);
                videoIvPrefix = Arrays.copyOf(activeClientCrypto.deriveSubKey("AgaBridge-Video-IV-v2|" + streamNonce), 4);
            } catch (GeneralSecurityException ex) {
                usedVideoStreamNonces.remove(streamNonce);
                rawOut.write("ERR\n".getBytes(StandardCharsets.UTF_8));
                rawOut.flush();
                return;
            }
        }

        int w = 720;
        int h = 1280;
        int fps = 30;
        try {
            if (parts.length >= 1) {
                String[] wh = parts[0].split("x");
                if (wh.length == 2) {
                    w = Math.max(128, Math.min(4096, Integer.parseInt(wh[0].trim())));
                    h = Math.max(128, Math.min(4096, Integer.parseInt(wh[1].trim())));
                }
            }
            if (parts.length >= 2) {
                fps = Math.max(5, Math.min(120, Integer.parseInt(parts[1].trim())));
            }
        } catch (Exception ignored) {
        }

        socket.setSoTimeout(0);
        rawOut.write("OK\n".getBytes(StandardCharsets.UTF_8));
        rawOut.flush();
        handler.onIncomingStream(socket, rawIn, videoAesKey, videoIvPrefix, w, h, fps);
    }

    private static boolean isValidHexNonce(String s) {
        if (s == null || s.length() < 16 || s.length() > 64) {
            return false;
        }
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            boolean hex = (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F');
            if (!hex) {
                return false;
            }
        }
        return true;
    }

    private static String readUtf8Line(InputStream in, int maxBytes) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream(256);
        int b;
        while ((b = in.read()) != -1) {
            if (b == '\n') {
                byte[] bytes = buf.toByteArray();
                int len = bytes.length;
                if (len > 0 && bytes[len - 1] == '\r') {
                    len--;
                }
                return new String(bytes, 0, len, StandardCharsets.UTF_8);
            }
            if (buf.size() >= maxBytes) {
                throw new IOException(Language.text("Satir siniri asildi.", "Line length limit exceeded."));
            }
            buf.write(b);
        }
        return buf.size() > 0 ? buf.toString(StandardCharsets.UTF_8) : null;
    }

    private synchronized AuthMatch authenticateEncryptedCredential(SyncMessage authMsg, SessionCrypto crypto) {
        PairingPayload current = state.pairingPayload();
        boolean tokenMatch = !current.token().isBlank()
                && crypto.verifyAuthProof(current.token(), "CLIENT_TOKEN:", authMsg.token());
        if (tokenMatch) {
            return AuthMatch.TOKEN;
        }
        String expectedCode = current.pairingCode().replace("-", "").trim();
        boolean codeMatch = !expectedCode.isBlank()
                && crypto.verifyAuthProof(expectedCode, "CLIENT_CODE:", authMsg.payload());
        return codeMatch ? AuthMatch.CODE : AuthMatch.NONE;
    }

    private boolean sendEncryptedDirect(PrintWriter writer, SessionCrypto crypto, SyncMessage msg) {
        synchronized (writeLock) {
            if (writer == null || crypto == null) {
                return false;
            }
            try {
                writer.println(crypto.encryptLine(msg.toJson()));
                return !writer.checkError();
            } catch (GeneralSecurityException ex) {
                return false;
            }
        }
    }

    private boolean sendRawMessage(SyncMessage msg) {
        synchronized (writeLock) {
            if (activeClientWriter == null || activeClientCrypto == null) {
                return false;
            }
            try {
                activeClientWriter.println(activeClientCrypto.encryptLine(msg.toJson()));
                return !activeClientWriter.checkError();
            } catch (GeneralSecurityException ex) {
                return false;
            }
        }
    }

    private synchronized void handleClientDisconnected() {
        boolean wasConnected = state.connected() && activeClientSocket != null;
        closeActiveClient();
        if (wasConnected) {
            state = ConnectionState.disconnected(state.mode(), state.pairingPayload());
            notifyStateChanged();
            notifyStatus(Language.text("Telefon bağlantısı kesildi. Yeniden bağlantı bekleniyor.", "Phone disconnected. Waiting for reconnection."));
        }
    }

    private void closeActiveClient() {
        fileReceipts.connectionClosed();
        phoneBatteryPercent = -1;
        usedVideoStreamNonces.clear();
        synchronized (writeLock) {
            activeClientWriter = null;
            activeClientCrypto = null;
        }
        if (activeClientSocket != null) {
            try {
                activeClientSocket.close();
            } catch (IOException ignored) {
            }
            activeClientSocket = null;
        }
    }

    private void closeServerSocket() {
        if (serverSocket != null) {
            try {
                serverSocket.close();
            } catch (IOException ignored) {
            }
            serverSocket = null;
        }
    }

    private void closeDiscoverySocket() {
        if (discoverySocket != null) {
            discoverySocket.close();
            discoverySocket = null;
        }
    }

    private PairingPayload loadOrCreatePairingPayload() {
        StoredPairing stored = pairingStore.load();
        if (stored.isValid()) {
            return new PairingPayload(
                    ProtocolConstants.PROTOCOL_VERSION,
                    detectLocalLanIp(),
                    settings.port(),
                    stored.pairingCode(),
                    stored.token(),
                    settings.deviceName()
            );
        }
        PairingPayload created = buildNewPairingPayload();
        pairingStore.save(new StoredPairing(created.pairingCode(), created.token(), ""));
        return created;
    }

    private PairingPayload buildNewPairingPayload() {
        int part1 = 100 + random.nextInt(900);
        int part2 = 100 + random.nextInt(900);
        String code = part1 + "-" + part2;
        String token = generateToken(32);
        String host = detectLocalLanIp();
        return new PairingPayload(
                ProtocolConstants.PROTOCOL_VERSION,
                host,
                settings.port(),
                code,
                token,
                settings.deviceName()
        );
    }

    private String generateToken(int length) {
        StringBuilder sb = new StringBuilder(length);
        for (int i = 0; i < length; i++) {
            sb.append(HEX_CHARS.charAt(random.nextInt(HEX_CHARS.length())));
        }
        return sb.toString();
    }

    private static String detectLocalLanIp() {
        // 1. OS varsayilan yonlendirme tablosundan gercek cikis yerel IPv4 adresini sorgula (paket gondermez).
        String routedIp = detectRoutedLocalIp();
        if (routedIp != null) {
            return routedIp;
        }

        // 2. Internetsiz yerel aglarda aktif arayuzleri puanlayarak en dogru LAN IP'sini sec.
        String bestIp = null;
        int bestScore = Integer.MIN_VALUE;
        try {
            Enumeration<NetworkInterface> interfaces = NetworkInterface.getNetworkInterfaces();
            while (interfaces != null && interfaces.hasMoreElements()) {
                NetworkInterface nif = interfaces.nextElement();
                if (!nif.isUp() || nif.isLoopback() || nif.isVirtual() || isLikelyVirtualAdapter(nif)) {
                    continue;
                }
                int ifaceScore = scoreNetworkInterface(nif);
                Enumeration<InetAddress> addresses = nif.getInetAddresses();
                while (addresses.hasMoreElements()) {
                    InetAddress addr = addresses.nextElement();
                    if (addr instanceof Inet4Address ipv4 && ipv4.isSiteLocalAddress()) {
                        String host = ipv4.getHostAddress();
                        int score = ifaceScore + scoreIpv4Subnet(host);
                        if (score > bestScore) {
                            bestScore = score;
                            bestIp = host;
                        }
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return bestIp != null ? bestIp : "127.0.0.1";
    }

    private static String detectRoutedLocalIp() {
        String[] probes = {"1.1.1.1", "8.8.8.8", "192.168.1.1"};
        for (String target : probes) {
            try (DatagramSocket s = new DatagramSocket()) {
                s.connect(InetAddress.getByName(target), 53);
                InetAddress local = s.getLocalAddress();
                if (local instanceof Inet4Address ipv4 && !ipv4.isLoopbackAddress() && ipv4.isSiteLocalAddress()) {
                    NetworkInterface nif = NetworkInterface.getByInetAddress(ipv4);
                    if (nif == null || (!nif.isVirtual() && !isLikelyVirtualAdapter(nif))) {
                        return ipv4.getHostAddress();
                    }
                }
            } catch (Exception ignored) {
            }
        }
        return null;
    }

    private static String findLocalIpInSameSubnet(Inet4Address peerIpv4) {
        byte[] peerBytes = peerIpv4.getAddress();
        int peerInt = ipv4BytesToInt(peerBytes);
        String bestIp = null;
        int bestPrefix = -1;
        try {
            Enumeration<NetworkInterface> interfaces = NetworkInterface.getNetworkInterfaces();
            while (interfaces != null && interfaces.hasMoreElements()) {
                NetworkInterface nif = interfaces.nextElement();
                if (!nif.isUp() || nif.isLoopback() || nif.isVirtual() || isLikelyVirtualAdapter(nif)) {
                    continue;
                }
                for (InterfaceAddress ifAddr : nif.getInterfaceAddresses()) {
                    InetAddress local = ifAddr.getAddress();
                    if (!(local instanceof Inet4Address localIpv4) || localIpv4.isLoopbackAddress()) {
                        continue;
                    }
                    short prefixLen = ifAddr.getNetworkPrefixLength();
                    if (prefixLen <= 0 || prefixLen > 32) {
                        prefixLen = 24;
                    }
                    int mask = prefixLen == 32 ? -1 : (-1 << (32 - prefixLen));
                    int localInt = ipv4BytesToInt(localIpv4.getAddress());
                    if ((localInt & mask) == (peerInt & mask) && prefixLen > bestPrefix) {
                        bestPrefix = prefixLen;
                        bestIp = localIpv4.getHostAddress();
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return bestIp;
    }

    private static int ipv4BytesToInt(byte[] b) {
        return ((b[0] & 0xFF) << 24)
                | ((b[1] & 0xFF) << 16)
                | ((b[2] & 0xFF) << 8)
                | (b[3] & 0xFF);
    }

    private static int scoreNetworkInterface(NetworkInterface nif) {
        String name = (nif.getName() + " " + nif.getDisplayName()).toLowerCase(Locale.ROOT);
        int score = 0;
        if (name.contains("wlan") || name.contains("wlp") || name.contains("wi-fi")
                || name.contains("wifi") || name.contains("wireless") || name.contains("kablosuz")
                || name.contains("802.11")) {
            score += 40;
        } else if (name.contains("eth") || name.contains("enp") || name.contains("eno")
                || name.contains("ens") || name.contains("ethernet") || name.contains("yerel ağ")
                || name.contains("yerel ag") || name.contains("gigabit")) {
            score += 35;
        } else if (name.contains("usb") || name.contains("rndis")) {
            score += 10;
        }
        return score;
    }

    private static int scoreIpv4Subnet(String host) {
        if (host.startsWith("192.168.")) {
            return 30;
        }
        if (host.startsWith("10.")) {
            return 20;
        }
        if (host.startsWith("172.")) {
            return 10;
        }
        return 0;
    }

    private static boolean isLikelyVirtualAdapter(NetworkInterface nif) {
        String shortName = nif.getName() == null ? "" : nif.getName().toLowerCase(Locale.ROOT);
        String displayName = nif.getDisplayName() == null ? "" : nif.getDisplayName().toLowerCase(Locale.ROOT);
        String combined = shortName + " " + displayName;
        return shortName.startsWith("zt")
                || shortName.startsWith("wg")
                || shortName.startsWith("utun")
                || shortName.startsWith("tun")
                || shortName.startsWith("tap")
                || shortName.startsWith("pan")
                || shortName.startsWith("bnep")
                || shortName.startsWith("virbr")
                || shortName.startsWith("veth")
                || shortName.startsWith("br-")
                || shortName.startsWith("docker")
                || combined.contains("vethernet")
                || combined.contains("virtualbox")
                || combined.contains("vbox")
                || combined.contains("vmware")
                || combined.contains("vmnet")
                || combined.contains("hyper-v")
                || combined.contains("wsl")
                || combined.contains("docker")
                || combined.contains("podman")
                || combined.contains("cni")
                || combined.contains("waydroid")
                || combined.contains("lxd")
                || combined.contains("lxc")
                || combined.contains("tailscale")
                || combined.contains("wireguard")
                || combined.contains("nordlynx")
                || combined.contains("proton")
                || combined.contains("zerotier")
                || combined.contains("hamachi")
                || combined.contains("dummy")
                || combined.contains("personal area network")
                || combined.contains("bluetooth")
                || combined.contains("tap-windows")
                || combined.contains("wintun")
                || combined.contains("teredo")
                || combined.contains("isatap")
                || combined.contains("loopback")
                || combined.contains("npcap")
                || combined.contains("virtual")
                || combined.contains("vpn");
    }

    private void notifyStateChanged() {
        ConnectionState snapshot = getState();
        for (Listener listener : listeners) {
            listener.onConnectionStateChanged(snapshot);
        }
    }

    private void notifyStatus(String message) {
        for (Listener listener : listeners) {
            listener.onTransportStatus(message);
        }
    }
}
