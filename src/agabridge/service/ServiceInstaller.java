package agabridge.service;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

/**
 * Isletim sistemine gore (Windows / Linux) uygun arka plan servisi kurulum ve kaldirma betiklerini calistirir.
 */
public final class ServiceInstaller {
    public record Result(boolean success, String message) {
    }

    private ServiceInstaller() {
    }

    public static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
    }

    public static boolean isInstalled() {
        if (isWindows()) {
            String appData = System.getenv("APPDATA");
            if (appData == null || appData.isBlank()) {
                return false;
            }
            Path vbs = Path.of(appData, "Microsoft", "Windows", "Start Menu", "Programs", "Startup", "AgaBridgeService.vbs");
            return Files.isRegularFile(vbs);
        }
        String home = System.getProperty("user.home");
        return Files.isRegularFile(Path.of(home, ".config", "autostart", "agabridge.desktop"))
                || Files.isRegularFile(Path.of(home, ".config", "systemd", "user", "agabridge.service"));
    }

    public static Result install() {
        return runOsScript(true);
    }

    public static Result uninstall() {
        return runOsScript(false);
    }

    private static Result runOsScript(boolean install) {
        String scriptName = isWindows()
                ? (install ? "install-service.bat" : "uninstall-service.bat")
                : (install ? "install-service.sh" : "uninstall-service.sh");
        Path script = resolveScriptPath(scriptName);
        if (script == null) {
            return new Result(false, "Betik bulunamadı: scripts/" + scriptName);
        }

        try {
            ProcessBuilder pb = isWindows()
                    ? new ProcessBuilder("cmd.exe", "/c", script.toAbsolutePath().toString())
                    : new ProcessBuilder("bash", script.toAbsolutePath().toString());
            pb.directory(script.getParent().getParent().toFile());
            pb.redirectErrorStream(true);
            Process proc = pb.start();

            StringBuilder out = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(proc.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    if (!line.isBlank()) {
                        out.append(line.trim()).append('\n');
                    }
                }
            }
            int code = proc.waitFor();
            String msg = out.toString().trim();
            if (code == 0) {
                if (msg.isEmpty()) {
                    msg = install ? "Arka plan servisi kuruldu." : "Arka plan servisi kaldırıldı.";
                }
                return new Result(true, msg);
            }
            return new Result(false, "Betik hata ile çıktı (" + code + "): " + msg);
        } catch (Exception ex) {
            return new Result(false, "Betik çalıştırılamadı: " + ex.getMessage());
        }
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
