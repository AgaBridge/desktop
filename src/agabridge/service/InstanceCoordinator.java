package agabridge.service;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.io.Reader;
import java.io.Writer;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.Locale;
import java.util.Properties;
import java.util.concurrent.TimeUnit;

/**
 * Tek-ornek (single-instance) ve GUI <-> arka plan servisi (--service) port/Bluetooth devralma koordinatoru.
 * Ayni makinede iki AgaBridge orneginin 8765/8766 portlari ve BlueZ profili uzerinde cakismasini engeller.
 */
public final class InstanceCoordinator {
    public enum Mode {
        GUI,
        SERVICE
    }

    public record GuiStartupDecision(boolean shouldStartGui, boolean tookOverSystemdService) {
    }

    private record InstanceRecord(int port, Mode mode, long pid, String secret) {
        boolean isValid() {
            return port > 0 && port <= 65535 && mode != null && secret != null && !secret.isBlank();
        }
    }

    private static final String HEX_CHARS = "0123456789abcdef";
    private final Path infoPath;
    private final boolean manageSystemd;

    private volatile boolean running = false;
    private ServerSocket controlSocket;
    private Thread acceptThread;
    private String ownSecret = "";

    public InstanceCoordinator() {
        this(Path.of(System.getProperty("user.home"), ".agabridge", "instance.info"), true);
    }

    public InstanceCoordinator(Path infoPath, boolean manageSystemd) {
        this.infoPath = infoPath;
        this.manageSystemd = manageSystemd;
    }

    /**
     * GUI acilmadan once mevcut ornekleri kontrol eder:
     * - Baska bir GUI aciksa (orn. tepside gizliyse) istege bagli olarak one getirir ve bu surecin cikmasini soyler.
     * - Arka plan --service calisiyorsa onu temizce durdurup 8765/8766 + BlueZ kaynaklarini devralir.
     */
    public GuiStartupDecision prepareForGuiStartup() {
        return prepareForGuiStartup(true);
    }

    public GuiStartupDecision prepareForGuiStartup(boolean bringExistingToFront) {
        boolean stoppedSystemd = false;
        InstanceRecord existing = loadRecord();
        if (existing != null && existing.isValid()) {
            String pingReply = sendCommand(existing.port(), "PING " + existing.secret(), 700);
            if (pingReply != null && pingReply.startsWith("OK ")) {
                if (existing.mode() == Mode.GUI) {
                    if (!bringExistingToFront) {
                        return new GuiStartupDecision(false, false);
                    }
                    String showReply = sendCommand(existing.port(), "SHOW " + existing.secret(), 1200);
                    if (showReply != null && showReply.startsWith("OK")) {
                        return new GuiStartupDecision(false, false);
                    }
                } else if (existing.mode() == Mode.SERVICE) {
                    if (manageSystemd && isLinux()) {
                        stoppedSystemd = stopLinuxSystemdServiceIfActive();
                    }
                    sendCommand(existing.port(), "YIELD " + existing.secret(), 1500);
                    waitForInstanceExit(existing, 3500L);
                }
            }
        }

        // Eski surumden kalan instance.info yazmamis bir systemd --service calisiyor olabilir.
        if (!stoppedSystemd && manageSystemd && isLinux()) {
            stoppedSystemd = stopLinuxSystemdServiceIfActive();
            if (stoppedSystemd) {
                sleepQuietly(350L);
            }
        }

        return new GuiStartupDecision(true, stoppedSystemd);
    }

    public void stopBackgroundServiceOnExit() {
        if (manageSystemd && isLinux()) {
            stopLinuxSystemdServiceIfActive();
        }
    }

    /**
     * Headless --service acilmadan once canli bir GUI veya baska bir servis olup olmadigini kontrol eder.
     * Canli baska bir ornek varsa port calmayip temiz cikis yapar.
     */
    public boolean prepareForServiceStartup() {
        InstanceRecord existing = loadRecord();
        if (existing != null && existing.isValid()) {
            String pingReply = sendCommand(existing.port(), "PING " + existing.secret(), 700);
            if (pingReply != null && pingReply.startsWith("OK ")) {
                return false;
            }
        }
        return true;
    }

    public synchronized void start(Mode mode, Runnable onShowRequest, Runnable onYieldRequest) {
        stop();
        try {
            ServerSocket ss = new ServerSocket();
            ss.setReuseAddress(true);
            ss.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0));
            this.controlSocket = ss;
            this.ownSecret = generateSecret(24);
            this.running = true;

            saveRecord(new InstanceRecord(ss.getLocalPort(), mode, ProcessHandle.current().pid(), ownSecret));

