package agabridge;

import agabridge.model.AppSettings;
import agabridge.model.ClipboardItem;
import agabridge.model.ClipboardItem.Source;
import agabridge.model.ConnectionMode;
import agabridge.model.ConnectionState;
import agabridge.model.NotificationItem;
import agabridge.protocol.DiscoveryPacket;
import agabridge.protocol.PairingPayload;
import agabridge.protocol.SessionCrypto;
import agabridge.protocol.SyncMessage;
import agabridge.protocol.SyncMessage.Type;
import java.security.KeyPair;
import agabridge.service.ClipboardHistoryStore;
import agabridge.service.ClipboardService;
import agabridge.service.IncomingFileReceiver;
import agabridge.service.InstanceCoordinator;
import agabridge.service.LanSyncTransport;
import agabridge.service.PairingStore;
import agabridge.service.ScreenMirrorService;
import agabridge.service.SettingsStore;
import agabridge.service.SyncTransport;
import agabridge.service.WindowsGamepadDriverInstaller;
import agabridge.ui.ClipboardView;
import agabridge.ui.HomeView;
import agabridge.ui.NotificationsView;
import agabridge.ui.Theme;
import agabridge.ui.UiZoom;
import java.awt.image.BufferedImage;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.util.List;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Base64;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Protokol, UDP kesif, ayar saklama, kalici eslestirme ve gercek LAN TCP soket testleri.
 */
public class CoreVerificationTest {
    public static void main(String[] args) throws Exception {
        agabridge.ui.BrandIconVerification.verify();
        testPairingPayloadRoundTrip();
        testSyncMessageJsonRoundTrip();
        testDiscoveryPacketRoundTrip();
        testSettingsStoreRoundTrip();
        testClipboardHistoryPersistenceAndChronologicalOrder();
        testLanTransportRealTcpAndUdpDiscovery();
        testFastRestartReuseAddressAndConcurrentCrypto();
        testInstanceCoordinatorAndStaleDisconnectIsolation();
        testScreenMirrorEncryptedBinaryAndLiveFfmpeg();
        testHomeViewAndUiZoomHeadless();
        testKaroHistoryActions();
        testIncomingFileReceiverAndPermissionsAndSha256();
        System.out.println("ALL CORE TESTS PASSED");
    }

    private static void testPairingPayloadRoundTrip() {
        PairingPayload original = new PairingPayload(
                1,
                "192.168.1.42",
                8765,
                "482-910",
                "a1b2c3d4e5f60708",
                "Masaüstü PC (Ev)"
        );
        String uri = original.toQrUri();
        PairingPayload parsed = PairingPayload.parseQrUri(uri);
        assert original.equals(parsed) : "PairingPayload round-trip uyusmadi: " + parsed;

        String btUri = original.toBluetoothQrUri("aa:bb:cc:dd:ee:ff");
        assert btUri.contains("mode=bt") : "Bluetooth QR mode eksik: " + btUri;
        assert btUri.contains("bt=AA%3ABB%3ACC%3ADD%3AEE%3AFF") : "Bluetooth QR MAC eksik: " + btUri;
        assert btUri.contains("code=482-910") : "Bluetooth QR code eksik: " + btUri;
        assert btUri.contains("token=a1b2c3d4e5f60708") : "Bluetooth QR token eksik: " + btUri;
    }

    private static void testSyncMessageJsonRoundTrip() {
        String text = "Merhaba \"AgaBridge\"\nSatır 2\t\\test\\ Türkçe: ğüşıöç";
        SyncMessage original = SyncMessage.create(
                Type.CLIP_TEXT,
                "Masaüstü-PC",
                "tok123",
                text
        );
        String json = original.toJson();
        SyncMessage parsed = SyncMessage.fromJson(json);
        assert original.equals(parsed) : "SyncMessage round-trip uyusmadi: " + parsed;

        for (Type screenType : new Type[]{Type.SCREEN_CONTROL, Type.SCREEN_TOUCH, Type.SCREEN_STREAM}) {
            SyncMessage msg = SyncMessage.create(screenType, "Pixel", "tok", "START|960|3000|30");
            SyncMessage dec = SyncMessage.fromJson(msg.toJson());
            assert msg.equals(dec) : "Ekran mesaji round-trip uyusmadi: " + screenType;
        }
    }

    private static void testDiscoveryPacketRoundTrip() {
        DiscoveryPacket original = DiscoveryPacket.announce("Masaüstü-PC", "192.168.1.15", 8765);
        DiscoveryPacket parsed = DiscoveryPacket.fromJson(original.toJson());
        assert original.equals(parsed) : "DiscoveryPacket round-trip uyusmadi: " + parsed;
    }

    private static void testSettingsStoreRoundTrip() throws Exception {
        Path tempDir = Files.createTempDirectory("agabridge-test");
        Path file = tempDir.resolve("settings.properties");
        SettingsStore store = new SettingsStore(file);

        AppSettings custom = new AppSettings(
                "Ofis-Linux",
                ConnectionMode.BLUETOOTH,
                9123,
                false,
                true,
                true,
                50,
                false,
                120,
                true,
                true
        );
        store.save(custom);
        AppSettings loaded = store.load();
        assert custom.equals(loaded) : "SettingsStore round-trip uyusmadi: " + loaded;

        Files.deleteIfExists(file);
        Files.deleteIfExists(tempDir);
    }

    private static void testClipboardHistoryPersistenceAndChronologicalOrder() throws Exception {
        Path tempDir = Files.createTempDirectory("agabridge-history-test");
        Path historyFile = tempDir.resolve("history.jsonl");

        ClipboardService service1 = new ClipboardService(new ClipboardHistoryStore(historyFile));
        service1.addItem("Ucuncu", Source.DESKTOP, 3000L, false);
        service1.addItem("Birinci", Source.DESKTOP, 1000L, false);
        service1.addItem("Ikinci", Source.DESKTOP, 2000L, false);
        service1.addItem("ZatenSenkron", Source.DESKTOP, 500L, true);

        // Yeni servis ornegi diskten yuklemeli ve bekleyenleri saat sirasiyla vermeli
        ClipboardService service2 = new ClipboardService(new ClipboardHistoryStore(historyFile));
        var snapshot = service2.getHistorySnapshot();
        assert snapshot.size() == 4;
        assert "Ucuncu".equals(snapshot.get(0).content());

        var pending = service2.getUnsyncedDesktopItemsChronological();
        assert pending.size() == 3;
        assert "Birinci".equals(pending.get(0).content());
        assert "Ikinci".equals(pending.get(1).content());
        assert "Ucuncu".equals(pending.get(2).content());

        service2.markDesktopItemsSynced();
        assert service2.getUnsyncedDesktopItemsChronological().isEmpty();

        Files.deleteIfExists(historyFile);
        Files.deleteIfExists(tempDir);
    }

