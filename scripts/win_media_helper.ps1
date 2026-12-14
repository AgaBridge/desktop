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
    if ($netTask.IsCompleted -and -not $netTask.IsFaulted) {
        return $netTask.Result
    }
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
        $loadOp = $reader.LoadAsync($size)
        $loaded = Await-WinRT $loadOp ([uint32])
        if ($null -eq $loaded -or $loaded -le 0) {
            $reader.Dispose()
            $stream.Dispose()
            return ""
        }
        $bytes = New-Object byte[] $loaded
        $reader.ReadBytes($bytes)
        $reader.Dispose()
        $stream.Dispose()

        $msIn = New-Object System.IO.MemoryStream(,$bytes)
        $img = [System.Drawing.Image]::FromStream($msIn)
        $side = [Math]::Min($img.Width, $img.Height)
        $sx = [int](($img.Width - $side) / 2)
        $sy = [int](($img.Height - $side) / 2)
        $bmp = New-Object System.Drawing.Bitmap(128, 128)
        $g = [System.Drawing.Graphics]::FromImage($bmp)
        $g.InterpolationMode = [System.Drawing.Drawing2D.InterpolationMode]::HighQualityBicubic
        $destRect = New-Object System.Drawing.Rectangle(0, 0, 128, 128)
        $srcRect = New-Object System.Drawing.Rectangle($sx, $sy, $side, $side)
        $g.DrawImage($img, $destRect, $srcRect, [System.Drawing.GraphicsUnit]::Pixel)
        $g.Dispose()
        $img.Dispose()
        $msIn.Dispose()

        $msOut = New-Object System.IO.MemoryStream
        $bmp.Save($msOut, [System.Drawing.Imaging.ImageFormat]::Jpeg)
        $bmp.Dispose()
        $b64 = [Convert]::ToBase64String($msOut.ToArray())
        $msOut.Dispose()
        return $b64
    } catch {
        return ""
    }
}

$manager = Await-WinRT ([Windows.Media.Control.GlobalSystemMediaTransportControlsSessionManager]::RequestAsync()) ([Windows.Media.Control.GlobalSystemMediaTransportControlsSessionManager])
if ($null -eq $manager) {
    [Console]::Out.WriteLine("MEDIA_UNAVAILABLE")
    [Console]::Out.Flush()
    exit 2
}

$cmdQueue = New-Object 'System.Collections.Concurrent.ConcurrentQueue[string]'
$stopFlag = [ref]$false

$stdinTask = [System.Threading.Tasks.Task]::Run([Action]{
    try {
        while ($true) {
            $line = [Console]::In.ReadLine()
            if ($null -eq $line) {
                $cmdQueue.Enqueue("QUIT")
                break
            }
            $cmdQueue.Enqueue($line.Trim())
        }
    } catch {
        $cmdQueue.Enqueue("QUIT")
    }
})

[Console]::Out.WriteLine("READY")
[Console]::Out.Flush()

$lastSig = ""
$lastArtTrackKey = ""
$cachedArtB64 = ""
$lastSentArtKey = ""
$lastPosMs = -1L
$lastPollTicks = 0L
$forceEmit = $true
$nextPollAt = [DateTime]::UtcNow

function Pick-Session($mgr) {
    $current = $mgr.GetCurrentSession()
    if ($null -ne $current) {
        $pb = $current.GetPlaybackInfo()
        if ($null -ne $pb -and $pb.PlaybackStatus -eq [Windows.Media.Control.GlobalSystemMediaTransportControlsSessionPlaybackStatus]::Playing) {
            return $current
        }
    }
    $sessions = $mgr.GetSessions()
    $fallback = $current
    if ($null -ne $sessions) {
        foreach ($s in $sessions) {
            $pb = $s.GetPlaybackInfo()
            if ($null -ne $pb) {
                if ($pb.PlaybackStatus -eq [Windows.Media.Control.GlobalSystemMediaTransportControlsSessionPlaybackStatus]::Playing) {
                    return $s
                }
                if ($null -eq $fallback -and $pb.PlaybackStatus -eq [Windows.Media.Control.GlobalSystemMediaTransportControlsSessionPlaybackStatus]::Paused) {
                    $fallback = $s
                }
            }
        }
    }
    return $fallback
}

