package agabridge.service;

import java.awt.Desktop;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * Windows oyun kolu suruculerini (vJoy, ViGEmBus) yonetici izni (UAC) ile indirip kurar
 * veya kullaniciya resmi indirme sayfasini tarayicida acar.
 */
public final class WindowsGamepadDriverInstaller {
    public enum InstallTarget {
        VJOY(
                "vJoy",
                "https://github.com/jshafer817/vJoy/releases/download/v2.1.9.1/vJoySetup.exe",
                "https://github.com/jshafer817/vJoy/releases/tag/v2.1.9.1",
                "vJoySetup.exe",
                "/SILENT /NORESTART"
        ),
        VIGEM(
                "ViGEmBus",
                "https://github.com/nefarius/ViGEmBus/releases/download/v1.22.0/ViGEmBus_1.22.0_x64_x86_arm64.exe",
                "https://github.com/nefarius/ViGEmBus/releases/tag/v1.22.0",
                "ViGEmBus_1.22.0_x64_x86_arm64.exe",
                "/exenoui /qb /norestart"
        );

        private final String displayName;
        private final String directDownloadUrl;
        private final String downloadPageUrl;
        private final String fileName;
        private final String silentArgs;

        InstallTarget(
                String displayName,
                String directDownloadUrl,
                String downloadPageUrl,
                String fileName,
                String silentArgs
        ) {
            this.displayName = displayName;
            this.directDownloadUrl = directDownloadUrl;
            this.downloadPageUrl = downloadPageUrl;
            this.fileName = fileName;
            this.silentArgs = silentArgs;
        }

        public String displayName() {
            return displayName;
        }

        public String directDownloadUrl() {
            return directDownloadUrl;
        }

        public String downloadPageUrl() {
            return downloadPageUrl;
        }

        public String fileName() {
            return fileName;
        }

        public String silentArgs() {
            return silentArgs;
        }
    }

    public record InstallResult(boolean success, boolean rebootRecommended, boolean canceledByUser, String message) {
    }

    private static final AtomicBoolean INSTALLING = new AtomicBoolean(false);
    private static final long MIN_VALID_INSTALLER_BYTES = 100_000L;

    private WindowsGamepadDriverInstaller() {
    }

    public static boolean isInstalling() {
        return INSTALLING.get();
    }