    private static void testLanTransportRealTcpAndUdpDiscovery() throws Exception {
        Path tempDir = Files.createTempDirectory("agabridge-pairing-test");
        Path pairingFile = tempDir.resolve("pairing.properties");
        PairingStore pairingStore = new PairingStore(pairingFile);
        int testDiscoveryPort = 18766;

        LanSyncTransport server1 = new LanSyncTransport(pairingStore, testDiscoveryPort);
        CountDownLatch connectedLatch = new CountDownLatch(1);
        CountDownLatch msgLatch = new CountDownLatch(1);
        AtomicReference<SyncMessage> serverReceived = new AtomicReference<>();

        server1.addListener(new SyncTransport.Listener() {
            @Override
            public void onConnectionStateChanged(ConnectionState newState) {
                if (newState.connected()) {
                    connectedLatch.countDown();
                }
            }

            @Override
            public void onMessageReceived(SyncMessage message) {
                serverReceived.set(message);
                msgLatch.countDown();
            }

            @Override
            public void onTransportStatus(String statusMessage) {
            }
        });

        AppSettings testSettings = new AppSettings("Test-PC", ConnectionMode.QR_WIFI, 0, false, false, false, 50);
        server1.start(testSettings);

        String savedToken;
        try {
            int port = server1.getBoundPort();
            savedToken = server1.getState().pairingPayload().token();

            // 1. UDP PROBE -> ANNOUNCE dogrulamasi
            try (DatagramSocket probeSocket = new DatagramSocket()) {
                probeSocket.setSoTimeout(2000);
                byte[] probeBytes = DiscoveryPacket.probe("TestPhone").toJson().getBytes(StandardCharsets.UTF_8);
                probeSocket.send(new DatagramPacket(probeBytes, probeBytes.length, InetAddress.getByName("127.0.0.1"), testDiscoveryPort));

                byte[] buf = new byte[1024];
                DatagramPacket replyPacket = new DatagramPacket(buf, buf.length);
                probeSocket.receive(replyPacket);
                DiscoveryPacket reply = DiscoveryPacket.fromJson(
                        new String(replyPacket.getData(), replyPacket.getOffset(), replyPacket.getLength(), StandardCharsets.UTF_8)
                );
                assert DiscoveryPacket.KIND_ANNOUNCE.equals(reply.kind());
                assert port == reply.tcpPort();
                assert "Test-PC".equals(reply.deviceName());
            }

            // 2a. Sifresiz PAIR_REQUEST reddi
            try (
                    Socket plainSocket = new Socket("127.0.0.1", port);
                    PrintWriter plainOut = new PrintWriter(new OutputStreamWriter(plainSocket.getOutputStream(), StandardCharsets.UTF_8), true);
                    BufferedReader plainIn = new BufferedReader(new InputStreamReader(plainSocket.getInputStream(), StandardCharsets.UTF_8))
            ) {
                plainOut.println(SyncMessage.create(Type.PAIR_REQUEST, "EvilPhone", savedToken, "").toJson());
                SyncMessage plainReply = SyncMessage.fromJson(plainIn.readLine());
                assert plainReply.type() == Type.PAIR_REJECT : "Sifresiz PAIR_REQUEST reddedilmeliydi.";
            }

            // 2b. Sifreli el sikisma + hatali token reddi
            try (
                    Socket badSocket = new Socket("127.0.0.1", port);
                    PrintWriter badOut = new PrintWriter(new OutputStreamWriter(badSocket.getOutputStream(), StandardCharsets.UTF_8), true);
                    BufferedReader badIn = new BufferedReader(new InputStreamReader(badSocket.getInputStream(), StandardCharsets.UTF_8))
            ) {
                SessionCrypto badCrypto = performClientKeyExchange(badOut, badIn, "EvilPhone");
                String badProof = badCrypto.computeAuthProof("wrong-token", "CLIENT_TOKEN:");
                badOut.println(badCrypto.encryptLine(SyncMessage.create(Type.PAIR_REQUEST, "EvilPhone", badProof, "").toJson()));
                SyncMessage badReply = SyncMessage.fromJson(badCrypto.decryptLine(badIn.readLine()));
                assert badReply.type() == Type.PAIR_REJECT : "Hatali token reddedilmeliydi.";
            }

            // 3. Gecerli token ile sifreli cift yonlu aktarim
            try (
                    Socket phoneSocket = new Socket("127.0.0.1", port);
                    PrintWriter phoneOut = new PrintWriter(new OutputStreamWriter(phoneSocket.getOutputStream(), StandardCharsets.UTF_8), true);
                    BufferedReader phoneIn = new BufferedReader(new InputStreamReader(phoneSocket.getInputStream(), StandardCharsets.UTF_8))
            ) {
                SessionCrypto crypto = performClientKeyExchange(phoneOut, phoneIn, "AgaPhone");
                String tokenProof = crypto.computeAuthProof(savedToken, "CLIENT_TOKEN:");
                phoneOut.println(crypto.encryptLine(SyncMessage.create(Type.PAIR_REQUEST, "AgaPhone", tokenProof, "").toJson()));
                String pairWire = phoneIn.readLine();
                assert pairWire.startsWith(SessionCrypto.ENC_PREFIX) : "Sunucu yaniti sifreli olmaliydi.";
                SyncMessage pairReply = SyncMessage.fromJson(crypto.decryptLine(pairWire));
                assert pairReply.type() == Type.PAIR_OK : "Gecerli token onaylanmaliydi.";
                assert crypto.verifyAuthProof(pairReply.token(), "SERVER_OK:", pairReply.payload()) : "Sunucu HMAC kaniti dogrulanmaliydi.";
                assert connectedLatch.await(2, TimeUnit.SECONDS) : "Sunucu bagli durumuna gecmedi.";

                phoneOut.println(crypto.encryptLine(SyncMessage.create(Type.CLIP_TEXT, "AgaPhone", savedToken, "Telefondan merhaba").toJson()));
                assert msgLatch.await(2, TimeUnit.SECONDS) : "Sunucu gelen mesaji almadi.";
                assert "Telefondan merhaba".equals(serverReceived.get().payload());

                server1.sendClipboard("Masaüstünden selam");
                String desktopWire = phoneIn.readLine();
                assert desktopWire.startsWith(SessionCrypto.ENC_PREFIX) && !desktopWire.contains("Masaüstünden") : "Trafik sifreli olmaliydi.";
                SyncMessage fromDesktop = SyncMessage.fromJson(crypto.decryptLine(desktopWire));
                assert fromDesktop.type() == Type.CLIP_TEXT;
                assert "Masaüstünden selam".equals(fromDesktop.payload());

                // Phone battery uses the regular connection and does not replace a valid reading with invalid data.
                assert server1.getPhoneBatteryPercent() == -1 : "Pil verisi gelmeden yüzde gösterilmemeli.";
                phoneOut.println(crypto.encryptLine(SyncMessage.create(Type.BATTERY_STATE, "AgaPhone", savedToken, "73").toJson()));
                phoneOut.println(crypto.encryptLine(SyncMessage.create(Type.BATTERY_STATE, "AgaPhone", savedToken, "101").toJson()));
                phoneOut.println(crypto.encryptLine(SyncMessage.create(Type.PING, "AgaPhone", savedToken, "battery-order").toJson()));
                SyncMessage batteryOrder = SyncMessage.fromJson(crypto.decryptLine(phoneIn.readLine()));
                assert batteryOrder.type() == Type.PONG && "battery-order".equals(batteryOrder.payload());
                assert server1.getPhoneBatteryPercent() == 73 : "Geçerli pil yüzdesi alınmalı ve korunmalı.";
                phoneOut.println(crypto.encryptLine(SyncMessage.create(Type.BATTERY_STATE, "AgaPhone", savedToken, "0").toJson()));
                phoneOut.println(crypto.encryptLine(SyncMessage.create(Type.PING, "AgaPhone", savedToken, "battery-zero").toJson()));
                SyncMessage batteryZero = SyncMessage.fromJson(crypto.decryptLine(phoneIn.readLine()));
                assert batteryZero.type() == Type.PONG && server1.getPhoneBatteryPercent() == 0 : "Yüzde 0 da geçerli.";

                // 3a-2. Uzak fare durum bildirimi ve fare olayi aktarimi
                server1.sendMouseState(true);
                SyncMessage mouseStateMsg = SyncMessage.fromJson(crypto.decryptLine(phoneIn.readLine()));
                assert mouseStateMsg.type() == Type.MOUSE_STATE;
                assert "ENABLED".equals(mouseStateMsg.payload());

                CountDownLatch mouseLatch = new CountDownLatch(1);
                CountDownLatch keyLatch = new CountDownLatch(1);
                AtomicReference<SyncMessage> mouseReceived = new AtomicReference<>();
                AtomicReference<SyncMessage> keyReceived = new AtomicReference<>();
                server1.addListener(new SyncTransport.Listener() {
                    @Override
                    public void onConnectionStateChanged(ConnectionState newState) {
                    }

                    @Override
                    public void onMessageReceived(SyncMessage message) {
                        if (message.type() == Type.MOUSE_EVENT) {
                            mouseReceived.set(message);
                            mouseLatch.countDown();
                        } else if (message.type() == Type.KEY_EVENT) {
                            keyReceived.set(message);
                            keyLatch.countDown();
                        }
                    }

                    @Override
                    public void onTransportStatus(String statusMessage) {
                    }
                });
                phoneOut.println(crypto.encryptLine(SyncMessage.create(Type.MOUSE_EVENT, "AgaPhone", savedToken, "MOVE|12|-8").toJson()));
                assert mouseLatch.await(2, TimeUnit.SECONDS) : "Sunucu MOUSE_EVENT almadi.";
                assert "MOVE|12|-8".equals(mouseReceived.get().payload());

                phoneOut.println(crypto.encryptLine(SyncMessage.create(Type.KEY_EVENT, "AgaPhone", savedToken, "TEXT|merhaba").toJson()));
                assert keyLatch.await(2, TimeUnit.SECONDS) : "Sunucu KEY_EVENT almadi.";
                assert "TEXT|merhaba".equals(keyReceived.get().payload());

                phoneOut.println(crypto.encryptLine(SyncMessage.create(Type.KEY_EVENT, "AgaPhone", savedToken, "COMBO|CTRL|S").toJson()));
                SyncMessage comboProbe = SyncMessage.fromJson(SyncMessage.create(Type.KEY_EVENT, "AgaPhone", savedToken, "COMBO|CTRL|S").toJson());
                assert "COMBO|CTRL|S".equals(comboProbe.payload());

                // 3a-3. Gamepad durum/olay aktarimi ve PING/PONG payload yansitma
                server1.sendGamepadState(true);
                SyncMessage gamepadStateMsg = SyncMessage.fromJson(crypto.decryptLine(phoneIn.readLine()));
                assert gamepadStateMsg.type() == Type.GAMEPAD_STATE;
                assert "ENABLED".equals(gamepadStateMsg.payload());

                CountDownLatch gamepadLatch = new CountDownLatch(1);
                AtomicReference<SyncMessage> gamepadReceived = new AtomicReference<>();
                server1.addListener(new SyncTransport.Listener() {
                    @Override
                    public void onConnectionStateChanged(ConnectionState newState) {
                    }

                    @Override
                    public void onMessageReceived(SyncMessage message) {
                        if (message.type() == Type.GAMEPAD_EVENT) {
                            gamepadReceived.set(message);
                            gamepadLatch.countDown();
                        }
                    }

                    @Override
                    public void onTransportStatus(String statusMessage) {
                    }
                });
                phoneOut.println(crypto.encryptLine(SyncMessage.create(Type.GAMEPAD_EVENT, "AgaPhone", savedToken, "BTN|A|1").toJson()));
                assert gamepadLatch.await(2, TimeUnit.SECONDS) : "Sunucu GAMEPAD_EVENT almadi.";
                assert "BTN|A|1".equals(gamepadReceived.get().payload());

                phoneOut.println(crypto.encryptLine(SyncMessage.create(Type.PING, "AgaPhone", savedToken, "123456789").toJson()));
                SyncMessage pongMsg = SyncMessage.fromJson(crypto.decryptLine(phoneIn.readLine()));
                assert pongMsg.type() == Type.PONG;
                assert "123456789".equals(pongMsg.payload());

                // 3b. Cok parcali sifreli dosya aktarimi (70 KB)
                byte[] sampleBytes = new byte[70_000];
                for (int i = 0; i < sampleBytes.length; i++) {
                    sampleBytes[i] = (byte) (i % 251);
                }
                Path sampleFile = tempDir.resolve("ornek.bin");
                Files.write(sampleFile, sampleBytes);
                var fileSent = new java.util.concurrent.FutureTask<>(() -> server1.sendFile(sampleFile.toFile(), null));
                Thread.startVirtualThread(fileSent);

                SyncMessage fStart = SyncMessage.fromJson(crypto.decryptLine(phoneIn.readLine()));
                assert fStart.type() == Type.FILE_START;
                assert fStart.payload().contains("|ornek.bin|70000");

                ByteArrayOutputStream receivedBytes = new ByteArrayOutputStream();
                while (true) {
                    SyncMessage fMsg = SyncMessage.fromJson(crypto.decryptLine(phoneIn.readLine()));
                    if (fMsg.type() == Type.FILE_END) {
                        break;
                    }
                    assert fMsg.type() == Type.FILE_CHUNK;
                    int sep = fMsg.payload().indexOf('|');
                    receivedBytes.write(Base64.getDecoder().decode(fMsg.payload().substring(sep + 1)));
                }
                assert Arrays.equals(sampleBytes, receivedBytes.toByteArray()) : "Dosya icerigi birebir eslesmeliydi.";
                assert !fileSent.isDone() : "Kayıt onayı gelmeden gönderici tamamlanmamalı.";
                String receiptId = fStart.payload().split("[|]", 2)[0];
                phoneOut.println(crypto.encryptLine(SyncMessage.create(Type.FILE_RESULT, "AgaPhone", savedToken, receiptId + "|OK").toJson()));
                assert fileSent.get(2, TimeUnit.SECONDS) == agabridge.protocol.FileReceipts.Result.SAVED;

                var rejected = new java.util.concurrent.FutureTask<>(() -> server1.sendFile(sampleFile.toFile(), null));
                Thread.startVirtualThread(rejected);
                SyncMessage rejectedStart = SyncMessage.fromJson(crypto.decryptLine(phoneIn.readLine()));
                assert rejectedStart.type() == Type.FILE_START;
                while (SyncMessage.fromJson(crypto.decryptLine(phoneIn.readLine())).type() != Type.FILE_END) { }
                String rejectedId = rejectedStart.payload().split("[|]", 2)[0];
                phoneOut.println(crypto.encryptLine(SyncMessage.create(Type.FILE_RESULT, "AgaPhone", savedToken, rejectedId + "|ERROR").toJson()));
                assert rejected.get(2, TimeUnit.SECONDS) == agabridge.protocol.FileReceipts.Result.REJECTED;

                var oldPeer = new java.util.concurrent.FutureTask<>(() -> server1.sendFile(sampleFile.toFile(), null));
                Thread.startVirtualThread(oldPeer);
                while (SyncMessage.fromJson(crypto.decryptLine(phoneIn.readLine())).type() != Type.FILE_END) { }
                assert oldPeer.get(10, TimeUnit.SECONDS) == agabridge.protocol.FileReceipts.Result.UNCONFIRMED
                        : "Eski istemci onay göndermediğinde başarı gösterilmemeli.";
                Files.deleteIfExists(sampleFile);

                // 3c. Telefondan masaustune cok parcali sifreli dosya aktarimi (Android \/ JSON kacisi dahil)
                byte[] phoneBytes = new byte[120_000];
                for (int i = 0; i < phoneBytes.length; i++) {
                    phoneBytes[i] = (byte) ((i * 37 + 11) & 0xFF);
                }
                CountDownLatch incomingEndLatch = new CountDownLatch(1);
                java.io.ByteArrayOutputStream assembledFromPhone = new java.io.ByteArrayOutputStream();
                AtomicReference<String> incomingFileMeta = new AtomicReference<>();
                server1.addListener(new SyncTransport.Listener() {
                    @Override
                    public void onConnectionStateChanged(ConnectionState newState) {
                    }

                    @Override
                    public void onMessageReceived(SyncMessage message) {
                        if (message.type() == Type.FILE_START) {
                            incomingFileMeta.set(message.payload());
                        } else if (message.type() == Type.FILE_CHUNK) {
                            int sep = message.payload().indexOf('|');
                            assembledFromPhone.writeBytes(Base64.getDecoder().decode(message.payload().substring(sep + 1)));
                        } else if (message.type() == Type.FILE_END) {
                            incomingEndLatch.countDown();
                        }
                    }

                    @Override
                    public void onTransportStatus(String statusMessage) {
                    }
                });
                String phoneFileId = "phone-file-1";
                String escapedStart = SyncMessage.create(Type.FILE_START, "AgaPhone", savedToken, phoneFileId + "|foto_test.bin|" + phoneBytes.length).toJson();
                phoneOut.println(crypto.encryptLine(escapedStart));
                for (int off = 0; off < phoneBytes.length; off += 49_152) {
                    int end = Math.min(phoneBytes.length, off + 49_152);
                    String b64 = Base64.getEncoder().encodeToString(Arrays.copyOfRange(phoneBytes, off, end));
                    String rawJson = SyncMessage.create(Type.FILE_CHUNK, "AgaPhone", savedToken, phoneFileId + "|" + b64).toJson();
                    phoneOut.println(crypto.encryptLine(rawJson.replace("/", "\\/")));
                }
                phoneOut.println(crypto.encryptLine(SyncMessage.create(Type.FILE_END, "AgaPhone", savedToken, phoneFileId).toJson()));
                assert incomingEndLatch.await(3, TimeUnit.SECONDS) : "Telefon -> Masaustu FILE_END ulasmadi.";
                assert (phoneFileId + "|foto_test.bin|" + phoneBytes.length).equals(incomingFileMeta.get());
                assert Arrays.equals(phoneBytes, assembledFromPhone.toByteArray()) : "Telefondan gelen dosya baytlari eslesmeliydi.";
                server1.disconnect();
                assert server1.getPhoneBatteryPercent() == -1 : "Bağlantı kapanınca eski pil verisi silinmeli.";
            }
        } finally {
            server1.stop();
        }

        // 4. Masaustu yeniden baslatilinca ayni token ile otomatik sifreli baglanma + yeni QR ile iptal
        LanSyncTransport server2 = new LanSyncTransport(pairingStore, testDiscoveryPort);
        server2.start(testSettings);
        try {
            int port2 = server2.getBoundPort();
            try (
                    Socket phoneReconnect = new Socket("127.0.0.1", port2);
                    PrintWriter out2 = new PrintWriter(new OutputStreamWriter(phoneReconnect.getOutputStream(), StandardCharsets.UTF_8), true);
                    BufferedReader in2 = new BufferedReader(new InputStreamReader(phoneReconnect.getInputStream(), StandardCharsets.UTF_8))
            ) {
                SessionCrypto c2 = performClientKeyExchange(out2, in2, "AgaPhone");
                String proof2 = c2.computeAuthProof(savedToken, "CLIENT_TOKEN:");
                out2.println(c2.encryptLine(SyncMessage.create(Type.PAIR_REQUEST, "AgaPhone", proof2, "").toJson()));
                SyncMessage reply2 = SyncMessage.fromJson(c2.decryptLine(in2.readLine()));
                assert reply2.type() == Type.PAIR_OK : "Yeniden baslatma sonrasi eski token ile otomatik baglanti acilmaliydi.";
            }

            server2.regeneratePairing();
            try (
                    Socket revoked = new Socket("127.0.0.1", port2);
                    PrintWriter out3 = new PrintWriter(new OutputStreamWriter(revoked.getOutputStream(), StandardCharsets.UTF_8), true);
                    BufferedReader in3 = new BufferedReader(new InputStreamReader(revoked.getInputStream(), StandardCharsets.UTF_8))
            ) {
                SessionCrypto c3 = performClientKeyExchange(out3, in3, "AgaPhone");
                String proof3 = c3.computeAuthProof(savedToken, "CLIENT_TOKEN:");
                out3.println(c3.encryptLine(SyncMessage.create(Type.PAIR_REQUEST, "AgaPhone", proof3, "").toJson()));
                SyncMessage reply3 = SyncMessage.fromJson(c3.decryptLine(in3.readLine()));
                assert reply3.type() == Type.PAIR_REJECT : "Yeni QR sonrasi eski token reddedilmeliydi.";
            }
        } finally {
            server2.stop();
            Files.deleteIfExists(pairingFile);
            Files.deleteIfExists(tempDir);
        }

        // 5. Replay korumasi, reflection korumasi, Base64 hatasi ve oyun kolu paketi sifreleme hizi olcumu
        KeyPair kpA = SessionCrypto.generateEphemeralKeyPair();
        KeyPair kpB = SessionCrypto.generateEphemeralKeyPair();
        byte[] nA = SessionCrypto.randomNonce(16);
        byte[] nB = SessionCrypto.randomNonce(16);
        SessionCrypto clientSide = SessionCrypto.establish(kpA, nA, SessionCrypto.encodeHelloPayload(kpB, nB), false);
        SessionCrypto serverSide = SessionCrypto.establish(kpB, nB, SessionCrypto.encodeHelloPayload(kpA, nA), true);

        // Ilk paket bozuksa bile sunucu tarafindaki beklenen IV oneki kirlenmemeli
        byte[] forged = new byte[12 + 16];
        forged[0] = (byte) 0x7F;
        boolean forgedRejected = false;
        try {
            serverSide.decryptLine(SessionCrypto.ENC_PREFIX + Base64.getEncoder().encodeToString(forged));
        } catch (java.security.GeneralSecurityException expected) {
            forgedRejected = true;
        }
        assert forgedRejected : "Bozuk ilk GCM paketi reddedilmeliydi.";

        // Bozuk Base64 girdisi IllegalArgumentException degil GeneralSecurityException firlatmali
        boolean badBase64Rejected = false;
        try {
            serverSide.decryptLine(SessionCrypto.ENC_PREFIX + "!!!not-valid-base64!!!");
        } catch (java.security.GeneralSecurityException expected) {
            badBase64Rejected = true;
        }
        assert badBase64Rejected : "Bozuk Base64 paketi GeneralSecurityException ile reddedilmeliydi.";

        String encPacket = clientSide.encryptLine("{\"type\":\"GAMEPAD_EVENT\",\"payload\":\"AXIS|LX|0.75\"}");
        // Reflection korumasi: gonderenin kendi urettigi paketi yine kendisi cozememeli
        boolean selfReflectionRejected = false;
        try {
            clientSide.decryptLine(encPacket);
        } catch (java.security.GeneralSecurityException expected) {
            selfReflectionRejected = true;
        }
        assert selfReflectionRejected : "Ayni yondeki paket yansitma (reflection) reddedilmeliydi.";

        String decPacket = serverSide.decryptLine(encPacket);
        assert decPacket.contains("AXIS|LX|0.75");
        boolean replayRejected = false;
        try {
            serverSide.decryptLine(encPacket);
        } catch (Exception expected) {
            replayRejected = true;
        }
        assert replayRejected : "Ayni sifreli paketin tekrar oynatilmasi reddedilmeliydi.";

        long startNs = System.nanoTime();
        for (int i = 0; i < 1000; i++) {
            String w = clientSide.encryptLine("{\"type\":\"GAMEPAD_EVENT\",\"payload\":\"AXIS|LX|0.50\"}");
            serverSide.decryptLine(w);
        }
        double avgMicros = (System.nanoTime() - startNs) / 1_000_000.0;
        System.out.printf("AES-256-GCM 1000 gamepad paket (enc+dec): %.2f ms (paket basina %.3f ms)%n", avgMicros, avgMicros / 1000.0);

        testPairingCodeServerProofAndHandshakeLineLimit();
    }

