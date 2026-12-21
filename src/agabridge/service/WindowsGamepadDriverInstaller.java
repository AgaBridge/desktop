package agabridge.service;

import agabridge.Language;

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
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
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
                "/SILENT /NORESTART",
                "f103ced4e7ff7ccb49c8415a542c56768ed4da4fea252b8f4ffdac343074654a"
        ),
        VIGEM(
                "ViGEmBus",
                "https://github.com/nefarius/ViGEmBus/releases/download/v1.22.0/ViGEmBus_1.22.0_x64_x86_arm64.exe",
                "https://github.com/nefarius/ViGEmBus/releases/tag/v1.22.0",
                "ViGEmBus_1.22.0_x64_x86_arm64.exe",
                "/exenoui /qb /norestart",
                "89220a7865076b342892f98865f3499fb7c4cfd673159e89d352c360fd014c6a"
        );

        private final String displayName;
        private final String directDownloadUrl;
        private final String downloadPageUrl;
        private final String fileName;
        private final String silentArgs;
        private final String expectedSha256;

        InstallTarget(
                String displayName,
                String directDownloadUrl,
                String downloadPageUrl,
                String fileName,
                String silentArgs,
                String expectedSha256
        ) {
            this.displayName = displayName;
            this.directDownloadUrl = directDownloadUrl;
            this.downloadPageUrl = downloadPageUrl;
            this.fileName = fileName;
            this.silentArgs = silentArgs;
            this.expectedSha256 = expectedSha256;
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

        public String expectedSha256() {
            return expectedSha256;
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
                completionCallback.accept(new InstallResult(false, false, false, Language.text("Otomatik kurulum yalnızca Windows üzerinde desteklenir.", "Automatic installation is only available on Windows.")));
            }
            return;
        }
        if (!INSTALLING.compareAndSet(false, true)) {
            if (progressCallback != null) {
                progressCallback.accept(Language.text("Başka bir sürücü kurulumu zaten devam ediyor...", "A driver installation is already in progress..."));
            }
            return;
        }

        Thread worker = new Thread(() -> {
            try {
                Path cacheDir = Path.of(System.getProperty("user.home"), ".agabridge", "drivers");
                Files.createDirectories(cacheDir);
                Path installerPath = cacheDir.resolve(target.fileName());

                boolean cachedValid = Files.isRegularFile(installerPath)
                        && Files.size(installerPath) >= MIN_VALID_INSTALLER_BYTES
                        && verifyFileSha256(installerPath, target.expectedSha256());
                if (!cachedValid) {
                    Files.deleteIfExists(installerPath);
                    notifyProgress(progressCallback, target.displayName() + " indiriliyor...");
                    downloadInstaller(target, installerPath, progressCallback);
                }

                notifyProgress(progressCallback, target.displayName() + Language.text(" kuruluyor (yönetici izni onaylayın)...", " is being installed. Approve the administrator prompt..."));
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
                String msg = target.displayName() + Language.text(" kurulamadı (", " could not be installed (") + simplifyError(ex)
                        + Language.text("). 'İndir' ile kendiniz kurabilirsiniz.", "). Choose Download to install it manually.");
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
            throw new IOException(Language.text("İndirilen kurulum dosyası eksik", "Installer file missing"));
        }
        if (!verifyFileSha256(tempFile, target.expectedSha256())) {
            try {
                Files.deleteIfExists(tempFile);
            } catch (IOException ignored) {
            }
            throw new IOException(Language.text("Sürücü dosyası SHA-256 doğrulamasından geçemedi", "Driver SHA-256 verification failed"));
        }

        Files.move(tempFile, destination, StandardCopyOption.REPLACE_EXISTING);
    }

    private static InstallResult runElevatedInstaller(InstallTarget target, Path installerPath)
            throws IOException, InterruptedException {
        if (!verifyFileSha256(installerPath, target.expectedSha256())) {
            throw new IOException(Language.text("Sürücü dosyası bütünlük doğrulamasından geçemedi", "Driver integrity check failed"));
        }
        String escapedExe = installerPath.toAbsolutePath().toString().replace("'", "''");
        String escapedArgs = target.silentArgs().replace("'", "''");
        String expectedSha = target.expectedSha256().toLowerCase(Locale.ROOT);
        String psScript = "[Console]::OutputEncoding = [System.Text.Encoding]::UTF8; "
                + "$ErrorActionPreference = 'Stop'; "
                + "try { "
                + "$actualHash = (Get-FileHash -LiteralPath '" + escapedExe + "' -Algorithm SHA256).Hash.ToLowerInvariant(); "
                + "if ($actualHash -ne '" + expectedSha + "') { Write-Error 'SHA256 mismatch'; exit 1001 } "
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

        if (exitCode == 1001) {
            return new InstallResult(false, false, false, target.displayName() + Language.text(" dosyası bütünlük doğrulamasından geçemedi.", " failed the integrity check."));
        }
        if (exitCode == 0) {
            return new InstallResult(true, false, false, target.displayName() + Language.text(" kurulumu tamamlandı.", " installation complete."));
        }
        if (exitCode == 3010) {
            return new InstallResult(
                    true,
                    true,
                    false,
                    target.displayName() + Language.text(" kuruldu (sürücünün etkinleşmesi için Windows'u yeniden başlatmanız gerekebilir).", " installed. You may need to restart Windows.")
            );
        }
        String lowerOut = output.toLowerCase(Locale.ROOT);
        if (exitCode == 1223 || lowerOut.contains("canceled by the user") || lowerOut.contains("iptal")) {
            return new InstallResult(false, false, true, Language.text("Kurulum iptal edildi (yönetici izni verilmedi).", "Installation canceled. Administrator permission was denied."));
        }
        return new InstallResult(
                false,
                false,
                false,
                target.displayName() + Language.text(" kurulumu tamamlanamadı (kod ", " installation failed (code ") + exitCode + Language.text("). 'İndir' ile elle kurabilirsiniz.", "). Choose Download to install it manually.")
        );
    }

    public static boolean verifyFileSha256(Path file, String expectedHex) {
        if (file == null || expectedHex == null || expectedHex.length() != 64 || !Files.isRegularFile(file)) {
            return false;
        }
        try {
            byte[] expectedBytes = parseHexBytes(expectedHex);
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[16 * 1024];
            try (InputStream in = Files.newInputStream(file)) {
                int n;
                while ((n = in.read(buf)) != -1) {
                    if (n > 0) {
                        md.update(buf, 0, n);
                    }
                }
            }
            return MessageDigest.isEqual(md.digest(), expectedBytes);
        } catch (IOException | NoSuchAlgorithmException | IllegalArgumentException ex) {
            return false;
        }
    }

    private static byte[] parseHexBytes(String hex) {
        int len = hex.length();
        byte[] out = new byte[len / 2];
        for (int i = 0; i < len; i += 2) {
            int hi = Character.digit(hex.charAt(i), 16);
            int lo = Character.digit(hex.charAt(i + 1), 16);
            if (hi < 0 || lo < 0) {
                throw new IllegalArgumentException(Language.text("Gecersiz SHA-256 hex.", "Invalid SHA-256 hex."));
            }
            out[i / 2] = (byte) ((hi << 4) | lo);
        }
        return out;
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