function Emit-State([bool]$force) {
    $session = Pick-Session $manager
    if ($null -eq $session) {
        if ($script:lastSig -ne "INACTIVE" -or $force) {
            $script:lastSig = "INACTIVE"
            $script:lastSentArtKey = ""
            $script:lastPosMs = -1L
            $obj = [ordered]@{
                active = $false
                playing = $false
                title = ""
                artist = ""
                album = ""
                player = ""
                durationMs = 0
                positionMs = 0
                artKeep = $false
                artB64 = ""
            }
            [Console]::Out.WriteLine("MEDIA_JSON:" + ($obj | ConvertTo-Json -Compress))
            [Console]::Out.Flush()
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
            $script:lastSig = "INACTIVE"
            $script:lastSentArtKey = ""
            $script:lastPosMs = -1L
            $obj = [ordered]@{
                active = $false
                playing = $false
                title = ""
                artist = ""
                album = ""
                player = ""
                durationMs = 0
                positionMs = 0
                artKeep = $false
                artB64 = ""
            }
            [Console]::Out.WriteLine("MEDIA_JSON:" + ($obj | ConvertTo-Json -Compress))
            [Console]::Out.Flush()
        }
        return
    }

    $tl = $session.GetTimelineProperties()
    $durationMs = 0L
    $positionMs = 0L
    if ($null -ne $tl) {
        $durationMs = [Math]::Max(0L, [long]$tl.EndTime.TotalMilliseconds)
        $positionMs = [Math]::Max(0L, [long]$tl.Position.TotalMilliseconds)
        if ($playing -and $tl.LastUpdatedTime.Year -gt 2000) {
            $elapsed = [long]([DateTimeOffset]::UtcNow - $tl.LastUpdatedTime).TotalMilliseconds
            if ($elapsed -gt 0 -and $elapsed -lt 3600000) {
                $positionMs += $elapsed
            }
        }
        if ($durationMs -gt 0 -and $positionMs -gt $durationMs) {
            $positionMs = $durationMs
        }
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
        $script:lastSig = $sig
        $script:lastSentArtKey = $artKey
        $script:lastPosMs = $positionMs
        $script:lastPollTicks = $nowMs
        $obj = [ordered]@{
            active = $active
            playing = $playing
            title = $title
            artist = $artist
            album = $album
            player = $player
            durationMs = $durationMs
            positionMs = $positionMs
            artKeep = $artSame
        }
        if (-not $artSame) {
            $obj["artB64"] = $script:cachedArtB64
        }
        [Console]::Out.WriteLine("MEDIA_JSON:" + ($obj | ConvertTo-Json -Compress))
        [Console]::Out.Flush()
    } elseif ($playing) {
        $script:lastPosMs = $positionMs
        $script:lastPollTicks = $nowMs
    }
}

$running = $true
while ($running) {
    $cmd = $null
    while ($cmdQueue.TryDequeue([ref]$cmd)) {
        if ($cmd -eq "QUIT") {
            $running = $false
            break
        } elseif ($cmd -eq "PUSH") {
            $forceEmit = $true
            $nextPollAt = [DateTime]::UtcNow
        } elseif (-not [string]::IsNullOrWhiteSpace($cmd)) {
            $session = Pick-Session $manager
            if ($null -ne $session) {
                $upper = $cmd.ToUpperInvariant()
                if ($upper -eq "PLAY_PAUSE") {
                    Await-WinRT ($session.TryTogglePlayPauseAsync()) ([bool]) | Out-Null
                } elseif ($upper -eq "NEXT") {
                    Await-WinRT ($session.TrySkipNextAsync()) ([bool]) | Out-Null
                } elseif ($upper -eq "PREVIOUS") {
                    Await-WinRT ($session.TrySkipPreviousAsync()) ([bool]) | Out-Null
                } elseif ($upper.StartsWith("SEEK:")) {
                    $ms = 0L
                    if ([long]::TryParse($upper.Substring(5).Trim(), [ref]$ms)) {
                        $ticks = [Math]::Max(0L, $ms) * 10000L
                        Await-WinRT ($session.TryChangePlaybackPositionAsync($ticks)) ([bool]) | Out-Null
                    }
                }
                $forceEmit = $true
                $nextPollAt = [DateTime]::UtcNow.AddMilliseconds(220)
            }
        }
    }
    if (-not $running) { break }

    if ([DateTime]::UtcNow -ge $nextPollAt) {
        try {
            Emit-State $forceEmit
        } catch {
        }
        $forceEmit = $false
        $nextPollAt = [DateTime]::UtcNow.AddMilliseconds(1600)
    }
    Start-Sleep -Milliseconds 100
}