    private static void testPairingCodeServerProofAndHandshakeLineLimit() throws Exception {
        Path tempDir = Files.createTempDirectory("agabridge-code-auth-test");
        Path pairingFile = tempDir.resolve("pairing.properties");
        LanSyncTransport server = new LanSyncTransport(new PairingStore(pairingFile), 18771);
        server.start(new AppSettings("Code-PC", ConnectionMode.QR_WIFI, 0, false, false, false, 50));
        try {
            int port = server.getBoundPort();
            String code = server.getState().pairingPayload().pairingCode();
            String cleanCode = code.replace("-", "").trim();

            // 1. 6 haneli kodla baglantida SERVER_OK_CODE:<token> dogrulamasi
            try (
                    Socket sock = new Socket("127.0.0.1", port);
                    PrintWriter out = new PrintWriter(new OutputStreamWriter(sock.getOutputStream(), StandardCharsets.UTF_8), true);
                    BufferedReader in = new BufferedReader(new InputStreamReader(sock.getInputStream(), StandardCharsets.UTF_8))
            ) {
                SessionCrypto c = performClientKeyExchange(out, in, "CodePhone");
                String codeProof = c.computeAuthProof(cleanCode, "CLIENT_CODE:");
                out.println(c.encryptLine(SyncMessage.create(Type.PAIR_REQUEST, "CodePhone", "", codeProof).toJson()));
                SyncMessage reply = SyncMessage.fromJson(c.decryptLine(in.readLine()));
                assert reply.type() == Type.PAIR_OK : "Gecerli kod onaylanmaliydi.";
                assert c.verifyAuthProof(cleanCode, "SERVER_OK_CODE:" + reply.token(), reply.payload())
                        : "Sunucu kod tabanli HMAC kaniti dogrulanmaliydi.";
                assert !c.verifyAuthProof("000000", "SERVER_OK_CODE:" + reply.token(), reply.payload())
                        : "Yanlis kodla sunucu HMAC kaniti reddedilmeliydi.";
            }

            // 2. KEY_EXCHANGE sonrasi >16 KB satir gonderildiginde baglanti kesilmeli ve sunucu ayakta kalmali
            try (
                    Socket dosSock = new Socket("127.0.0.1", port);
                    PrintWriter dosOut = new PrintWriter(new OutputStreamWriter(dosSock.getOutputStream(), StandardCharsets.UTF_8), true);
                    BufferedReader dosIn = new BufferedReader(new InputStreamReader(dosSock.getInputStream(), StandardCharsets.UTF_8))
            ) {
                performClientKeyExchange(dosOut, dosIn, "BigLinePhone");
                dosOut.println("X".repeat(20_000));
                String after = dosIn.readLine();
                assert after == null : "Asiri buyuk el sikisma satiri baglantiyi kapatmaliydi.";
            }

            try (
                    Socket okSock = new Socket("127.0.0.1", port);
                    PrintWriter okOut = new PrintWriter(new OutputStreamWriter(okSock.getOutputStream(), StandardCharsets.UTF_8), true);
                    BufferedReader okIn = new BufferedReader(new InputStreamReader(okSock.getInputStream(), StandardCharsets.UTF_8))
            ) {
                SessionCrypto cOk = performClientKeyExchange(okOut, okIn, "HealthyPhone");
                String codeProof = cOk.computeAuthProof(cleanCode, "CLIENT_CODE:");
                okOut.println(cOk.encryptLine(SyncMessage.create(Type.PAIR_REQUEST, "HealthyPhone", "", codeProof).toJson()));
                SyncMessage reply = SyncMessage.fromJson(cOk.decryptLine(okIn.readLine()));
                assert reply.type() == Type.PAIR_OK : "DoS denemesi sonrasi sunucu normal baglantilari kabul etmeliydi.";
            }
        } finally {
            server.stop();
            Files.deleteIfExists(pairingFile);
            Files.deleteIfExists(tempDir);
        }
    }

