package agabridge.service;

import agabridge.Language;

import agabridge.protocol.ProtocolConstants;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

/**
 * Isletim sistemine gore (Windows / Linux) otomatik baslatma ve Windows Guvenlik Duvari
 * port izinlerini yonetir.
 */
public final class ServiceInstaller {
    private static final String WIN_RUN_REG_KEY = "HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\Run";
    private static final String WIN_RUN_VALUE_NAME = "AgaBridge";
    private static final String WIN_FW_TCP_RULE = "AgaBridge TCP";
    private static final String WIN_FW_UDP_RULE = "AgaBridge UDP";

    public record Result(boolean success, String message) {
    }

    private ServiceInstaller() {
    }

    public static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
    }

    public static boolean isInstalled() {
        if (isWindows()) {
            if (hasWindowsRegistryAutostart()) {
                return true;
            }
            Path vbs = legacyWindowsStartupVbs();
            return vbs != null && Files.isRegularFile(vbs);
        }
        String home = System.getProperty("user.home");
        return Files.isRegularFile(Path.of(home, ".config", "autostart", "agabridge.desktop"))
                || Files.isRegularFile(Path.of(home, ".config", "systemd", "user", "agabridge.service"));
    }

    public static Result install() {
        if (isWindows()) {
            return installWindowsAutostart();
        }
        return runOsScript(true);
    }

    public static Result uninstall() {
        if (isWindows()) {
            return uninstallWindowsAutostart();
        }
        return runOsScript(false);
    }

    public static boolean isWindowsFirewallConfigured() {
        if (!isWindows()) {
            return true;
        }
        return hasWindowsFirewallRule(WIN_FW_TCP_RULE) && hasWindowsFirewallRule(WIN_FW_UDP_RULE);
    }

    /**
     * Windows Defender Guvenlik Duvari'nda gelen TCP veri ve UDP kesif portlarina yonetici izniyle (UAC) kural ekler.
     */
    public static Result configureWindowsFirewall(int tcpPort) {
        if (!isWindows()) {
            return new Result(true, Language.text("Bu işlem yalnızca Windows için gereklidir.", "This action is only required on Windows."));
        }
        int safeTcp = (tcpPort >= 1024 && tcpPort <= 65535) ? tcpPort : ProtocolConstants.DEFAULT_PORT;
        int safeUdp = ProtocolConstants.DISCOVERY_PORT;

        String innerCmd = "netsh advfirewall firewall delete rule name=\"" + WIN_FW_TCP_RULE + "\" >nul 2>&1 & "
                + "netsh advfirewall firewall delete rule name=\"" + WIN_FW_UDP_RULE + "\" >nul 2>&1 & "
                + "netsh advfirewall firewall add rule name=\"" + WIN_FW_TCP_RULE
                + "\" dir=in action=allow protocol=TCP localport=" + safeTcp + " profile=any & "
                + "netsh advfirewall firewall add rule name=\"" + WIN_FW_UDP_RULE
                + "\" dir=in action=allow protocol=UDP localport=" + safeUdp + " profile=any";

        String escapedInner = innerCmd.replace("'", "''");
        String psScript = "[Console]::OutputEncoding = [System.Text.Encoding]::UTF8; "
                + "$ErrorActionPreference = 'Stop'; "
                + "try { "
                + "$p = Start-Process -FilePath 'cmd.exe' -ArgumentList '/c " + escapedInner + "' -Verb RunAs -WindowStyle Hidden -PassThru -Wait; "
                + "exit $p.ExitCode "
                + "} catch [System.ComponentModel.Win32Exception] { "
                + "if ($_.Exception.NativeErrorCode -eq 1223) { exit 1223 } else { Write-Error $_.Exception.Message; exit 1 } "
                + "} catch { Write-Error $_.Exception.Message; exit 1 }";

        try {
            Process proc = new ProcessBuilder(
                    "powershell.exe",
                    "-NoProfile",
                    "-WindowStyle", "Hidden",
                    "-ExecutionPolicy", "Bypass",
                    "-Command", psScript
            ).redirectErrorStream(true).start();
            String out = readAllOutput(proc, StandardCharsets.UTF_8);
            if (!proc.waitFor(30, TimeUnit.SECONDS)) {
                proc.destroyForcibly();
                return new Result(false, Language.text("Güvenlik duvarı işlemi zaman aşımına uğradı.", "Firewall operation timed out."));
            }
            int code = proc.exitValue();
            if (code == 0) {
                return new Result(true, Language.text("Windows Güvenlik Duvarı izni eklendi (TCP ", "Windows Firewall access granted (TCP ") + safeTcp + ", UDP " + safeUdp + ").");
            }
            if (code == 1223 || out.toLowerCase(Locale.ROOT).contains("canceled") || out.toLowerCase(Locale.ROOT).contains("iptal")) {
                return new Result(false, Language.text("İşlem iptal edildi (yönetici izni verilmedi).", "Canceled. Administrator permission was denied."));
            }
            return new Result(false, Language.text("Güvenlik duvarı kuralı eklenemedi (kod ", "Cannot add firewall rule (code ") + code + ").");
        } catch (Exception ex) {
            return new Result(false, Language.text("Güvenlik duvarı ayarlanamadı: ", "Cannot configure firewall: ") + ex.getMessage());
        }
    }

    private static Result installWindowsAutostart() {
        String launchCmd = resolveWindowsLaunchCommand();
        if (launchCmd == null) {
            return runOsScript(true);
        }
        try {
            Process proc = new ProcessBuilder(
                    "reg.exe", "add", WIN_RUN_REG_KEY,
                    "/v", WIN_RUN_VALUE_NAME,
                    "/t", "REG_SZ",
                    "/d", launchCmd,
                    "/f"
            ).redirectErrorStream(true).start();
            String out = readAllOutput(proc, Charset.defaultCharset());
            if (proc.waitFor(10, TimeUnit.SECONDS) && proc.exitValue() == 0) {
                deleteLegacyWindowsVbsQuietly();
                return new Result(true, Language.text("AgaBridge Windows açılışında sistem tepsisinde başlayacak şekilde ayarlandı.", "AgaBridge will start in the system tray when Windows starts."));
            }
            return new Result(false, Language.text("Windows başlangıç kaydı eklenemedi: ", "Cannot add Windows startup entry: ") + out);
        } catch (Exception ex) {
            return new Result(false, Language.text("Windows başlangıç kaydı eklenemedi: ", "Cannot add Windows startup entry: ") + ex.getMessage());
        }
    }

    private static Result uninstallWindowsAutostart() {
        boolean removedAny = false;
        try {
            Process proc = new ProcessBuilder(
                    "reg.exe", "delete", WIN_RUN_REG_KEY,
                    "/v", WIN_RUN_VALUE_NAME,
                    "/f"
            ).redirectErrorStream(true).start();
            readAllOutput(proc, Charset.defaultCharset());
            if (proc.waitFor(10, TimeUnit.SECONDS) && proc.exitValue() == 0) {
                removedAny = true;
            }
        } catch (Exception ignored) {
        }
        if (deleteLegacyWindowsVbsQuietly()) {
            removedAny = true;
        }
        return new Result(true, removedAny
                ? Language.text("AgaBridge Windows başlangıç kaydı kaldırıldı.", "Windows startup entry removed.")
                : Language.text("Windows başlangıç kaydı zaten kurulu değildi.", "No Windows startup entry was installed."));
    }

    private static boolean hasWindowsRegistryAutostart() {
        try {
            Process proc = new ProcessBuilder(
                    "reg.exe", "query", WIN_RUN_REG_KEY, "/v", WIN_RUN_VALUE_NAME
            ).redirectErrorStream(true).start();
            readAllOutput(proc, Charset.defaultCharset());
            return proc.waitFor(5, TimeUnit.SECONDS) && proc.exitValue() == 0;
        } catch (Exception ignored) {
            return false;
        }
    }

    private static boolean hasWindowsFirewallRule(String ruleName) {
        try {
            Process proc = new ProcessBuilder(
                    "netsh", "advfirewall", "firewall", "show", "rule", "name=" + ruleName
            ).redirectErrorStream(true).start();
            readAllOutput(proc, Charset.defaultCharset());
            return proc.waitFor(5, TimeUnit.SECONDS) && proc.exitValue() == 0;
        } catch (Exception ignored) {
            return false;
        }
    }

    private static String resolveWindowsLaunchCommand() {
        // 1. jpackage yerlesik AgaBridge.exe ile calisiliyorsa dogrudan onu kullan.
        Optional<String> currentCmd = ProcessHandle.current().info().command();
        if (currentCmd.isPresent()) {
            Path exe = Path.of(currentCmd.get());
            if (exe.getFileName() != null
                    && exe.getFileName().toString().equalsIgnoreCase("AgaBridge.exe")
                    && Files.isRegularFile(exe)) {
                return "\"" + exe.toAbsolutePath() + "\" --minimized";
            }
        }

        // 2. Kurulum/calisma dizininde AgaBridge.exe, AgaBridge.vbs veya bin\AgaBridge.bat ara.
        Path appDir = resolveApplicationBaseDir();
        if (appDir != null) {
            Path exe = appDir.resolve("AgaBridge.exe");
            if (Files.isRegularFile(exe)) {
                return "\"" + exe.toAbsolutePath() + "\" --minimized";
            }
            Path vbs = appDir.resolve("AgaBridge.vbs");
            if (Files.isRegularFile(vbs)) {
                return "wscript.exe \"" + vbs.toAbsolutePath() + "\" --minimized";
            }
            Path bat = appDir.resolve("bin").resolve("AgaBridge.bat");
            if (Files.isRegularFile(bat)) {
                return "cmd.exe /c \"\"" + bat.toAbsolutePath() + "\" --minimized\"";
            }
        }
        return null;
    }

    private static Path resolveApplicationBaseDir() {
        try {
            Path codeSrc = Path.of(ServiceInstaller.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            Path cursor = Files.isDirectory(codeSrc) ? codeSrc : codeSrc.getParent();
            for (int i = 0; i < 6 && cursor != null; i++) {
                if (Files.isRegularFile(cursor.resolve("AgaBridge.exe"))
                        || Files.isRegularFile(cursor.resolve("AgaBridge.vbs"))
                        || Files.isRegularFile(cursor.resolve("bin").resolve("AgaBridge.bat"))) {
                    return cursor.toAbsolutePath();
                }
                cursor = cursor.getParent();
            }
        } catch (Exception ignored) {
        }
        Path cwd = Path.of("").toAbsolutePath();
        if (Files.isRegularFile(cwd.resolve("AgaBridge.exe"))
                || Files.isRegularFile(cwd.resolve("AgaBridge.vbs"))
                || Files.isRegularFile(cwd.resolve("bin").resolve("AgaBridge.bat"))) {
            return cwd;
        }
        return null;
    }

    private static Path legacyWindowsStartupVbs() {
        String appData = System.getenv("APPDATA");
        if (appData == null || appData.isBlank()) {
            return null;
        }
        return Path.of(appData, "Microsoft", "Windows", "Start Menu", "Programs", "Startup", "AgaBridgeService.vbs");
    }

    private static boolean deleteLegacyWindowsVbsQuietly() {
        Path vbs = legacyWindowsStartupVbs();
        if (vbs != null) {
            try {
                return Files.deleteIfExists(vbs);
            } catch (Exception ignored) {
            }
        }
        return false;
    }

    private static Result runOsScript(boolean install) {
        String scriptName = isWindows()
                ? (install ? "install-service.bat" : "uninstall-service.bat")
                : (install ? "install-service.sh" : "uninstall-service.sh");
        Path script = resolveScriptPath(scriptName);
        if (script == null) {
            return new Result(false, Language.text("Betik bulunamadı: scripts/", "Script not found: scripts/") + scriptName);
        }

        try {
            ProcessBuilder pb = isWindows()
                    ? new ProcessBuilder("cmd.exe", "/c", script.toAbsolutePath().toString())
                    : new ProcessBuilder("bash", script.toAbsolutePath().toString());
            pb.directory(script.getParent().getParent().toFile());
            pb.redirectErrorStream(true);
            Process proc = pb.start();

            Charset cs = isWindows() ? Charset.defaultCharset() : StandardCharsets.UTF_8;
            String msg = readAllOutput(proc, cs);
            int code = proc.waitFor();
            if (code == 0) {
                if (msg.isEmpty()) {
                    msg = install ? Language.text("Arka plan servisi kuruldu.", "Background service installed.") : Language.text("Arka plan servisi kaldırıldı.", "Background service removed.");
                }
                return new Result(true, msg);
            }
            return new Result(false, Language.text("Betik hata ile çıktı (", "Script failed (") + code + "): " + msg);
        } catch (Exception ex) {
            return new Result(false, Language.text("Betik çalıştırılamadı: ", "Cannot run script: ") + ex.getMessage());
        }
    }

    private static String readAllOutput(Process proc, Charset charset) throws Exception {
        StringBuilder out = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(proc.getInputStream(), charset))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (!line.isBlank()) {
                    out.append(line.trim()).append('\n');
                }
            }
        }
        return out.toString().trim();
    }

    private static Path resolveScriptPath(String scriptName) {
        Path direct = Path.of("scripts", scriptName);
        if (Files.isRegularFile(direct)) {
            return direct.toAbsolutePath();
        }
        try {
            Path codeSrc = Path.of(ServiceInstaller.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            Path cursor = Files.isDirectory(codeSrc) ? codeSrc : codeSrc.getParent();
            for (int i = 0; i < 6 && cursor != null; i++) {
                Path candidate = cursor.resolve("scripts").resolve(scriptName);
                if (Files.isRegularFile(candidate)) {
                    return candidate.toAbsolutePath();
                }
                cursor = cursor.getParent();
            }
        } catch (Exception ignored) {
        }
        return null;
    }
}