            acceptThread = new Thread(() -> acceptLoop(mode, onShowRequest, onYieldRequest), "agabridge-instance-ipc");
            acceptThread.setDaemon(true);
            acceptThread.start();
        } catch (IOException ignored) {
        }
    }

    public synchronized void stop() {
        running = false;
        if (controlSocket != null) {
            try {
                controlSocket.close();
            } catch (IOException ignored) {
            }
            controlSocket = null;
        }
        if (ownSecret != null && !ownSecret.isBlank()) {
            InstanceRecord current = loadRecord();
            if (current != null && ownSecret.equals(current.secret())) {
                try {
                    Files.deleteIfExists(infoPath);
                } catch (IOException ignored) {
                }
            }
            ownSecret = "";
        }
    }

    public void resumeBackgroundServiceIfNeeded(boolean tookOverSystemdService) {
        if (!manageSystemd || !isLinux()) {
            return;
        }
        if (tookOverSystemdService || ServiceInstaller.isInstalled()) {
            startLinuxSystemdService();
        }
    }

    private void acceptLoop(Mode mode, Runnable onShowRequest, Runnable onYieldRequest) {
        while (running && controlSocket != null && !controlSocket.isClosed()) {
            try (Socket client = controlSocket.accept()) {
                client.setSoTimeout(1000);
                BufferedReader in = new BufferedReader(new InputStreamReader(client.getInputStream(), StandardCharsets.UTF_8));
                PrintWriter out = new PrintWriter(new OutputStreamWriter(client.getOutputStream(), StandardCharsets.UTF_8), true);
                String line = in.readLine();
                if (line == null) {
                    continue;
                }
                String[] parts = line.trim().split("\\s+", 2);
                if (parts.length < 2 || !ownSecret.equals(parts[1])) {
                    out.println("ERR UNAUTHORIZED");
                    continue;
                }
                String cmd = parts[0].toUpperCase(Locale.ROOT);
                switch (cmd) {
                    case "PING" -> out.println("OK " + mode.name() + " " + ProcessHandle.current().pid());
                    case "SHOW" -> {
                        if (mode == Mode.GUI && onShowRequest != null) {
                            out.println("OK SHOW");
                            onShowRequest.run();
                        } else {
                            out.println("ERR UNSUPPORTED");
                        }
                    }
                    case "YIELD" -> {
                        if (mode == Mode.SERVICE && onYieldRequest != null) {
                            out.println("OK YIELD");
                            Thread yieldThread = new Thread(onYieldRequest, "agabridge-service-yield");
                            yieldThread.setDaemon(false);
                            yieldThread.start();
                        } else {
                            out.println("ERR UNSUPPORTED");
                        }
                    }
                    default -> out.println("ERR UNKNOWN");
                }
            } catch (IOException ignored) {
            }
        }
    }

    private void waitForInstanceExit(InstanceRecord record, long maxWaitMs) {
        long deadline = System.currentTimeMillis() + maxWaitMs;
        while (System.currentTimeMillis() < deadline) {
            boolean pidAlive = record.pid() > 0 && ProcessHandle.of(record.pid()).map(ProcessHandle::isAlive).orElse(false);
            String ping = sendCommand(record.port(), "PING " + record.secret(), 250);
            if (!pidAlive && (ping == null || !ping.startsWith("OK "))) {
                sleepQuietly(150L);
                return;
            }
            sleepQuietly(120L);
        }
    }

    private static String sendCommand(int port, String command, int timeoutMs) {
        try (Socket sock = new Socket()) {
            sock.connect(new InetSocketAddress(InetAddress.getLoopbackAddress(), port), timeoutMs);
            sock.setSoTimeout(timeoutMs);
            PrintWriter out = new PrintWriter(new OutputStreamWriter(sock.getOutputStream(), StandardCharsets.UTF_8), true);
            BufferedReader in = new BufferedReader(new InputStreamReader(sock.getInputStream(), StandardCharsets.UTF_8));
            out.println(command);
            return in.readLine();
        } catch (IOException ignored) {
            return null;
        }
    }

    private InstanceRecord loadRecord() {
        if (!Files.isRegularFile(infoPath)) {
            return null;
        }
        Properties props = new Properties();
        try (Reader reader = Files.newBufferedReader(infoPath, StandardCharsets.UTF_8)) {
            props.load(reader);
            int port = Integer.parseInt(props.getProperty("port", "0").trim());
            Mode mode = Mode.valueOf(props.getProperty("mode", "GUI").trim().toUpperCase(Locale.ROOT));
            long pid = Long.parseLong(props.getProperty("pid", "0").trim());
            String secret = props.getProperty("secret", "").trim();
            return new InstanceRecord(port, mode, pid, secret);
        } catch (Exception ignored) {
            return null;
        }
    }

    private void saveRecord(InstanceRecord record) {
        try {
            Path parent = infoPath.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
                SecureFilePermissions.restrictDirectoryToOwner(parent);
            }
            Properties props = new Properties();
            props.setProperty("port", String.valueOf(record.port()));
            props.setProperty("mode", record.mode().name());
            props.setProperty("pid", String.valueOf(record.pid()));
            props.setProperty("secret", record.secret());
            try (Writer writer = Files.newBufferedWriter(infoPath, StandardCharsets.UTF_8)) {
                props.store(writer, "AgaBridge Active Instance");
            }
            SecureFilePermissions.restrictFileToOwner(infoPath);
        } catch (IOException ignored) {
        }
    }

    private static boolean stopLinuxSystemdServiceIfActive() {
        try {
            Process check = new ProcessBuilder("systemctl", "--user", "is-active", "--quiet", "agabridge.service")
                    .redirectErrorStream(true)
                    .start();
            if (!check.waitFor(2, TimeUnit.SECONDS) || check.exitValue() != 0) {
                return false;
            }
            Process stop = new ProcessBuilder("systemctl", "--user", "stop", "agabridge.service")
                    .redirectErrorStream(true)
                    .start();
            stop.waitFor(5, TimeUnit.SECONDS);
            return true;
        } catch (Exception ignored) {
            return false;
        }
    }

    private static void startLinuxSystemdService() {
        try {
            Process start = new ProcessBuilder("systemctl", "--user", "start", "agabridge.service")
                    .redirectErrorStream(true)
                    .start();
            start.waitFor(3, TimeUnit.SECONDS);
        } catch (Exception ignored) {
        }
    }

    private static boolean isLinux() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("linux");
    }

    private static String generateSecret(int len) {
        SecureRandom rng = new SecureRandom();
        StringBuilder sb = new StringBuilder(len);
        for (int i = 0; i < len; i++) {
            sb.append(HEX_CHARS.charAt(rng.nextInt(HEX_CHARS.length())));
        }
        return sb.toString();
    }

    private static void sleepQuietly(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }
}