    private static void testFastRestartReuseAddressAndConcurrentCrypto() throws Exception {
        Path tempDir = Files.createTempDirectory("agabridge-reuse-test");
        Path pairingFile = tempDir.resolve("pairing.properties");
        PairingStore store = new PairingStore(pairingFile);
        LanSyncTransport serverA = new LanSyncTransport(store, 18768);
        serverA.start(new AppSettings("Reuse-PC", ConnectionMode.QR_WIFI, 0, false, false, false, 50));
        int fixedPort = serverA.getBoundPort();
        assert fixedPort > 0 : "Ilk sunucu portu baglanmaliydi.";
        String token = serverA.getState().pairingPayload().token();

        // Aktif baglanti varken sunucuyu kapat ve ayni sabit portta aninda yeniden baslat (SO_REUSEADDR testi).
        Socket danglingClient = new Socket("127.0.0.1", fixedPort);
        try {
            PrintWriter out = new PrintWriter(new OutputStreamWriter(danglingClient.getOutputStream(), StandardCharsets.UTF_8), true);
            BufferedReader in = new BufferedReader(new InputStreamReader(danglingClient.getInputStream(), StandardCharsets.UTF_8));
            SessionCrypto c = performClientKeyExchange(out, in, "ReusePhone");
            String proof = c.computeAuthProof(token, "CLIENT_TOKEN:");
            out.println(c.encryptLine(SyncMessage.create(Type.PAIR_REQUEST, "ReusePhone", proof, "").toJson()));
            SyncMessage ok = SyncMessage.fromJson(c.decryptLine(in.readLine()));
            assert ok.type() == Type.PAIR_OK;

            serverA.stop();
            assert serverA.getBoundPort() == -1 : "Durmus sunucu -1 donmeliydi.";
        } finally {
            danglingClient.close();
        }

        LanSyncTransport serverB = new LanSyncTransport(store, 18768);
        try {
            serverB.start(new AppSettings("Reuse-PC", ConnectionMode.QR_WIFI, fixedPort, false, false, false, 50));
            assert serverB.getBoundPort() == fixedPort : "SO_REUSEADDR ile ayni port aninda yeniden dinlenebilmeliydi.";

            try (
                    Socket client2 = new Socket("127.0.0.1", fixedPort);
                    PrintWriter out2 = new PrintWriter(new OutputStreamWriter(client2.getOutputStream(), StandardCharsets.UTF_8), true);
                    BufferedReader in2 = new BufferedReader(new InputStreamReader(client2.getInputStream(), StandardCharsets.UTF_8))
            ) {
                SessionCrypto c2 = performClientKeyExchange(out2, in2, "ReusePhone2");
                String proof2 = c2.computeAuthProof(token, "CLIENT_TOKEN:");
                out2.println(c2.encryptLine(SyncMessage.create(Type.PAIR_REQUEST, "ReusePhone2", proof2, "").toJson()));
                SyncMessage ok2 = SyncMessage.fromJson(c2.decryptLine(in2.readLine()));
                assert ok2.type() == Type.PAIR_OK : "Hizli yeniden baslatma sonrasi baglanti acilmaliydi.";
            }
        } finally {
            serverB.stop();
            Files.deleteIfExists(pairingFile);
            Files.deleteIfExists(tempDir);
        }
    }