    public static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
    }

    public static void installWithElevation(
            InstallTarget target,
            Consumer<String> progressCallback,
            Consumer<InstallResult> completionCallback
    ) {
        if (target == null) {
            return;
        }
        if (!isWindows()) {
            if (completionCallback != null) {
                completionCallback.accept(new InstallResult(false, false, false, "Otomatik kurulum yalnızca Windows üzerinde desteklenir."));
            }
            return;
        }
        if (!INSTALLING.compareAndSet(false, true)) {
            if (progressCallback != null) {
                progressCallback.accept("Başka bir sürücü kurulumu zaten devam ediyor...");
            }
            return;
        }

        Thread worker = new Thread(() -> {
            try {
                Path cacheDir = Path.of(System.getProperty("java.io.tmpdir"), "AgaBridge", "drivers");
                Files.createDirectories(cacheDir);
                Path installerPath = cacheDir.resolve(target.fileName());

                if (!Files.isRegularFile(installerPath) || Files.size(installerPath) < MIN_VALID_INSTALLER_BYTES) {
                    notifyProgress(progressCallback, target.displayName() + " indiriliyor...");
                    downloadInstaller(target, installerPath, progressCallback);
                }

                notifyProgress(progressCallback, target.displayName() + " kuruluyor (yönetici izni onaylayın)...");
                InstallResult result = runElevatedInstaller(target, installerPath);
                if (!result.success() && !result.canceledByUser()) {
                    try {
                        Files.deleteIfExists(installerPath);
                    } catch (IOException ignored) {
                    }
                }
                if (completionCallback != null) {
                    completionCallback.accept(result);
                }
            } catch (Exception ex) {
                String msg = target.displayName() + " kurulamadı (" + simplifyError(ex)
                        + "). 'İndir' ile kendiniz kurabilirsiniz.";
                if (completionCallback != null) {
                    completionCallback.accept(new InstallResult(false, false, false, msg));
                }
            } finally {
                INSTALLING.set(false);
            }
        }, "agabridge-driver-installer");
        worker.setDaemon(true);
        worker.start();
    }

    public static boolean openDownloadPage(InstallTarget target) {
        if (target == null) {
            return false;
        }
        String url = target.downloadPageUrl();
        try {
            if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                Desktop.getDesktop().browse(URI.create(url));
                return true;
            }
        } catch (Exception ignored) {
        }
        if (isWindows()) {
            try {
                new ProcessBuilder("cmd", "/c", "start", "", url).start();
                return true;
            } catch (IOException ignored) {
            }
        }
        return false;
    }

    private static void downloadInstaller(
            InstallTarget target,
            Path destination,
            Consumer<String> progressCallback
    ) throws IOException, InterruptedException {
        HttpClient client = HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NORMAL)
                .connectTimeout(Duration.ofSeconds(20))
                .build();

        HttpRequest request = HttpRequest.newBuilder(URI.create(target.directDownloadUrl()))
                .header("User-Agent", "AgaBridge-Desktop/0.1.0")
                .timeout(Duration.ofMinutes(3))
                .GET()
                .build();

        HttpResponse<InputStream> response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
        int status = response.statusCode();
        if (status < 200 || status >= 300) {
            try (InputStream ignored = response.body()) {
                throw new IOException("HTTP " + status);
            }
        }

        long contentLength = response.headers().firstValueAsLong("Content-Length").orElse(-1L);
        Path tempFile = destination.resolveSibling(destination.getFileName() + ".part");
        long totalRead = 0L;
        int lastPercent = -1;

        try (InputStream in = response.body(); OutputStream out = Files.newOutputStream(tempFile)) {
            byte[] buf = new byte[16 * 1024];
            int n;
            while ((n = in.read(buf)) >= 0) {
                if (n == 0) {
                    continue;
                }
                out.write(buf, 0, n);
                totalRead += n;
                if (contentLength > 0) {
                    int pct = (int) Math.min(100L, (totalRead * 100L) / contentLength);
                    if (pct >= lastPercent + 5 || pct == 100) {
                        lastPercent = pct;
                        notifyProgress(progressCallback, target.displayName() + " indiriliyor (%" + pct + ")...");
                    }
                }
            }
        } catch (IOException ex) {
            try {
                Files.deleteIfExists(tempFile);
            } catch (IOException ignored) {
            }
            throw ex;
        }

        if (totalRead < MIN_VALID_INSTALLER_BYTES) {
            try {
                Files.deleteIfExists(tempFile);
            } catch (IOException ignored) {
            }
            throw new IOException("İndirilen kurulum dosyası eksik");
        }

        Files.move(tempFile, destination, StandardCopyOption.REPLACE_EXISTING);
    }

    private static InstallResult runElevatedInstaller(InstallTarget target, Path installerPath)
            throws IOException, InterruptedException {
        String escapedExe = installerPath.toAbsolutePath().toString().replace("'", "''");
        String escapedArgs = target.silentArgs().replace("'", "''");
        String psScript = "[Console]::OutputEncoding = [System.Text.Encoding]::UTF8; "
                + "$ErrorActionPreference = 'Stop'; "
                + "try { "
                + "$p = Start-Process -FilePath '" + escapedExe + "' "
                + "-ArgumentList '" + escapedArgs + "' -Verb RunAs -PassThru -Wait; "
                + "exit $p.ExitCode "
                + "} catch [System.ComponentModel.Win32Exception] { "
                + "Write-Error $_.Exception.Message; "
                + "if ($_.Exception.NativeErrorCode -eq 1223) { exit 1223 } else { exit 1 } "
                + "} catch { "
                + "Write-Error $_.Exception.Message; "
                + "exit 1 "
                + "}";

        Process process = new ProcessBuilder(
                "powershell.exe",
                "-NoProfile",
                "-WindowStyle", "Hidden",
                "-ExecutionPolicy", "Bypass",
                "-Command", psScript
        ).redirectErrorStream(true).start();

        String output;
        try (InputStream in = process.getInputStream()) {
            output = new String(in.readAllBytes(), StandardCharsets.UTF_8).trim();
        }
        int exitCode = process.waitFor();

        if (exitCode == 0) {
            return new InstallResult(true, false, false, target.displayName() + " kurulumu tamamlandı.");
        }
        if (exitCode == 3010) {
            return new InstallResult(
                    true,
                    true,
                    false,
                    target.displayName() + " kuruldu (sürücünün etkinleşmesi için Windows'u yeniden başlatmanız gerekebilir)."
            );
        }
        String lowerOut = output.toLowerCase(Locale.ROOT);
        if (exitCode == 1223 || lowerOut.contains("canceled by the user") || lowerOut.contains("iptal")) {
            return new InstallResult(false, false, true, "Kurulum iptal edildi (yönetici izni verilmedi).");
        }
        return new InstallResult(
                false,
                false,
                false,
                target.displayName() + " kurulumu tamamlanamadı (kod " + exitCode + "). 'İndir' ile elle kurabilirsiniz."
        );
    }

    private static void notifyProgress(Consumer<String> callback, String message) {
        if (callback != null && message != null) {
            callback.accept(message);
        }
    }

    private static String simplifyError(Exception ex) {
        String msg = ex.getMessage();
        if (msg == null || msg.isBlank()) {
            return ex.getClass().getSimpleName();
        }
        return msg.length() > 80 ? msg.substring(0, 80) + "..." : msg;
    }
}
