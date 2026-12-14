package agabridge.service;

import agabridge.model.ClipboardItem;
import agabridge.model.ClipboardItem.Source;
import java.awt.GraphicsEnvironment;
import java.awt.Toolkit;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.StringSelection;
import java.awt.datatransfer.Transferable;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.ProcessBuilder.Redirect;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * Sistem panosunu okuma/yazma, kalici gecmis yonetimi ve arka plan pano takibi servisi.
 * Linux Wayland ortaminda wl-paste/wl-copy, Windows ortaminda kilitsiz sira takibiyle dogrudan Win32
 * (user32/kernel32) API, diger ortamlarda ise yeniden denemeli AWT pano erisimi kullanir.
 */
public class ClipboardService {
    private static final int MAX_CLIPBOARD_BYTES = 256 * 1024;
    private static final ScheduledExecutorService PROCESS_TIMEOUT_SCHEDULER =
            Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "agabridge-clip-proc-timeout");
                t.setDaemon(true);
                return t;
            });

    private final ClipboardHistoryStore historyStore;
    private final List<ClipboardItem> history = new ArrayList<>();
    private final List<Runnable> historyListeners = new CopyOnWriteArrayList<>();
    private final List<Consumer<ClipboardItem>> desktopCopyListeners = new CopyOnWriteArrayList<>();

    private final String wlPastePath;
    private final String wlCopyPath;
    private final boolean waylandSession;
    private final WindowsClipboardBackend windowsClipboard;

    private int maxHistoryItems = 100;
    private volatile String lastObservedSystemText = null;
    private volatile String lastSelfWrittenText = null;
    private volatile int lastWinSequenceNumber = -1;
    private ScheduledExecutorService monitorExecutor;

    public ClipboardService() {
        this(new ClipboardHistoryStore());
    }

    public ClipboardService(ClipboardHistoryStore historyStore) {
        this.historyStore = historyStore;
        boolean win = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
        this.waylandSession = !win && System.getenv("WAYLAND_DISPLAY") != null && !System.getenv("WAYLAND_DISPLAY").isBlank();
        this.wlPastePath = win ? null : findExecutable("/usr/bin/wl-paste", "/bin/wl-paste");
        this.wlCopyPath = win ? null : findExecutable("/usr/bin/wl-copy", "/bin/wl-copy");
        this.windowsClipboard = win ? WindowsClipboardBackend.tryCreate() : null;

        history.addAll(historyStore.load());
        history.sort(Comparator.comparingLong(ClipboardItem::epochMs).reversed());
    }

    public synchronized void setMaxHistoryItems(int maxHistoryItems) {
        this.maxHistoryItems = Math.max(1, maxHistoryItems);
        if (trimHistory()) {
            historyStore.save(history);
            notifyHistoryChanged();
        }
    }

    public synchronized List<ClipboardItem> getHistorySnapshot() {
        return Collections.unmodifiableList(new ArrayList<>(history));
    }

    public synchronized ClipboardItem addItem(String content, Source source, long epochMs, boolean synced) {
        if (content == null || content.isBlank()) {
            return null;
        }
        if (!history.isEmpty() && history.get(0).content().equals(content) && history.get(0).source() == source) {
            return history.get(0);
        }
        ClipboardItem item = new ClipboardItem(content, source, epochMs, synced);
        history.add(item);
        history.sort(Comparator.comparingLong(ClipboardItem::epochMs).reversed());
        trimHistory();
        historyStore.save(history);
        notifyHistoryChanged();
        return item;
    }

    public synchronized List<ClipboardItem> getUnsyncedDesktopItemsChronological() {
        List<ClipboardItem> pending = new ArrayList<>();
        for (ClipboardItem item : history) {
            if (item.source() == Source.DESKTOP && !item.synced()) {
                pending.add(item);
            }
        }
        pending.sort(Comparator.comparingLong(ClipboardItem::epochMs));
        return pending;
    }

    public synchronized void markDesktopItemsSynced() {
        boolean changed = false;
        for (int i = 0; i < history.size(); i++) {
            ClipboardItem item = history.get(i);
            if (item.source() == Source.DESKTOP && !item.synced()) {
                history.set(i, item.withSynced(true));
                changed = true;
            }
        }
        if (changed) {
            historyStore.save(history);
            notifyHistoryChanged();
        }
    }

    public synchronized void markItemSynced(ClipboardItem target) {
        for (int i = 0; i < history.size(); i++) {
            ClipboardItem item = history.get(i);
            if (item.epochMs() == target.epochMs() && item.content().equals(target.content()) && !item.synced()) {
                history.set(i, item.withSynced(true));
                historyStore.save(history);
                notifyHistoryChanged();
                return;
            }
        }
    }

    public synchronized boolean deleteAt(int index) {
        if (index < 0 || index >= history.size()) {
            return false;
        }
        history.remove(index);
        historyStore.save(history);
        notifyHistoryChanged();
        return true;
    }

    public synchronized void clear() {
        history.clear();
        historyStore.save(history);
        notifyHistoryChanged();
    }

    public Optional<String> readSystemText() {
        if (windowsClipboard != null) {
            Optional<String> winResult = windowsClipboard.readText();
            if (winResult.isPresent()) {
                return winResult;
            }
        }
        if (waylandSession && wlPastePath != null) {
            Optional<String> wlResult = readWaylandText();
            if (wlResult.isPresent()) {
                return wlResult;
            }
        }
        return readAwtClipboardText();
    }

    public void writeSystemText(String text) {
        if (text == null) {
            return;
        }
        lastSelfWrittenText = text;
        lastObservedSystemText = text;
        if (windowsClipboard != null && windowsClipboard.writeText(text)) {
            int seq = windowsClipboard.getSequenceNumber();
            if (seq != 0) {
                lastWinSequenceNumber = seq;
            }
            return;
        }
        if (waylandSession && wlCopyPath != null && writeWaylandText(text)) {
            return;
        }
        writeAwtClipboardText(text);
        if (windowsClipboard != null) {
            int seq = windowsClipboard.getSequenceNumber();
            if (seq != 0) {
                lastWinSequenceNumber = seq;
            }
        }
    }

    public synchronized void setAutoMonitoring(boolean enabled) {
        if (enabled && monitorExecutor == null) {
            try {
                if (windowsClipboard != null) {
                    lastWinSequenceNumber = windowsClipboard.getSequenceNumber();
                }
                lastObservedSystemText = readSystemText().orElse(null);
            } catch (Exception ignored) {
                lastObservedSystemText = null;
            }
            monitorExecutor = Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "agabridge-clipboard-monitor");
                t.setDaemon(true);
                return t;
            });
            monitorExecutor.scheduleAtFixedRate(this::pollSystemClipboard, 600, 600, TimeUnit.MILLISECONDS);
        } else if (!enabled && monitorExecutor != null) {
            monitorExecutor.shutdownNow();
            monitorExecutor = null;
        }
    }

    public void shutdown() {
        setAutoMonitoring(false);
    }

    public void addHistoryListener(Runnable listener) {
        historyListeners.add(listener);
    }

    public void addDesktopCopyListener(Consumer<ClipboardItem> listener) {
        desktopCopyListeners.add(listener);
    }

    private void pollSystemClipboard() {
        try {
            if (windowsClipboard != null) {
                int seq = windowsClipboard.getSequenceNumber();
                if (seq != 0 && seq == lastWinSequenceNumber) {
                    return;
                }
                lastWinSequenceNumber = seq;
            }
            Optional<String> current = readSystemText();
            if (current.isEmpty()) {
                return;
            }
            String text = current.get();
            if (text.isBlank() || text.equals(lastObservedSystemText)) {
                return;
            }
            lastObservedSystemText = text;
            if (text.equals(lastSelfWrittenText)) {
                return;
            }
            ClipboardItem item = addItem(text, Source.DESKTOP, System.currentTimeMillis(), false);
            if (item != null) {
                for (Consumer<ClipboardItem> listener : desktopCopyListeners) {
                    listener.accept(item);
                }
            }
        } catch (Exception ignored) {
        }
    }

    private Optional<String> readAwtClipboardText() {
        if (GraphicsEnvironment.isHeadless()) {
            return Optional.empty();
        }
        for (int attempt = 0; attempt < 3; attempt++) {
            try {
                Transferable transferable = Toolkit.getDefaultToolkit().getSystemClipboard().getContents(null);
                if (transferable != null && transferable.isDataFlavorSupported(DataFlavor.stringFlavor)) {
                    Object data = transferable.getTransferData(DataFlavor.stringFlavor);
                    if (data instanceof String text) {
                        return Optional.of(text);
                    }
                }
                return Optional.empty();
            } catch (IllegalStateException busy) {
                sleepQuietly(35L);
            } catch (Exception ignored) {
                return Optional.empty();
            }
        }
        return Optional.empty();
    }

    private void writeAwtClipboardText(String text) {
        if (GraphicsEnvironment.isHeadless()) {
            return;
        }
        StringSelection selection = new StringSelection(text);
        for (int attempt = 0; attempt < 4; attempt++) {
            try {
                Toolkit.getDefaultToolkit().getSystemClipboard().setContents(selection, null);
                return;
            } catch (IllegalStateException busy) {
                sleepQuietly(40L);
            } catch (Exception ignored) {
                return;
            }
        }
    }

    private Optional<String> readWaylandText() {
        try {
            Process typesProc = new ProcessBuilder(wlPastePath, "--list-types")
                    .redirectError(Redirect.DISCARD)
                    .start();
            String typesOut = readProcessOutput(typesProc, 900);
            if (typesProc.exitValue() != 0 || typesOut == null) {
                return Optional.empty();
            }

            String mimeType = pickTextMimeType(typesOut);
            if (mimeType == null) {
                return Optional.empty();
            }

            Process pasteProc = new ProcessBuilder(wlPastePath, "--no-newline", "--type", mimeType)
                    .redirectError(Redirect.DISCARD)
                    .start();
            String text = readProcessOutput(pasteProc, 1200);
            if (pasteProc.exitValue() == 0 && text != null) {
                return Optional.of(text);
            }
        } catch (Exception ignored) {
        }
        return Optional.empty();
    }

    private boolean writeWaylandText(String text) {
        try {
            Process proc = new ProcessBuilder(wlCopyPath, "--type", "text/plain;charset=utf-8")
                    .redirectOutput(Redirect.DISCARD)
                    .redirectError(Redirect.DISCARD)
                    .start();
            try (OutputStream out = proc.getOutputStream()) {
                out.write(text.getBytes(StandardCharsets.UTF_8));
                out.flush();
            }
            if (!proc.waitFor(2, TimeUnit.SECONDS)) {
                proc.destroyForcibly();
                return false;
            }
            return proc.exitValue() == 0;
        } catch (Exception ex) {
            return false;
        }
    }

    private static String pickTextMimeType(String typesList) {
        String[] lines = typesList.split("\\R");
        for (String line : lines) {
            String trimmed = line.trim();
            if ("text/plain;charset=utf-8".equalsIgnoreCase(trimmed)) {
                return trimmed;
            }
        }
        for (String line : lines) {
            String trimmed = line.trim();
            if ("text/plain".equalsIgnoreCase(trimmed) || "UTF8_STRING".equals(trimmed) || "STRING".equals(trimmed)) {
                return trimmed;
            }
        }
        return null;
    }

    private static String readProcessOutput(Process proc, long timeoutMs) throws Exception {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        AtomicBoolean timedOut = new AtomicBoolean(false);
        ScheduledFuture<?> killer = PROCESS_TIMEOUT_SCHEDULER.schedule(() -> {
            timedOut.set(true);
            proc.destroyForcibly();
        }, timeoutMs, TimeUnit.MILLISECONDS);
        try (InputStream in = proc.getInputStream()) {
            byte[] buf = new byte[4096];
            int total = 0;
            int read;
            while ((read = in.read(buf)) != -1) {
                if (timedOut.get() || total + read > MAX_CLIPBOARD_BYTES) {
                    proc.destroyForcibly();
                    return null;
                }
                baos.write(buf, 0, read);
                total += read;
            }
        } finally {
            killer.cancel(false);
        }
        if (timedOut.get()) {
            return null;
        }
        if (!proc.waitFor(timeoutMs, TimeUnit.MILLISECONDS)) {
            proc.destroyForcibly();
            return null;
        }
        return baos.toString(StandardCharsets.UTF_8);
    }

    private static String findExecutable(String... candidates) {
        for (String path : candidates) {
            if (Files.isExecutable(Path.of(path))) {
                return path;
            }
        }
        return null;
    }

    private static void sleepQuietly(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }

    private boolean trimHistory() {
        boolean removed = false;
        while (history.size() > maxHistoryItems) {
            history.remove(history.size() - 1);
            removed = true;
        }
        return removed;
    }

    private void notifyHistoryChanged() {
        for (Runnable listener : historyListeners) {
            listener.run();
        }
    }

    /**
     * Windows uzerinde dogrudan user32.dll + kernel32.dll ile hem GUI hem headless (--service) modunda
     * guvenilir pano okuma/yazma ve GetClipboardSequenceNumber ile sifir-kilit degisiklik takibi saglar.
     */
    private static final class WindowsClipboardBackend {
        private static final int CF_UNICODETEXT = 13;
        private static final int GMEM_MOVEABLE = 0x0002;
        private static final boolean IS_64_BIT = ValueLayout.ADDRESS.byteSize() == 8;

        private final MethodHandle getSeqFn;
        private final MethodHandle isFormatAvailFn;
        private final MethodHandle openClipboardFn;
        private final MethodHandle closeClipboardFn;
        private final MethodHandle emptyClipboardFn;
        private final MethodHandle getClipboardDataFn;
        private final MethodHandle setClipboardDataFn;
        private final MethodHandle globalAllocFn;
        private final MethodHandle globalSizeFn;
        private final MethodHandle globalLockFn;
        private final MethodHandle globalUnlockFn;
        private final MethodHandle globalFreeFn;

        private WindowsClipboardBackend(
                MethodHandle getSeqFn,
                MethodHandle isFormatAvailFn,
                MethodHandle openClipboardFn,
                MethodHandle closeClipboardFn,
                MethodHandle emptyClipboardFn,
                MethodHandle getClipboardDataFn,
                MethodHandle setClipboardDataFn,
                MethodHandle globalAllocFn,
                MethodHandle globalSizeFn,
                MethodHandle globalLockFn,
                MethodHandle globalUnlockFn,
                MethodHandle globalFreeFn
        ) {
            this.getSeqFn = getSeqFn;
            this.isFormatAvailFn = isFormatAvailFn;
            this.openClipboardFn = openClipboardFn;
            this.closeClipboardFn = closeClipboardFn;
            this.emptyClipboardFn = emptyClipboardFn;
            this.getClipboardDataFn = getClipboardDataFn;
            this.setClipboardDataFn = setClipboardDataFn;
            this.globalAllocFn = globalAllocFn;
            this.globalSizeFn = globalSizeFn;
            this.globalLockFn = globalLockFn;
            this.globalUnlockFn = globalUnlockFn;
            this.globalFreeFn = globalFreeFn;
        }

        static WindowsClipboardBackend tryCreate() {
            try {
                Linker linker = Linker.nativeLinker();
                SymbolLookup user32 = SymbolLookup.libraryLookup("user32.dll", Arena.global());
                SymbolLookup kernel32 = SymbolLookup.libraryLookup("kernel32.dll", Arena.global());
                ValueLayout sizeT = IS_64_BIT ? ValueLayout.JAVA_LONG : ValueLayout.JAVA_INT;

                return new WindowsClipboardBackend(
                        linker.downcallHandle(user32.find("GetClipboardSequenceNumber").orElseThrow(),
                                FunctionDescriptor.of(ValueLayout.JAVA_INT)),
                        linker.downcallHandle(user32.find("IsClipboardFormatAvailable").orElseThrow(),
                                FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_INT)),
                        linker.downcallHandle(user32.find("OpenClipboard").orElseThrow(),
                                FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS)),
                        linker.downcallHandle(user32.find("CloseClipboard").orElseThrow(),
                                FunctionDescriptor.of(ValueLayout.JAVA_INT)),
                        linker.downcallHandle(user32.find("EmptyClipboard").orElseThrow(),
                                FunctionDescriptor.of(ValueLayout.JAVA_INT)),
                        linker.downcallHandle(user32.find("GetClipboardData").orElseThrow(),
                                FunctionDescriptor.of(ValueLayout.ADDRESS, ValueLayout.JAVA_INT)),
                        linker.downcallHandle(user32.find("SetClipboardData").orElseThrow(),
                                FunctionDescriptor.of(ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.ADDRESS)),
                        linker.downcallHandle(kernel32.find("GlobalAlloc").orElseThrow(),
                                FunctionDescriptor.of(ValueLayout.ADDRESS, ValueLayout.JAVA_INT, sizeT)),
                        linker.downcallHandle(kernel32.find("GlobalSize").orElseThrow(),
                                FunctionDescriptor.of(sizeT, ValueLayout.ADDRESS)),
                        linker.downcallHandle(kernel32.find("GlobalLock").orElseThrow(),
                                FunctionDescriptor.of(ValueLayout.ADDRESS, ValueLayout.ADDRESS)),
                        linker.downcallHandle(kernel32.find("GlobalUnlock").orElseThrow(),
                                FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS)),
                        linker.downcallHandle(kernel32.find("GlobalFree").orElseThrow(),
                                FunctionDescriptor.of(ValueLayout.ADDRESS, ValueLayout.ADDRESS))
                );
            } catch (Throwable ignored) {
                return null;
            }
        }

        int getSequenceNumber() {
            try {
                return (int) getSeqFn.invokeExact();
            } catch (Throwable ignored) {
                return 0;
            }
        }

        synchronized Optional<String> readText() {
            try {
                if ((int) isFormatAvailFn.invokeExact(CF_UNICODETEXT) == 0) {
                    return Optional.empty();
                }
                if (!openWithRetry(4, 30L)) {
                    return Optional.empty();
                }
                try {
                    MemorySegment hData = (MemorySegment) getClipboardDataFn.invokeExact(CF_UNICODETEXT);
                    if (hData == null || hData.address() == 0L) {
                        return Optional.empty();
                    }
                    long rawSize = invokeGlobalSize(hData);
                    if (rawSize <= 0 || rawSize > (long) MAX_CLIPBOARD_BYTES * 2L) {
                        return Optional.empty();
                    }
                    MemorySegment ptr = (MemorySegment) globalLockFn.invokeExact(hData);
                    if (ptr == null || ptr.address() == 0L) {
                        return Optional.empty();
                    }
                    try {
                        int maxBytes = (int) rawSize;
                        MemorySegment view = ptr.reinterpret(maxBytes);
                        int byteLen = 0;
                        while (byteLen + 1 < maxBytes) {
                            byte lo = view.get(ValueLayout.JAVA_BYTE, byteLen);
                            byte hi = view.get(ValueLayout.JAVA_BYTE, byteLen + 1);
                            if (lo == 0 && hi == 0) {
                                break;
                            }
                            byteLen += 2;
                        }
                        if (byteLen == 0) {
                            return Optional.empty();
                        }
                        byte[] bytes = new byte[byteLen];
                        MemorySegment.copy(view, ValueLayout.JAVA_BYTE, 0, bytes, 0, byteLen);
                        return Optional.of(new String(bytes, StandardCharsets.UTF_16LE));
                    } finally {
                        int ignoredUnlock = (int) globalUnlockFn.invokeExact(hData);
                    }
                } finally {
                    int ignoredClose = (int) closeClipboardFn.invokeExact();
                }
            } catch (Throwable ignored) {
                return Optional.empty();
            }
        }

        synchronized boolean writeText(String text) {
            if (text == null) {
                return false;
            }
            byte[] utf16 = (text + "\0").getBytes(StandardCharsets.UTF_16LE);
            MemorySegment hMem = MemorySegment.NULL;
            boolean transferredToOs = false;
            try {
                hMem = invokeGlobalAlloc(GMEM_MOVEABLE, utf16.length);
                if (hMem == null || hMem.address() == 0L) {
                    return false;
                }
                MemorySegment ptr = (MemorySegment) globalLockFn.invokeExact(hMem);
                if (ptr == null || ptr.address() == 0L) {
                    return false;
                }
                try {
                    MemorySegment.copy(utf16, 0, ptr.reinterpret(utf16.length), ValueLayout.JAVA_BYTE, 0, utf16.length);
                } finally {
                    int ignoredUnlock = (int) globalUnlockFn.invokeExact(hMem);
                }

                if (!openWithRetry(5, 35L)) {
                    return false;
                }
                try {
                    int ignoredEmpty = (int) emptyClipboardFn.invokeExact();
                    MemorySegment res = (MemorySegment) setClipboardDataFn.invokeExact(CF_UNICODETEXT, hMem);
                    if (res != null && res.address() != 0L) {
                        transferredToOs = true;
                        return true;
                    }
                    return false;
                } finally {
                    int ignoredClose = (int) closeClipboardFn.invokeExact();
                }
            } catch (Throwable ignored) {
                return false;
            } finally {
                if (!transferredToOs && hMem != null && hMem.address() != 0L) {
                    try {
                        MemorySegment ignoredFree = (MemorySegment) globalFreeFn.invokeExact(hMem);
                    } catch (Throwable ignored) {
                    }
                }
            }
        }

        private boolean openWithRetry(int attempts, long delayMs) throws Throwable {
            for (int i = 0; i < attempts; i++) {
                if ((int) openClipboardFn.invokeExact(MemorySegment.NULL) != 0) {
                    return true;
                }
                sleepQuietly(delayMs);
            }
            return false;
        }

        private MemorySegment invokeGlobalAlloc(int flags, long bytes) throws Throwable {
            if (IS_64_BIT) {
                return (MemorySegment) globalAllocFn.invokeExact(flags, bytes);
            }
            return (MemorySegment) globalAllocFn.invokeExact(flags, (int) bytes);
        }

        private long invokeGlobalSize(MemorySegment hMem) throws Throwable {
            if (IS_64_BIT) {
                return (long) globalSizeFn.invokeExact(hMem);
            }
            return Integer.toUnsignedLong((int) globalSizeFn.invokeExact(hMem));
        }
    }
}