    private static void testInstanceCoordinatorAndStaleDisconnectIsolation() throws Exception {
        Path tempDir = Files.createTempDirectory("agabridge-ipc-test");
        Path infoFile = tempDir.resolve("instance.info");
        Path pairingFile = tempDir.resolve("pairing.properties");

        // 1. GUI tek-ornek testi: Ikinci GUI acildiginda mevcut GUI'ye SHOW gider ve ikinci baslamaz.
        CountDownLatch showLatch = new CountDownLatch(1);
        InstanceCoordinator gui1 = new InstanceCoordinator(infoFile, false);
        gui1.start(InstanceCoordinator.Mode.GUI, showLatch::countDown, null);
        try {
            InstanceCoordinator gui2 = new InstanceCoordinator(infoFile, false);
            InstanceCoordinator.GuiStartupDecision decision = gui2.prepareForGuiStartup();
            assert !decision.shouldStartGui() : "Ikinci GUI mevcut pencereye devretmeliydi.";
            assert showLatch.await(2, TimeUnit.SECONDS) : "Mevcut GUI SHOW istegi almaliydi.";

            // GUI acikken --service baslamamali.
            InstanceCoordinator svcWhileGui = new InstanceCoordinator(infoFile, false);
            assert !svcWhileGui.prepareForServiceStartup() : "GUI acikken servis port calmamaliydi.";
        } finally {
            gui1.stop();
        }

        // 2. SERVICE -> GUI devralma testi: GUI acilinca servise YIELD gider ve GUI baslar.
        CountDownLatch yieldLatch = new CountDownLatch(1);
        InstanceCoordinator svc = new InstanceCoordinator(infoFile, false);
        svc.start(InstanceCoordinator.Mode.SERVICE, null, () -> {
            svc.stop();
            yieldLatch.countDown();
        });
        try {
            InstanceCoordinator guiAfterSvc = new InstanceCoordinator(infoFile, false);
            InstanceCoordinator.GuiStartupDecision decision = guiAfterSvc.prepareForGuiStartup();
            assert decision.shouldStartGui() : "Servis devredildikten sonra GUI baslamaliydi.";
            assert yieldLatch.await(2, TimeUnit.SECONDS) : "Arka plan servisi YIELD istegi almaliydi.";
        } finally {
            svc.stop();
        }

        // 3. Eski soketin DISCONNECT mesaji yeni bagli soketi kesmemeli + port cakismasinda listenError dolmali.
        LanSyncTransport server = new LanSyncTransport(new PairingStore(pairingFile), 18769);
        server.start(new AppSettings("Iso-PC", ConnectionMode.QR_WIFI, 0, false, false, false, 50));
        try {
            int port = server.getBoundPort();
            String token = server.getState().pairingPayload().token();
            assert server.getListenError().isEmpty() : "Dinleyen sunucuda listenError bos olmaliydi.";

            // Ayni porta ikinci sunucu baslatilinca listenError kesin dolmali.
            LanSyncTransport conflictServer = new LanSyncTransport(new PairingStore(pairingFile), 18770);
            try {
                conflictServer.start(new AppSettings("Conflict-PC", ConnectionMode.QR_WIFI, port, false, false, false, 50));
                assert !conflictServer.getListenError().isBlank() : "Port cakismasinda listenError doldurulmaliydi.";
            } finally {
                conflictServer.stop();
            }

            try (
                    Socket c1 = new Socket("127.0.0.1", port);
                    PrintWriter out1 = new PrintWriter(new OutputStreamWriter(c1.getOutputStream(), StandardCharsets.UTF_8), true);
                    BufferedReader in1 = new BufferedReader(new InputStreamReader(c1.getInputStream(), StandardCharsets.UTF_8));
                    Socket c2 = new Socket("127.0.0.1", port);
                    PrintWriter out2 = new PrintWriter(new OutputStreamWriter(c2.getOutputStream(), StandardCharsets.UTF_8), true);
                    BufferedReader in2 = new BufferedReader(new InputStreamReader(c2.getInputStream(), StandardCharsets.UTF_8))
            ) {
                SessionCrypto cr1 = performClientKeyExchange(out1, in1, "Phone1");
                out1.println(cr1.encryptLine(SyncMessage.create(Type.PAIR_REQUEST, "Phone1", cr1.computeAuthProof(token, "CLIENT_TOKEN:"), "").toJson()));
                assert SyncMessage.fromJson(cr1.decryptLine(in1.readLine())).type() == Type.PAIR_OK;

                // Ikinci baglanti aktif baglantiyi devralir
                SessionCrypto cr2 = performClientKeyExchange(out2, in2, "Phone2");
                out2.println(cr2.encryptLine(SyncMessage.create(Type.PAIR_REQUEST, "Phone2", cr2.computeAuthProof(token, "CLIENT_TOKEN:"), "").toJson()));
                assert SyncMessage.fromJson(cr2.decryptLine(in2.readLine())).type() == Type.PAIR_OK;

                // c1 kapansa/DISCONNECT gonderse bile c2 bagli kalmali
                out1.println(cr1.encryptLine(SyncMessage.create(Type.DISCONNECT, "Phone1", token, "").toJson()));
                Thread.sleep(150L);
                assert server.getState().connected() && "Phone2".equals(server.getState().connectedDeviceName())
                        : "Eski istemcinin kapanmasi yeni istemciyi kesmemeliydi.";
            }
        } finally {
            server.stop();
            Files.deleteIfExists(infoFile);
            Files.deleteIfExists(pairingFile);
            Files.deleteIfExists(tempDir);
        }
    }

