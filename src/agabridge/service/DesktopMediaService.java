package agabridge.service;

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.net.URI;
import java.net.URLConnection;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageOutputStream;

/**
 * Linux MPRIS2 (D-Bus) ve Windows SMTC (GlobalSystemMediaTransportControls + medya tuslari)
 * uzerinden bilgisayarda calan muzik/medya bilgisini okur ve oynatma/sarma komutlarini iletir.
 */
public final class DesktopMediaService {
    private static final Pattern BUS_NAME_PATTERN = Pattern.compile("['\"](org\\.mpris\\.MediaPlayer2\\.[^'\"]+)['\"]");
    private static final Pattern INT64_PATTERN = Pattern.compile("(?:int64|uint64)\\s+(-?\\d+)");

    private final BooleanSupplier isConnectedSupplier;
    private final Consumer<String> onMediaStateJson;
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "agabridge-media-monitor");
        t.setDaemon(true);
        return t;
    });

    private final boolean linux;
    private final boolean windows;

    private volatile String activeBusName = "";
    private volatile String activeTrackId = "";
    private volatile String lastSentSignature = "";
    private volatile String cachedArtUrl = "";
    private volatile String cachedArtB64 = "";
    private volatile String lastSentArtKey = "";
    private volatile long lastPositionSentMs = -1L;
    private volatile long lastPollTimeMs = 0L;
    private volatile boolean started = false;

    private volatile Process winHelperProcess;
    private volatile PrintWriter winHelperWriter;
    private volatile boolean winHelperReady = false;

    public DesktopMediaService(BooleanSupplier isConnectedSupplier, Consumer<String> onMediaStateJson) {
        this.isConnectedSupplier = isConnectedSupplier;
        this.onMediaStateJson = onMediaStateJson;
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        this.linux = os.contains("linux");
        this.windows = os.contains("win");
    }

    public void start() {
        if (started) {
            return;
        }
        if (linux) {
            started = true;
            scheduler.scheduleWithFixedDelay(this::pollSafely, 1200, 2000, TimeUnit.MILLISECONDS);
        } else if (windows) {
            started = true;
            scheduler.execute(this::startWindowsHelper);
        }
    }

    public void pushCurrentStateNow() {
        if (!started) {
            return;
        }
        if (windows) {
            scheduler.execute(() -> {
                if (winHelperWriter != null && winHelperReady) {
                    winHelperWriter.println("PUSH");
                    winHelperWriter.flush();
                } else if (winHelperProcess == null || !winHelperProcess.isAlive()) {
                    startWindowsHelper();
                }
            });
            return;
        }
        lastSentSignature = "";
        lastSentArtKey = "";
        scheduler.execute(this::pollSafely);
    }

    public void handleCommand(String command) {
        if (command == null || command.isBlank()) {
            return;
        }
        final String trimmed = command.trim();
        if (windows) {
            scheduler.execute(() -> handleWindowsCommand(trimmed));
            return;
        }
        if (!linux) {
            return;
        }
        scheduler.execute(() -> {
            String bus = activeBusName;
            if (bus == null || bus.isEmpty()) {
                List<String> players = listMprisPlayers();
                if (!players.isEmpty()) {
                    bus = players.get(0);
                    activeBusName = bus;
                }
            }
            if (bus == null || bus.isEmpty()) {
                return;
            }
            if (trimmed.toUpperCase(Locale.ROOT).startsWith("SEEK:")) {
                try {
                    long targetMs = Long.parseLong(trimmed.substring(5).trim());
                    long targetMicros = Math.max(0L, targetMs) * 1000L;
                    String trackId = activeTrackId;
                    if (trackId != null && !trackId.isEmpty()) {
                        runGdbus(
                                "gdbus", "call", "--session",
                                "--dest", bus,
                                "--object-path", "/org/mpris/MediaPlayer2",
                                "--method", "org.mpris.MediaPlayer2.Player.SetPosition",
                                trackId,
                                String.valueOf(targetMicros)
                        );
                    }
                } catch (NumberFormatException ignored) {
                }
                lastSentSignature = "";
                scheduler.schedule(this::pollSafely, 250, TimeUnit.MILLISECONDS);
                return;
            }

            String method = switch (trimmed.toUpperCase(Locale.ROOT)) {
                case "PLAY_PAUSE" -> "PlayPause";
                case "NEXT" -> "Next";
                case "PREVIOUS" -> "Previous";
                default -> "";
            };
            if (method.isEmpty()) {
                return;
            }
            runGdbus(
                    "gdbus", "call", "--session",
                    "--dest", bus,
                    "--object-path", "/org/mpris/MediaPlayer2",
                    "--method", "org.mpris.MediaPlayer2.Player." + method
            );
            lastSentSignature = "";
            scheduler.schedule(this::pollSafely, 250, TimeUnit.MILLISECONDS);
        });
    }

    public void stop() {
        started = false;
        scheduler.shutdownNow();
        try {
            scheduler.awaitTermination(300, TimeUnit.MILLISECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
        stopWindowsHelper();
    }

    private void startWindowsHelper() {
        if (!started || !windows) {
            return;
        }
        stopWindowsHelper();
        try {
            Path scriptPath = resolveWindowsHelperScript();
            ProcessBuilder pb = new ProcessBuilder(
                    "powershell.exe",
                    "-NoProfile",
                    "-WindowStyle", "Hidden",
                    "-ExecutionPolicy", "Bypass",
                    "-File", scriptPath.toAbsolutePath().toString()
            );
            pb.redirectErrorStream(false);
            Process proc = pb.start();
            this.winHelperProcess = proc;
            this.winHelperWriter = new PrintWriter(
                    new OutputStreamWriter(proc.getOutputStream(), StandardCharsets.UTF_8),
                    true
            );

            Thread errDrain = new Thread(() -> {
                try (BufferedReader er = new BufferedReader(
                        new InputStreamReader(proc.getErrorStream(), StandardCharsets.UTF_8))) {
                    while (er.readLine() != null) {
                        // stderr tamponunu bosalt
                    }
                } catch (IOException ignored) {
                }
            }, "agabridge-win-media-err");
            errDrain.setDaemon(true);
            errDrain.start();

            Thread outReader = new Thread(() -> {
                try (BufferedReader br = new BufferedReader(
                        new InputStreamReader(proc.getInputStream(), StandardCharsets.UTF_8))) {
                    String line;
                    while (started && (line = br.readLine()) != null) {
                        String t = line.trim();
                        if ("READY".equals(t)) {
                            winHelperReady = true;
                            PrintWriter writer = winHelperWriter;
                            if (isConnectedSupplier.getAsBoolean() && writer != null) {
                                writer.println("PUSH");
                                writer.flush();
                            }
                        } else if (t.startsWith("MEDIA_JSON:")) {
                            String json = t.substring(11).trim();
                            if (!json.isEmpty() && isConnectedSupplier.getAsBoolean()) {
                                onMediaStateJson.accept(json);
                            }
                        } else if ("MEDIA_UNAVAILABLE".equals(t)) {
                            winHelperReady = false;
                            break;
                        }
                    }
                } catch (IOException ignored) {
                } finally {
                    winHelperReady = false;
                }
            }, "agabridge-win-media-out");
            outReader.setDaemon(true);
            outReader.start();
        } catch (Exception ignored) {
            winHelperReady = false;
        }
    }

    private void stopWindowsHelper() {
        winHelperReady = false;
        PrintWriter w = winHelperWriter;
        winHelperWriter = null;
        if (w != null) {
            try {
                w.println("QUIT");
                w.flush();
                w.close();
            } catch (Exception ignored) {
            }
        }
        Process p = winHelperProcess;
        winHelperProcess = null;
        if (p != null) {
            try {
                if (!p.waitFor(300, TimeUnit.MILLISECONDS)) {
                    p.destroyForcibly();
                }
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                p.destroyForcibly();
            }
        }
    }

    private void handleWindowsCommand(String command) {
        String upper = command.toUpperCase(Locale.ROOT);
        if (winHelperWriter != null && winHelperReady && winHelperProcess != null && winHelperProcess.isAlive()) {
            winHelperWriter.println(upper);
            winHelperWriter.flush();
            return;
        }
        sendWindowsMediaKeyFallback(upper);
    }

    private static void sendWindowsMediaKeyFallback(String upperCommand) {
        int vk = switch (upperCommand) {
            case "PLAY_PAUSE" -> 0xB3; // VK_MEDIA_PLAY_PAUSE
            case "NEXT" -> 0xB0;       // VK_MEDIA_NEXT_TRACK
            case "PREVIOUS" -> 0xB1;   // VK_MEDIA_PREV_TRACK
            default -> -1;
        };
        if (vk <= 0) {
            return;
        }
        try {
            boolean is64 = ValueLayout.ADDRESS.byteSize() == 8;
            int inputSize = is64 ? 40 : 28;
            int unionOff = is64 ? 8 : 4;
            Linker linker = Linker.nativeLinker();
            SymbolLookup user32 = SymbolLookup.libraryLookup("user32.dll", Arena.global());
            MethodHandle sendInput = linker.downcallHandle(
                    user32.find("SendInput").orElseThrow(),
                    FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_INT)
            );
            try (Arena call = Arena.ofConfined()) {
                MemorySegment inputs = call.allocate((long) inputSize * 2L, 8);
                inputs.fill((byte) 0);
                // Key down
                inputs.set(ValueLayout.JAVA_INT, 0, 1);
                inputs.set(ValueLayout.JAVA_SHORT, unionOff, (short) vk);
                // Key up
                inputs.set(ValueLayout.JAVA_INT, inputSize, 1);
                inputs.set(ValueLayout.JAVA_SHORT, inputSize + unionOff, (short) vk);
                inputs.set(ValueLayout.JAVA_INT, inputSize + unionOff + 4, 0x0002);
                int ignored = (int) sendInput.invokeExact(2, inputs, inputSize);
            }
        } catch (Throwable ignored) {
        }
    }

    private static Path resolveWindowsHelperScript() throws IOException {
        Path direct = Path.of("scripts", "win_media_helper.ps1");
        if (Files.isRegularFile(direct)) {
            return direct.toAbsolutePath();
        }
        try {
            Path codeSrc = Path.of(DesktopMediaService.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            Path cursor = Files.isDirectory(codeSrc) ? codeSrc : codeSrc.getParent();
            for (int i = 0; i < 6 && cursor != null; i++) {
                Path candidate = cursor.resolve("scripts").resolve("win_media_helper.ps1");
                if (Files.isRegularFile(candidate)) {
                    return candidate.toAbsolutePath();
                }
                cursor = cursor.getParent();
            }
        } catch (Exception ignored) {
        }
        Path configDir = Path.of(System.getProperty("user.home"), ".agabridge");
        Files.createDirectories(configDir);
        Path fallback = configDir.resolve("win_media_helper.ps1");
        Files.writeString(fallback, EMBEDDED_WIN_MEDIA_HELPER, StandardCharsets.UTF_8);
        return fallback;
    }

    private static final String EMBEDDED_WIN_MEDIA_HELPER = """
            $ErrorActionPreference = 'SilentlyContinue'
            [Console]::InputEncoding = [System.Text.Encoding]::UTF8
            [Console]::OutputEncoding = [System.Text.Encoding]::UTF8
            Add-Type -AssemblyName System.Runtime.WindowsRuntime
            Add-Type -AssemblyName System.Drawing
            $asTaskGeneric = ([System.WindowsRuntimeSystemExtensions].GetMethods() | Where-Object {
                $_.Name -eq 'AsTask' -and $_.GetParameters().Count -eq 1 -and $_.GetParameters()[0].ParameterType.Name -eq 'IAsyncOperation`1'
            })[0]
            function Await-WinRT($WinRtTask, $ResultType) {
                if ($null -eq $WinRtTask) { return $null }
                $netTask = $asTaskGeneric.MakeGenericMethod($ResultType).Invoke($null, @($WinRtTask))
                $netTask.Wait(3000) | Out-Null
                if ($netTask.IsCompleted -and -not $netTask.IsFaulted) { return $netTask.Result }
                return $null
            }
            [Windows.Media.Control.GlobalSystemMediaTransportControlsSessionManager, Windows.Media.Control, ContentType = WindowsRuntime] | Out-Null
            [Windows.Media.Control.GlobalSystemMediaTransportControlsSessionMediaProperties, Windows.Media.Control, ContentType = WindowsRuntime] | Out-Null
            [Windows.Storage.Streams.IRandomAccessStreamWithContentType, Windows.Storage.Streams, ContentType = WindowsRuntime] | Out-Null
            [Windows.Storage.Streams.DataReader, Windows.Storage.Streams, ContentType = WindowsRuntime] | Out-Null
            function Resolve-PlayerName([string]$appId) {
                if ([string]::IsNullOrWhiteSpace($appId)) { return "Windows" }
                $clean = $appId
                $bang = $clean.IndexOf('!')
                if ($bang -gt 0) { $clean = $clean.Substring(0, $bang) }
                $lower = $clean.ToLowerInvariant()
                if ($lower.Contains("spotify")) { return "Spotify" }
                if ($lower.Contains("chrome")) { return "Chrome" }
                if ($lower.Contains("msedge") -or $lower.Contains("edge")) { return "Edge" }
                if ($lower.Contains("firefox")) { return "Firefox" }
                if ($lower.Contains("brave")) { return "Brave" }
                if ($lower.Contains("opera")) { return "Opera" }
                if ($lower.Contains("vlc")) { return "VLC" }
                if ($lower.Contains("zunemusic") -or $lower.Contains("mediaplayer")) { return "Media Player" }
                if ($lower.Contains("foobar")) { return "foobar2000" }
                if ($lower.Contains("applemusic") -or $lower.Contains("itunes")) { return "Apple Music" }
                $clean = [System.IO.Path]::GetFileNameWithoutExtension($clean)
                if ($clean.Contains('.')) {
                    $parts = $clean.Split('.')
                    $clean = $parts[$parts.Length - 1]
                }
                if ([string]::IsNullOrWhiteSpace($clean)) { return "Windows" }
                return $clean
            }
            function Read-ThumbnailBase64($thumbRef) {
                if ($null -eq $thumbRef) { return "" }
                try {
                    $stream = Await-WinRT ($thumbRef.OpenReadAsync()) ([Windows.Storage.Streams.IRandomAccessStreamWithContentType])
                    if ($null -eq $stream -or $stream.Size -le 0 -or $stream.Size -gt 8388608) { return "" }
                    $size = [uint32]$stream.Size
                    $reader = [Windows.Storage.Streams.DataReader]::new($stream.GetInputStreamAt(0))
                    $loaded = Await-WinRT ($reader.LoadAsync($size)) ([uint32])
                    if ($null -eq $loaded -or $loaded -le 0) { $reader.Dispose(); $stream.Dispose(); return "" }
                    $bytes = New-Object byte[] $loaded
                    $reader.ReadBytes($bytes)
                    $reader.Dispose(); $stream.Dispose()
                    $msIn = New-Object System.IO.MemoryStream(,$bytes)
                    $img = [System.Drawing.Image]::FromStream($msIn)
                    $side = [Math]::Min($img.Width, $img.Height)
                    $bmp = New-Object System.Drawing.Bitmap(128, 128)
                    $g = [System.Drawing.Graphics]::FromImage($bmp)
                    $g.InterpolationMode = [System.Drawing.Drawing2D.InterpolationMode]::HighQualityBicubic
                    $g.DrawImage($img, (New-Object System.Drawing.Rectangle(0, 0, 128, 128)), (New-Object System.Drawing.Rectangle([int](($img.Width - $side) / 2), [int](($img.Height - $side) / 2), $side, $side)), [System.Drawing.GraphicsUnit]::Pixel)
                    $g.Dispose(); $img.Dispose(); $msIn.Dispose()
                    $msOut = New-Object System.IO.MemoryStream
                    $bmp.Save($msOut, [System.Drawing.Imaging.ImageFormat]::Jpeg)
                    $bmp.Dispose()
                    $b64 = [Convert]::ToBase64String($msOut.ToArray())
                    $msOut.Dispose()
                    return $b64
                } catch { return "" }
            }
            $manager = Await-WinRT ([Windows.Media.Control.GlobalSystemMediaTransportControlsSessionManager]::RequestAsync()) ([Windows.Media.Control.GlobalSystemMediaTransportControlsSessionManager])
            if ($null -eq $manager) { [Console]::Out.WriteLine("MEDIA_UNAVAILABLE"); [Console]::Out.Flush(); exit 2 }
            $cmdQueue = New-Object 'System.Collections.Concurrent.ConcurrentQueue[string]'
            $stdinTask = [System.Threading.Tasks.Task]::Run([Action]{
                try {
                    while ($true) {
                        $line = [Console]::In.ReadLine()
                        if ($null -eq $line) { $cmdQueue.Enqueue("QUIT"); break }
                        $cmdQueue.Enqueue($line.Trim())
                    }
                } catch { $cmdQueue.Enqueue("QUIT") }
            })
            [Console]::Out.WriteLine("READY"); [Console]::Out.Flush()
            $lastSig = ""; $lastArtTrackKey = ""; $cachedArtB64 = ""; $lastSentArtKey = ""; $lastPosMs = -1L; $lastPollTicks = 0L
            $forceEmit = $true; $nextPollAt = [DateTime]::UtcNow
            function Pick-Session($mgr) {
                $current = $mgr.GetCurrentSession()
                if ($null -ne $current) {
                    $pb = $current.GetPlaybackInfo()
                    if ($null -ne $pb -and $pb.PlaybackStatus -eq [Windows.Media.Control.GlobalSystemMediaTransportControlsSessionPlaybackStatus]::Playing) { return $current }
                }
                $sessions = $mgr.GetSessions()
                $fallback = $current
                if ($null -ne $sessions) {
                    foreach ($s in $sessions) {
                        $pb = $s.GetPlaybackInfo()
                        if ($null -ne $pb) {
                            if ($pb.PlaybackStatus -eq [Windows.Media.Control.GlobalSystemMediaTransportControlsSessionPlaybackStatus]::Playing) { return $s }
                            if ($null -eq $fallback -and $pb.PlaybackStatus -eq [Windows.Media.Control.GlobalSystemMediaTransportControlsSessionPlaybackStatus]::Paused) { $fallback = $s }
                        }
                    }
                }
                return $fallback
            }
            function Emit-State([bool]$force) {
                $session = Pick-Session $manager
                if ($null -eq $session) {
                    if ($script:lastSig -ne "INACTIVE" -or $force) {
                        $script:lastSig = "INACTIVE"; $script:lastSentArtKey = ""; $script:lastPosMs = -1L
                        $obj = [ordered]@{ active=$false; playing=$false; title=""; artist=""; album=""; player=""; durationMs=0; positionMs=0; artKeep=$false; artB64="" }
                        [Console]::Out.WriteLine("MEDIA_JSON:" + ($obj | ConvertTo-Json -Compress)); [Console]::Out.Flush()
                    }
                    return
                }
                $pb = $session.GetPlaybackInfo()
                $status = if ($null -ne $pb) { $pb.PlaybackStatus } else { $null }
                $playing = ($status -eq [Windows.Media.Control.GlobalSystemMediaTransportControlsSessionPlaybackStatus]::Playing)
                $paused = ($status -eq [Windows.Media.Control.GlobalSystemMediaTransportControlsSessionPlaybackStatus]::Paused)
                $props = Await-WinRT ($session.TryGetMediaPropertiesAsync()) ([Windows.Media.Control.GlobalSystemMediaTransportControlsSessionMediaProperties])
                $title = if ($null -ne $props -and $null -ne $props.Title) { [string]$props.Title } else { "" }
                $artist = if ($null -ne $props -and $null -ne $props.Artist) { [string]$props.Artist } else { "" }
                $album = if ($null -ne $props -and $null -ne $props.AlbumTitle) { [string]$props.AlbumTitle } else { "" }
                $player = Resolve-PlayerName ([string]$session.SourceAppUserModelId)
                $active = $playing -or $paused -or -not [string]::IsNullOrWhiteSpace($title)
                if (-not $active) {
                    if ($script:lastSig -ne "INACTIVE" -or $force) {
                        $script:lastSig = "INACTIVE"; $script:lastSentArtKey = ""; $script:lastPosMs = -1L
                        $obj = [ordered]@{ active=$false; playing=$false; title=""; artist=""; album=""; player=""; durationMs=0; positionMs=0; artKeep=$false; artB64="" }
                        [Console]::Out.WriteLine("MEDIA_JSON:" + ($obj | ConvertTo-Json -Compress)); [Console]::Out.Flush()
                    }
                    return
                }
                $tl = $session.GetTimelineProperties()
                $durationMs = 0L; $positionMs = 0L
                if ($null -ne $tl) {
                    $durationMs = [Math]::Max(0L, [long]$tl.EndTime.TotalMilliseconds)
                    $positionMs = [Math]::Max(0L, [long]$tl.Position.TotalMilliseconds)
                    if ($playing -and $tl.LastUpdatedTime.Year -gt 2000) {
                        $elapsed = [long]([DateTimeOffset]::UtcNow - $tl.LastUpdatedTime).TotalMilliseconds
                        if ($elapsed -gt 0 -and $elapsed -lt 3600000) { $positionMs += $elapsed }
                    }
                    if ($durationMs -gt 0 -and $positionMs -gt $durationMs) { $positionMs = $durationMs }
                }
                $trackKey = "$player|$title|$artist|$album"
                if ($trackKey -ne $script:lastArtTrackKey) {
                    $script:lastArtTrackKey = $trackKey
                    $script:cachedArtB64 = if ($null -ne $props) { Read-ThumbnailBase64 $props.Thumbnail } else { "" }
                }
                $artKey = "$trackKey|" + $script:cachedArtB64.Length
                $artSame = (-not $force) -and ($artKey -eq $script:lastSentArtKey)
                $nowMs = [DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()
                $expectedPos = if ($playing -and $script:lastPosMs -ge 0) { $script:lastPosMs + [Math]::Max(0L, $nowMs - $script:lastPollTicks) } else { $script:lastPosMs }
                $sigSeek = ($script:lastPosMs -ge 0) -and ([Math]::Abs($positionMs - $expectedPos) -gt 2500L)
                $sig = "$active|$playing|$title|$artist|$album|$player|$durationMs|$artKey"
                if ($force -or $sig -ne $script:lastSig -or $sigSeek) {
                    $script:lastSig = $sig; $script:lastSentArtKey = $artKey; $script:lastPosMs = $positionMs; $script:lastPollTicks = $nowMs
                    $obj = [ordered]@{ active=$active; playing=$playing; title=$title; artist=$artist; album=$album; player=$player; durationMs=$durationMs; positionMs=$positionMs; artKeep=$artSame }
                    if (-not $artSame) { $obj["artB64"] = $script:cachedArtB64 }
                    [Console]::Out.WriteLine("MEDIA_JSON:" + ($obj | ConvertTo-Json -Compress)); [Console]::Out.Flush()
                } elseif ($playing) { $script:lastPosMs = $positionMs; $script:lastPollTicks = $nowMs }
            }
            $running = $true
            while ($running) {
                $cmd = $null
                while ($cmdQueue.TryDequeue([ref]$cmd)) {
                    if ($cmd -eq "QUIT") { $running = $false; break }
                    elseif ($cmd -eq "PUSH") { $forceEmit = $true; $nextPollAt = [DateTime]::UtcNow }
                    elseif (-not [string]::IsNullOrWhiteSpace($cmd)) {
                        $session = Pick-Session $manager
                        if ($null -ne $session) {
                            $u = $cmd.ToUpperInvariant()
                            if ($u -eq "PLAY_PAUSE") { Await-WinRT ($session.TryTogglePlayPauseAsync()) ([bool]) | Out-Null }
                            elseif ($u -eq "NEXT") { Await-WinRT ($session.TrySkipNextAsync()) ([bool]) | Out-Null }
                            elseif ($u -eq "PREVIOUS") { Await-WinRT ($session.TrySkipPreviousAsync()) ([bool]) | Out-Null }
                            elseif ($u.StartsWith("SEEK:")) {
                                $ms = 0L
                                if ([long]::TryParse($u.Substring(5).Trim(), [ref]$ms)) {
                                    Await-WinRT ($session.TryChangePlaybackPositionAsync([Math]::Max(0L, $ms) * 10000L)) ([bool]) | Out-Null
                                }
                            }
                            $forceEmit = $true; $nextPollAt = [DateTime]::UtcNow.AddMilliseconds(220)
                        }
                    }
                }
                if (-not $running) { break }
                if ([DateTime]::UtcNow -ge $nextPollAt) {
                    try { Emit-State $forceEmit } catch {}
                    $forceEmit = $false; $nextPollAt = [DateTime]::UtcNow.AddMilliseconds(1600)
                }
                Start-Sleep -Milliseconds 100
            }
            """;

    private void pollSafely() {
        try {
            if (!isConnectedSupplier.getAsBoolean()) {
                lastSentSignature = "";
                lastSentArtKey = "";
                return;
            }
            queryAndEmitIfNeeded();
        } catch (Exception ignored) {
        }
    }

    private void queryAndEmitIfNeeded() {
        List<String> players = listMprisPlayers();
        if (players.isEmpty()) {
            activeBusName = "";
            activeTrackId = "";
            emitInactiveIfNeeded();
            return;
        }

        String chosenBus = "";
        String chosenStatus = "";
        for (String bus : players) {
            String status = readPlaybackStatus(bus);
            if ("Playing".equalsIgnoreCase(status)) {
                chosenBus = bus;
                chosenStatus = "Playing";
                break;
            }
            if (chosenBus.isEmpty() && "Paused".equalsIgnoreCase(status)) {
                chosenBus = bus;
                chosenStatus = "Paused";
            }
        }
        if (chosenBus.isEmpty()) {
            activeBusName = "";
            activeTrackId = "";
            emitInactiveIfNeeded();
            return;
        }
        activeBusName = chosenBus;

        String metaRaw = runGdbus(
                "gdbus", "call", "--session",
                "--dest", chosenBus,
                "--object-path", "/org/mpris/MediaPlayer2",
                "--method", "org.freedesktop.DBus.Properties.Get",
                "org.mpris.MediaPlayer2.Player", "Metadata"
        );
        String title = extractMetadataString(metaRaw, "xesam:title");
        String artist = extractMetadataArtist(metaRaw);
        String album = extractMetadataString(metaRaw, "xesam:album");
        String artUrl = extractMetadataString(metaRaw, "mpris:artUrl");
        activeTrackId = extractTrackId(metaRaw);
        long durationMs = extractMetadataInt64(metaRaw, "mpris:length") / 1000L;
        if (durationMs < 0) {
            durationMs = 0;
        }
        long positionMs = readPositionMs(chosenBus);
        if (durationMs > 0 && positionMs > durationMs) {
            positionMs = durationMs;
        }

        String identityRaw = runGdbus(
                "gdbus", "call", "--session",
                "--dest", chosenBus,
                "--object-path", "/org/mpris/MediaPlayer2",
                "--method", "org.freedesktop.DBus.Properties.Get",
                "org.mpris.MediaPlayer2", "Identity"
        );
        String player = extractFirstGVariantString(identityRaw, 0);
        if (player.isEmpty()) {
            player = chosenBus.replace("org.mpris.MediaPlayer2.", "");
            int dot = player.indexOf('.');
            if (dot > 0) {
                player = player.substring(0, dot);
            }
        }

        boolean playing = "Playing".equalsIgnoreCase(chosenStatus);
        boolean active = playing || "Paused".equalsIgnoreCase(chosenStatus) || !title.isEmpty();

        String artB64 = resolveArtBase64(artUrl);
        String artKey = artUrl + "|" + artB64.length();
        boolean artSame = artKey.equals(lastSentArtKey);

        long now = System.currentTimeMillis();
        long expectedPos = playing && lastPositionSentMs >= 0
                ? lastPositionSentMs + Math.max(0L, now - lastPollTimeMs)
                : lastPositionSentMs;
        boolean significantSeek = Math.abs(positionMs - expectedPos) > 2500L;

        String sig = active + "|" + playing + "|" + title + "|" + artist + "|" + album + "|" + player + "|" + durationMs + "|" + artKey;
        if (!sig.equals(lastSentSignature) || significantSeek) {
            lastSentSignature = sig;
            lastSentArtKey = artKey;
            lastPositionSentMs = positionMs;
            lastPollTimeMs = now;
            String json = buildJson(active, playing, title, artist, album, player, durationMs, positionMs, artSame ? null : artB64, artSame);
            onMediaStateJson.accept(json);
        } else if (playing) {
            lastPositionSentMs = positionMs;
            lastPollTimeMs = now;
        }
    }

    private void emitInactiveIfNeeded() {
        String sig = "INACTIVE";
        if (!sig.equals(lastSentSignature)) {
            lastSentSignature = sig;
            lastSentArtKey = "";
            lastPositionSentMs = -1L;
            onMediaStateJson.accept(buildJson(false, false, "", "", "", "", 0L, 0L, "", false));
        }
    }

    private String resolveArtBase64(String artUrl) {
        if (artUrl == null || artUrl.isBlank()) {
            cachedArtUrl = "";
            cachedArtB64 = "";
            return "";
        }
        if (artUrl.equals(cachedArtUrl)) {
            return cachedArtB64;
        }
        try {
            BufferedImage img = null;
            if (artUrl.startsWith("file://")) {
                Path p = Path.of(URI.create(artUrl));
                if (Files.isRegularFile(p)) {
                    img = ImageIO.read(p.toFile());
                }
            } else if (artUrl.startsWith("http://") || artUrl.startsWith("https://")) {
                URLConnection conn = URI.create(artUrl).toURL().openConnection();
                conn.setConnectTimeout(1500);
                conn.setReadTimeout(2000);
                try (InputStream in = conn.getInputStream()) {
                    img = ImageIO.read(in);
                }
            }
            if (img != null) {
                cachedArtUrl = artUrl;
                cachedArtB64 = encodeThumbnailJpegBase64(img, 128);
                return cachedArtB64;
            }
        } catch (Exception ignored) {
        }
        cachedArtUrl = artUrl;
        cachedArtB64 = "";
        return "";
    }

    private static String encodeThumbnailJpegBase64(BufferedImage src, int targetSize) throws Exception {
        int sw = src.getWidth();
        int sh = src.getHeight();
        int side = Math.min(sw, sh);
        int sx = (sw - side) / 2;
        int sy = (sh - side) / 2;

        BufferedImage out = new BufferedImage(targetSize, targetSize, BufferedImage.TYPE_INT_RGB);
        Graphics2D g2 = out.createGraphics();
        g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g2.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        g2.drawImage(src, 0, 0, targetSize, targetSize, sx, sy, sx + side, sy + side, null);
        g2.dispose();

        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        Iterator<ImageWriter> writers = ImageIO.getImageWritersByFormatName("jpg");
        if (writers.hasNext()) {
            ImageWriter writer = writers.next();
            try (ImageOutputStream ios = ImageIO.createImageOutputStream(baos)) {
                writer.setOutput(ios);
                ImageWriteParam param = writer.getDefaultWriteParam();
                if (param.canWriteCompressed()) {
                    param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
                    param.setCompressionQuality(0.76f);
                }
                writer.write(null, new IIOImage(out, null, null), param);
            } finally {
                writer.dispose();
            }
        } else {
            ImageIO.write(out, "jpg", baos);
        }
        return Base64.getEncoder().encodeToString(baos.toByteArray());
    }

    private List<String> listMprisPlayers() {
        String out = runGdbus(
                "gdbus", "call", "--session",
                "--dest", "org.freedesktop.DBus",
                "--object-path", "/org/freedesktop/DBus",
                "--method", "org.freedesktop.DBus.ListNames"
        );
        List<String> result = new ArrayList<>();
        Matcher m = BUS_NAME_PATTERN.matcher(out);
        while (m.find()) {
            result.add(m.group(1));
        }
        return result;
    }

    private String readPlaybackStatus(String bus) {
        String out = runGdbus(
                "gdbus", "call", "--session",
                "--dest", bus,
                "--object-path", "/org/mpris/MediaPlayer2",
                "--method", "org.freedesktop.DBus.Properties.Get",
                "org.mpris.MediaPlayer2.Player", "PlaybackStatus"
        );
        return extractFirstGVariantString(out, 0);
    }

    private long readPositionMs(String bus) {
        String out = runGdbus(
                "gdbus", "call", "--session",
                "--dest", bus,
                "--object-path", "/org/mpris/MediaPlayer2",
                "--method", "org.freedesktop.DBus.Properties.Get",
                "org.mpris.MediaPlayer2.Player", "Position"
        );
        Matcher m = INT64_PATTERN.matcher(out);
        if (m.find()) {
            try {
                return Math.max(0L, Long.parseLong(m.group(1)) / 1000L);
            } catch (NumberFormatException ignored) {
            }
        }
        return 0L;
    }

    private static String extractTrackId(String raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        int idx = raw.indexOf("'mpris:trackid':");
        if (idx < 0) {
            idx = raw.indexOf("\"mpris:trackid\":");
        }
        if (idx < 0) {
            return "";
        }
        int lt = raw.indexOf('<', idx + 15);
        if (lt < 0) {
            return "";
        }
        return extractFirstGVariantString(raw, lt + 1);
    }

    private static long extractMetadataInt64(String raw, String key) {
        if (raw == null || raw.isEmpty()) {
            return 0L;
        }
        int idx = raw.indexOf("'" + key + "':");
        if (idx < 0) {
            idx = raw.indexOf("\"" + key + "\":");
        }
        if (idx < 0) {
            return 0L;
        }
        int lt = raw.indexOf('<', idx + key.length() + 2);
        int gt = (lt >= 0) ? raw.indexOf('>', lt) : -1;
        if (lt < 0 || gt < 0) {
            return 0L;
        }
        String chunk = raw.substring(lt + 1, gt);
        Matcher m = INT64_PATTERN.matcher(chunk);
        if (m.find()) {
            try {
                return Long.parseLong(m.group(1));
            } catch (NumberFormatException ignored) {
            }
        }
        // Bazi oynaticilar int64 etiketi olmadan dogrudan sayi yazar: <215000000>
        String digits = chunk.replaceAll("[^0-9]", "");
        if (!digits.isEmpty()) {
            try {
                return Long.parseLong(digits);
            } catch (NumberFormatException ignored) {
            }
        }
        return 0L;
    }

    private static String extractMetadataString(String raw, String key) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        int idx = raw.indexOf("'" + key + "':");
        if (idx < 0) {
            idx = raw.indexOf("\"" + key + "\":");
        }
        if (idx < 0) {
            return "";
        }
        int lt = raw.indexOf('<', idx + key.length() + 2);
        if (lt < 0) {
            return "";
        }
        return extractFirstGVariantString(raw, lt + 1);
    }

    private static String extractMetadataArtist(String raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        int idx = raw.indexOf("'xesam:artist':");
        if (idx < 0) {
            idx = raw.indexOf("\"xesam:artist\":");
        }
        if (idx < 0) {
            return "";
        }
        int openBracket = raw.indexOf('[', idx);
        int closeAngle = raw.indexOf('>', idx);
        if (openBracket < 0 || (closeAngle >= 0 && openBracket > closeAngle)) {
            return "";
        }
        int closeBracket = raw.indexOf(']', openBracket);
        if (closeBracket < 0) {
            return "";
        }
        String inside = raw.substring(openBracket + 1, closeBracket);
        List<String> artists = new ArrayList<>();
        int pos = 0;
        while (pos < inside.length()) {
            char c = inside.charAt(pos);
            if (c == '\'' || c == '"') {
                ParsedGVariant parsed = readQuotedString(inside, pos);
                if (!parsed.value.isBlank()) {
                    artists.add(parsed.value.trim());
                }
                pos = parsed.nextIndex;
            } else {
                pos++;
            }
        }
        return String.join(", ", artists);
    }

    private static String extractFirstGVariantString(String s, int fromIndex) {
        if (s == null || fromIndex < 0 || fromIndex >= s.length()) {
            return "";
        }
        for (int i = fromIndex; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '>' || c == ']') {
                return "";
            }
            if (c == '\'' || c == '"') {
                return readQuotedString(s, i).value.trim();
            }
        }
        return "";
    }

    private static ParsedGVariant readQuotedString(String s, int quoteStart) {
        char quote = s.charAt(quoteStart);
        StringBuilder sb = new StringBuilder();
        int i = quoteStart + 1;
        while (i < s.length()) {
            char c = s.charAt(i);
            if (c == '\\' && i + 1 < s.length()) {
                char next = s.charAt(++i);
                switch (next) {
                    case 'n' -> sb.append('\n');
                    case 'r' -> sb.append('\r');
                    case 't' -> sb.append('\t');
                    default -> sb.append(next);
                }
            } else if (c == quote) {
                return new ParsedGVariant(sb.toString(), i + 1);
            } else {
                sb.append(c);
            }
            i++;
        }
        return new ParsedGVariant(sb.toString(), s.length());
    }

    private record ParsedGVariant(String value, int nextIndex) {
    }

    private static String runGdbus(String... cmd) {
        try {
            Process proc = new ProcessBuilder(cmd).redirectErrorStream(true).start();
            StringBuilder sb = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(proc.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    sb.append(line).append('\n');
                }
            }
            proc.waitFor(1500, TimeUnit.MILLISECONDS);
            return sb.toString();
        } catch (Exception ex) {
            return "";
        }
    }

    private static String buildJson(
            boolean active,
            boolean playing,
            String title,
            String artist,
            String album,
            String player,
            long durationMs,
            long positionMs,
            String artB64,
            boolean artKeep
    ) {
        StringBuilder sb = new StringBuilder(256);
        sb.append('{')
                .append("\"active\":").append(active).append(',')
                .append("\"playing\":").append(playing).append(',')
                .append("\"title\":\"").append(escapeJson(title)).append("\",")
                .append("\"artist\":\"").append(escapeJson(artist)).append("\",")
                .append("\"album\":\"").append(escapeJson(album)).append("\",")
                .append("\"player\":\"").append(escapeJson(player)).append("\",")
                .append("\"durationMs\":").append(Math.max(0L, durationMs)).append(',')
                .append("\"positionMs\":").append(Math.max(0L, positionMs)).append(',')
                .append("\"artKeep\":").append(artKeep);
        if (!artKeep && artB64 != null) {
            sb.append(",\"artB64\":\"").append(artB64).append('"');
        }
        sb.append('}');
        return sb.toString();
    }

    private static String escapeJson(String s) {
        if (s == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder(s.length() + 8);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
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
}