    private static SessionCrypto performClientKeyExchange(PrintWriter out, BufferedReader in, String deviceName) throws Exception {
        KeyPair kp = SessionCrypto.generateEphemeralKeyPair();
        byte[] nonce = SessionCrypto.randomNonce(16);
        out.println(SyncMessage.create(Type.KEY_EXCHANGE, deviceName, "", SessionCrypto.encodeHelloPayload(kp, nonce)).toJson());
        SyncMessage serverHello = SyncMessage.fromJson(in.readLine());
        assert serverHello.type() == Type.KEY_EXCHANGE : "Sunucu KEY_EXCHANGE yaniti donmeliydi.";
        return SessionCrypto.establish(kp, nonce, serverHello.payload(), false);
    }

    private static void testScreenMirrorEncryptedBinaryAndLiveFfmpeg() throws Exception {
        // 1. SubKey & Binary AES-256-GCM dogrulamasi
        KeyPair kpA = SessionCrypto.generateEphemeralKeyPair();
        KeyPair kpB = SessionCrypto.generateEphemeralKeyPair();
        byte[] nA = SessionCrypto.randomNonce(16);
        byte[] nB = SessionCrypto.randomNonce(16);
        SessionCrypto clientCrypto = SessionCrypto.establish(kpA, nA, SessionCrypto.encodeHelloPayload(kpB, nB), false);
        SessionCrypto serverCrypto = SessionCrypto.establish(kpB, nB, SessionCrypto.encodeHelloPayload(kpA, nA), true);

        String streamNonce1 = "0123456789abcdef0123456789abcdef";
        String streamNonce2 = "fedcba9876543210fedcba9876543210";
        byte[] clientVidKey = clientCrypto.deriveSubKey("AgaBridge-Video-AES256-GCM-v2|" + streamNonce1);
        byte[] serverVidKey = serverCrypto.deriveSubKey("AgaBridge-Video-AES256-GCM-v2|" + streamNonce1);
        assert Arrays.equals(clientVidKey, serverVidKey) : "Turetilen video AES anahtarlari eslesmeliydi.";

        byte[] clientVidKey2 = clientCrypto.deriveSubKey("AgaBridge-Video-AES256-GCM-v2|" + streamNonce2);
        assert !Arrays.equals(clientVidKey, clientVidKey2) : "Farkli streamNonce farkli video anahtari uretmeliydi.";

        byte[] clientIv = Arrays.copyOf(clientCrypto.deriveSubKey("AgaBridge-Video-IV-v2|" + streamNonce1), 4);
        byte[] serverIv = Arrays.copyOf(serverCrypto.deriveSubKey("AgaBridge-Video-IV-v2|" + streamNonce1), 4);
        assert Arrays.equals(clientIv, serverIv) : "Turetilen video IV on ekleri eslesmeliydi.";

        byte[] clientIv2 = Arrays.copyOf(clientCrypto.deriveSubKey("AgaBridge-Video-IV-v2|" + streamNonce2), 4);
        assert !Arrays.equals(clientIv, clientIv2) : "Farkli streamNonce farkli video IV on eki uretmeliydi.";

        byte[] samplePlain = "ornek-h264-nal-icerigi".getBytes(StandardCharsets.UTF_8);
        byte[] encrypted = SessionCrypto.encryptBinary(clientVidKey, clientIv, 42L, samplePlain, 0, samplePlain.length);
        byte[] decrypted = SessionCrypto.decryptBinary(serverVidKey, serverIv, 42L, encrypted, 0, encrypted.length);
        assert Arrays.equals(samplePlain, decrypted) : "Ikili AES-GCM cozumu birebir eslesmeliydi.";

        boolean tamperRejected = false;
        try {
            byte[] tampered = Arrays.copyOf(encrypted, encrypted.length);
            tampered[0] ^= 0x5A;
            SessionCrypto.decryptBinary(serverVidKey, serverIv, 42L, tampered, 0, tampered.length);
        } catch (Exception expected) {
            tamperRejected = true;
        }
        assert tamperRejected : "Bozulmus ikili paket reddedilmeliydi.";

        // 2. Same-port SCREEN_STREAM kimlik dogrulamasi + canli ffmpeg H.264 cozumu
        Path tempDir = Files.createTempDirectory("agabridge-mirror-test");
        Path pairingFile = tempDir.resolve("pairing.properties");
        LanSyncTransport server = new LanSyncTransport(new PairingStore(pairingFile), 18767);
        ScreenMirrorService mirrorService = new ScreenMirrorService();
        server.setScreenStreamHandler(mirrorService::handleIncomingStream);

        CountDownLatch connectedLatch = new CountDownLatch(1);
        CountDownLatch touchMsgLatch = new CountDownLatch(1);
        AtomicReference<String> receivedTouch = new AtomicReference<>();
        server.addListener(new SyncTransport.Listener() {
            @Override
            public void onConnectionStateChanged(ConnectionState newState) {
                if (newState.connected()) {
                    connectedLatch.countDown();
                }
            }

            @Override
            public void onMessageReceived(SyncMessage message) {
            }

            @Override
            public void onTransportStatus(String statusMessage) {
            }
        });

        server.start(new AppSettings("Mirror-PC", ConnectionMode.QR_WIFI, 0, false, false, false, 50));
        try {
            int port = server.getBoundPort();
            String savedToken = server.getState().pairingPayload().token();

            try (
                    Socket ctrlSocket = new Socket("127.0.0.1", port);
                    PrintWriter ctrlOut = new PrintWriter(new OutputStreamWriter(ctrlSocket.getOutputStream(), StandardCharsets.UTF_8), true);
                    BufferedReader ctrlIn = new BufferedReader(new InputStreamReader(ctrlSocket.getInputStream(), StandardCharsets.UTF_8))
            ) {
                SessionCrypto ctrlCrypto = performClientKeyExchange(ctrlOut, ctrlIn, "MirrorPhone");
                String proof = ctrlCrypto.computeAuthProof(savedToken, "CLIENT_TOKEN:");
                ctrlOut.println(ctrlCrypto.encryptLine(SyncMessage.create(Type.PAIR_REQUEST, "MirrorPhone", proof, "").toJson()));
                SyncMessage pairReply = SyncMessage.fromJson(ctrlCrypto.decryptLine(ctrlIn.readLine()));
                assert pairReply.type() == Type.PAIR_OK;
                assert connectedLatch.await(2, TimeUnit.SECONDS);

                // Sunucudan telefona SCREEN_TOUCH komutu testi
                server.sendScreenTouch("TAP|0.5000|0.2500");
                SyncMessage touchMsg = SyncMessage.fromJson(ctrlCrypto.decryptLine(ctrlIn.readLine()));
                assert touchMsg.type() == Type.SCREEN_TOUCH;
                assert "TAP|0.5000|0.2500".equals(touchMsg.payload());
                receivedTouch.set(touchMsg.payload());
                touchMsgLatch.countDown();
                assert touchMsgLatch.await(1, TimeUnit.SECONDS);

                // Hatali SCREEN_STREAM token reddedilmeli
                try (
                        Socket badStreamSock = new Socket("127.0.0.1", port);
                        PrintWriter badOut = new PrintWriter(new OutputStreamWriter(badStreamSock.getOutputStream(), StandardCharsets.UTF_8), true);
                        BufferedReader badIn = new BufferedReader(new InputStreamReader(badStreamSock.getInputStream(), StandardCharsets.UTF_8))
                ) {
                    badOut.println(SyncMessage.create(Type.SCREEN_STREAM, "Evil", "bad-proof", "320x240|30").toJson());
                    String badResp = badIn.readLine();
                    assert badResp == null || "ERR".equals(badResp.trim()) : "Yetkisiz SCREEN_STREAM reddedilmeliydi: " + badResp;
                }

                // Gecerli SCREEN_STREAM baglantisi ve canli ffmpeg libopenh264 decode
                assert mirrorService.isFfmpegAvailable() : "Test makinesinde ffmpeg kurulu olmaliydi.";
                Process encProc = new ProcessBuilder(
                        mirrorService.getFfmpegCommand(),
                        "-f", "lavfi",
                        "-i", "testsrc=duration=0.4:size=320x240:rate=30",
                        "-c:v", "libopenh264",
                        "-g", "30",
                        "-f", "h264",
                        "pipe:1"
                ).redirectError(ProcessBuilder.Redirect.DISCARD).start();
                byte[] h264Bytes = encProc.getInputStream().readAllBytes();
                assert encProc.waitFor(5, TimeUnit.SECONDS) && encProc.exitValue() == 0;
                assert h264Bytes.length > 500 : "Ornek H.264 akisi bos olmamali.";

                CountDownLatch startedLatch = new CountDownLatch(1);
                CountDownLatch framesLatch = new CountDownLatch(5);
                AtomicInteger validFrameCount = new AtomicInteger(0);
                mirrorService.addListener(new ScreenMirrorService.Listener() {
                    @Override
                    public void onStreamStarted(int width, int height, int fps) {
                        if (width == 320 && height == 240) {
                            startedLatch.countDown();
                        }
                    }

                    @Override
                    public void onFrameReady(BufferedImage frame, int width, int height, int currentFps) {
                        if (frame != null && frame.getWidth() == 320 && frame.getHeight() == 240 && width == 320 && height == 240) {
                            validFrameCount.incrementAndGet();
                            framesLatch.countDown();
                        }
                    }

                    @Override
                    public void onStreamStopped(String reason) {
                    }

                    @Override
                    public void onStreamError(String message) {
                    }
                });

                String streamNonce = "00112233445566778899aabbccddeeff";
                byte[] phoneVidKey = ctrlCrypto.deriveSubKey("AgaBridge-Video-AES256-GCM-v2|" + streamNonce);
                byte[] phoneVidIv = Arrays.copyOf(ctrlCrypto.deriveSubKey("AgaBridge-Video-IV-v2|" + streamNonce), 4);
                String streamProof = ctrlCrypto.computeAuthProof(savedToken, "VIDEO_STREAM:" + streamNonce);

                try (Socket streamSock = new Socket("127.0.0.1", port)) {
                    byte[] reqBytes = (SyncMessage.create(Type.SCREEN_STREAM, "MirrorPhone", streamProof, "320x240|30|" + streamNonce).toJson() + "\n")
                            .getBytes(StandardCharsets.UTF_8);
                    streamSock.getOutputStream().write(reqBytes);
                    streamSock.getOutputStream().flush();

                    ByteArrayOutputStream okBuf = new ByteArrayOutputStream();
                    int ch;
                    while ((ch = streamSock.getInputStream().read()) != -1 && ch != '\n') {
                        okBuf.write(ch);
                    }
                    assert "OK".equals(okBuf.toString(StandardCharsets.UTF_8).trim()) : "Gecerli SCREEN_STREAM OK donmeliydi.";

                    DataOutputStream dos = new DataOutputStream(streamSock.getOutputStream());
                    long seq = 0L;

                    // Paket 0: CONFIG (320x240, 30 fps)
                    ByteBuffer cfg = ByteBuffer.allocate(13);
                    cfg.put(ScreenMirrorService.KIND_CONFIG);
                    cfg.putInt(320);
                    cfg.putInt(240);
                    cfg.putInt(30);
                    seq = sendEncryptedVideoPacket(dos, phoneVidKey, phoneVidIv, seq, cfg.array());

                    // Paket 1..N: H.264 NAL parcalari
                    for (int off = 0; off < h264Bytes.length; off += 4096) {
                        int chunkLen = Math.min(4096, h264Bytes.length - off);
                        byte[] pkt = new byte[1 + chunkLen];
                        pkt[0] = ScreenMirrorService.KIND_H264_NAL;
                        System.arraycopy(h264Bytes, off, pkt, 1, chunkLen);
                        seq = sendEncryptedVideoPacket(dos, phoneVidKey, phoneVidIv, seq, pkt);
                    }
                    dos.flush();

                    assert startedLatch.await(3, TimeUnit.SECONDS) : "onStreamStarted cagrilmaliydi.";
                    assert framesLatch.await(5, TimeUnit.SECONDS) : "En az 5 cozulmus 320x240 kare uretilmeliydi (gelen=" + validFrameCount.get() + ").";

                    // Paket END
                    sendEncryptedVideoPacket(dos, phoneVidKey, phoneVidIv, seq, new byte[]{ScreenMirrorService.KIND_END});
                    dos.flush();
                }

                // Ayni streamNonce tekrar kullanilirsa reddedilmeli
                try (
                        Socket replayStreamSock = new Socket("127.0.0.1", port);
                        PrintWriter rOut = new PrintWriter(new OutputStreamWriter(replayStreamSock.getOutputStream(), StandardCharsets.UTF_8), true);
                        BufferedReader rIn = new BufferedReader(new InputStreamReader(replayStreamSock.getInputStream(), StandardCharsets.UTF_8))
                ) {
                    rOut.println(SyncMessage.create(Type.SCREEN_STREAM, "MirrorPhone", streamProof, "320x240|30|" + streamNonce).toJson());
                    String replayResp = rIn.readLine();
                    assert replayResp == null || "ERR".equals(replayResp.trim())
                            : "Tekrarlanan streamNonce reddedilmeliydi: " + replayResp;
                }
            }
        } finally {
            mirrorService.shutdown();
            server.stop();
            Files.deleteIfExists(pairingFile);
            Files.deleteIfExists(tempDir);
        }
    }

    private static long sendEncryptedVideoPacket(
            DataOutputStream dos,
            byte[] key32,
            byte[] ivPrefix4,
            long seq,
            byte[] plain
    ) throws Exception {
        byte[] cipher = SessionCrypto.encryptBinary(key32, ivPrefix4, seq, plain, 0, plain.length);
        dos.writeInt(8 + cipher.length);
        dos.writeLong(seq);
        dos.write(cipher);
        return seq + 1L;
    }

    private static javax.swing.JButton visibleButton(java.awt.Container parent, String label) {
        for (java.awt.Component child : parent.getComponents()) {
            if (!child.isVisible()) continue;
            if (child instanceof javax.swing.JButton button && label.equals(button.getText())) return button;
            if (child instanceof java.awt.Container container) {
                javax.swing.JButton match = visibleButton(container, label);
                if (match != null) return match;
            }
        }
        return null;
    }

    private static void testKaroHistoryActions() throws Exception {
        javax.swing.SwingUtilities.invokeAndWait(() -> {
            AtomicReference<String> sent = new AtomicReference<>();
            AtomicReference<String> copied = new AtomicReference<>();
            AtomicReference<Integer> deleted = new AtomicReference<>();
            var clipboard = new ClipboardView(sent::set, copied::set, deleted::set,
                    () -> {}, area -> area.setText("Deneme"));
            visibleButton(clipboard, "Panodan al").doClick(0);
            visibleButton(clipboard, "Gönder").doClick(0);
            assert "Deneme".equals(sent.get());
            assert visibleButton(clipboard, "Kopyala") == null;
            clipboard.renderItems(List.of(new ClipboardItem("Metin", Source.DESKTOP, 1L, true)));
            visibleButton(clipboard, "Kopyala").doClick(0);
            assert "Metin".equals(copied.get());
            clipboard.renderItems(List.of());
            assert visibleButton(clipboard, "Kopyala") == null;

            var notifications = new NotificationsView(copied::set, deleted::set, () -> {});
            var phone = new NotificationItem("A", "1", "A", "GENERIC", NotificationItem.Source.PHONE, 1L);
            var desktop = new NotificationItem("B", "2", "B", "GENERIC", NotificationItem.Source.DESKTOP, 2L);
            notifications.renderItems(List.of(phone, desktop));
            visibleButton(notifications, "Masaüstü").doClick(0);
            visibleButton(notifications, "Kopyala").doClick(0);
            assert desktop.copyableText().equals(copied.get());
            visibleButton(notifications, "Sil").doClick(0);
            assert Integer.valueOf(1).equals(deleted.get());
            notifications.renderItems(List.of(phone));
            assert visibleButton(notifications, "Sil") == null;
            visibleButton(notifications, "Tümü").doClick(0);
            assert visibleButton(notifications, "Sil") != null;
        });
    }

    private static void testHomeViewAndUiZoomHeadless() throws Exception {
        AtomicReference<Throwable> edtErr = new AtomicReference<>();
        javax.swing.SwingUtilities.invokeAndWait(() -> {
            try {
                Theme.applyGlobalUIDefaults();
                AtomicReference<String> opened = new AtomicReference<>();
                HomeView hv = new HomeView(
                        () -> opened.set("Pano"),
                        () -> opened.set("Dosyalar"),
                        () -> opened.set("Bildirimler"),
                        () -> opened.set("Ekran yansıtma"),
                        () -> opened.set("Uzak fare"),
                        () -> opened.set("Oyun kolu"),
                        () -> opened.set("Ayarlar"),
                        m -> {},
                        () -> {},
                        s -> {},
                        () -> {},
                        () -> {},
                        c -> {}
                );
                PairingPayload payload = new PairingPayload(1, "192.168.1.10", 8765, "123-456", "tok123", "Test-PC");
                hv.renderConnectionState(ConnectionState.disconnected(ConnectionMode.QR_WIFI, payload));
                for (String label : java.util.List.of("Pano", "Dosyalar", "Bildirimler", "Ekran yansıtma",
                        "Uzak fare", "Oyun kolu", "Ayarlar")) {
                    visibleButton(hv, label).doClick(0);
                    assert label.equals(opened.get()) : label;
                }
                visibleButton(hv, "Telefonunu bağla").doClick(0);
                assert visibleButton(hv, "Telefonunu bağla") == null;
                hv.renderConnectionState(ConnectionState.disconnected(ConnectionMode.BLUETOOTH, payload));
                visibleButton(hv, "‹  Ana sayfa").doClick(0);
                assert visibleButton(hv, "Telefonunu bağla") != null;
                hv.updateBluetoothStatus(true, "Bluetooth hazır", "AA:BB:CC:DD:EE:FF");
                hv.renderConnectionState(new ConnectionState(true, "Pixel-Test", ConnectionMode.QR_WIFI, payload));
                hv.renderConnectionState(new ConnectionState(true, "Pixel-Test", ConnectionMode.BLUETOOTH, payload));
                assert !visibleButton(hv, "Ekran yansıtma").isEnabled();
                assert visibleButton(hv, "Bağlı cihaz: Pixel-Test") != null;
                visibleButton(hv, "Medya").doClick(0);
                assert visibleButton(hv, "Panoyu gönder") != null;
                assert visibleButton(hv, "Panoyu aç") != null;
                assert !visibleButton(hv, "Ekranı yansıt").isEnabled();
                visibleButton(hv, "Dosya seç").doClick(0);
                assert "Dosyalar".equals(opened.get());
                hv.showTiles();
                hv.renderConnectionState(ConnectionState.disconnected(ConnectionMode.QR_WIFI, payload));
                assert visibleButton(hv, "Ekran yansıtma").isEnabled();
                hv.updateLatestItem(null);
                hv.updateLatestItem(new ClipboardItem("Merhaba Test", Source.DESKTOP, System.currentTimeMillis(), true));
                hv.updatePhoneNotifications(java.util.List.of(
                        new NotificationItem("WhatsApp", "Ali", "Selam", "GENERIC", NotificationItem.Source.PHONE, System.currentTimeMillis())
                ));
                UiZoom.apply(hv, 120);
                UiZoom.apply(hv, 85);
                UiZoom.apply(hv, 100);
            } catch (Throwable t) {
                edtErr.set(t);
            }
        });
        if (edtErr.get() != null) {
            throw new AssertionError("HomeView headless UI testi basarisiz", edtErr.get());
        }
    }

    private static void testIncomingFileReceiverAndPermissionsAndSha256() throws Exception {
        // 1. Guvenli dosya adi temizleme
        assert "passwd".equals(IncomingFileReceiver.sanitizeFileName("../../etc/passwd"));
        assert IncomingFileReceiver.sanitizeFileName("..").startsWith("dosya_");
        assert IncomingFileReceiver.sanitizeFileName(".").startsWith("dosya_");
        assert "_CON.txt".equals(IncomingFileReceiver.sanitizeFileName("CON.txt"));
        assert "c.png".equals(IncomingFileReceiver.sanitizeFileName("a\\b\\c.png"));
        assert "gizli_dosya_.bin".equals(IncomingFileReceiver.sanitizeFileName("  gizli\0dosya?.bin  "));

        // 2. IncomingFileReceiver normal transfer + cakisan fileId ve bozuk chunk temizligi
        Path recvDir = Files.createTempDirectory("agabridge-recv-test");
        CountDownLatch completedLatch = new CountDownLatch(1);
        CountDownLatch errLatch = new CountDownLatch(1);
        AtomicReference<Path> savedRef = new AtomicReference<>();
        IncomingFileReceiver receiver = new IncomingFileReceiver(() -> recvDir, new IncomingFileReceiver.Listener() {
            @Override
            public void onTransferCompleted(String fileName, long finalBytes, Path savedPath, boolean success) {
                if (success && "test.bin".equals(fileName)) {
                    savedRef.set(savedPath);
                    completedLatch.countDown();
                }
            }

            @Override
            public void onTransferError(String message) {
                errLatch.countDown();
            }
        });
        try {
            byte[] payloadBytes = "hello".getBytes(StandardCharsets.UTF_8);
            receiver.handleStart("f1|../../test.bin|" + payloadBytes.length);
            receiver.handleChunk("f1|" + Base64.getEncoder().encodeToString(payloadBytes));
            receiver.handleEnd("f1");
            assert completedLatch.await(2, TimeUnit.SECONDS) : "Dosya alimi tamamlanmaliydi.";
            assert savedRef.get() != null && Files.isRegularFile(savedRef.get());
            assert Arrays.equals(payloadBytes, Files.readAllBytes(savedRef.get()));

            // Cakisan fileId + bozuk Base64 -> onceki ve yarim dosyalar diskten temizlenmeli
            receiver.handleStart("f2|ilk.bin|10");
            receiver.handleStart("f2|ikinci.bin|10");
            receiver.handleChunk("f2|!!!bozuk-base64!!!");
            assert errLatch.await(2, TimeUnit.SECONDS) : "Bozuk chunk hata tetiklemeliydi.";
            assert !Files.exists(recvDir.resolve("ilk.bin")) : "Ezilen eski dosya silinmeliydi.";
            assert !Files.exists(recvDir.resolve("ikinci.bin")) : "Hatali parcali dosya silinmeliydi.";
        } finally {
            receiver.shutdown();
            Files.deleteIfExists(recvDir.resolve("test.bin"));
            Files.deleteIfExists(recvDir.resolve("ilk.bin"));
            Files.deleteIfExists(recvDir.resolve("ikinci.bin"));
            Files.deleteIfExists(recvDir);
        }

        // 3. POSIX 0700 / 0600 dosya izinleri + 128-bit token uzunlugu
        Path permRoot = Files.createTempDirectory("agabridge-perm-test");
        Path subDir = permRoot.resolve("sub");
        Path pairingFile = subDir.resolve("pairing.properties");
        try {
            PairingStore ps = new PairingStore(pairingFile);
            String token32 = "0123456789abcdef0123456789abcdef";
            ps.save(new PairingStore.StoredPairing("123-456", token32, "Pixel"));
            if (java.nio.file.FileSystems.getDefault().supportedFileAttributeViews().contains("posix")) {
                var dirPerms = Files.getPosixFilePermissions(subDir);
                assert dirPerms.size() == 3
                        && dirPerms.contains(java.nio.file.attribute.PosixFilePermission.OWNER_READ)
                        && dirPerms.contains(java.nio.file.attribute.PosixFilePermission.OWNER_WRITE)
                        && dirPerms.contains(java.nio.file.attribute.PosixFilePermission.OWNER_EXECUTE)
                        : "Klasor izni 0700 olmaliydi: " + dirPerms;
                var filePerms = Files.getPosixFilePermissions(pairingFile);
                assert filePerms.size() == 2
                        && filePerms.contains(java.nio.file.attribute.PosixFilePermission.OWNER_READ)
                        && filePerms.contains(java.nio.file.attribute.PosixFilePermission.OWNER_WRITE)
                        : "Eslesme dosyasi izni 0600 olmaliydi: " + filePerms;
            }
            LanSyncTransport t = new LanSyncTransport(ps, 18772);
            t.start(new AppSettings("Tok-PC", ConnectionMode.QR_WIFI, 0, false, false, false, 50));
            try {
                t.regeneratePairing();
                assert t.getState().pairingPayload().token().length() >= 32 : "Token en az 128-bit (32 hex) olmaliydi.";
            } finally {
                t.stop();
            }
        } finally {
            Files.deleteIfExists(pairingFile);
            Files.deleteIfExists(subDir);
            Files.deleteIfExists(permRoot);
        }

        // 4. WindowsGamepadDriverInstaller SHA-256 dogrulamasi
        Path shaFile = Files.createTempFile("agabridge-sha", ".bin");
        try {
            byte[] content = "AgaBridge-Test-Driver".getBytes(StandardCharsets.UTF_8);
            Files.write(shaFile, content);
            byte[] digest = java.security.MessageDigest.getInstance("SHA-256").digest(content);
            StringBuilder hex = new StringBuilder(64);
            for (byte b : digest) {
                hex.append(String.format("%02x", b));
            }
            assert WindowsGamepadDriverInstaller.verifyFileSha256(shaFile, hex.toString())
                    : "Gecerli SHA-256 dogrulanmaliydi.";
            char flipped = hex.charAt(0) == '0' ? '1' : '0';
            assert !WindowsGamepadDriverInstaller.verifyFileSha256(shaFile, flipped + hex.substring(1))
                    : "Yanlis SHA-256 reddedilmeliydi.";
        } finally {
            Files.deleteIfExists(shaFile);
        }
    }
}
