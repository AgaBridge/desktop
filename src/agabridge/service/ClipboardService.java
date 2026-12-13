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
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * Sistem panosunu okuma/yazma, kalici gecmis yonetimi ve arka plan pano takibi servisi.
 * Wayland ortaminda pencere odagi olmadan okuyabilmek icin once wl-paste/wl-copy kullanir.
 */
public class ClipboardService {
    private static final int MAX_CLIPBOARD_BYTES = 256 * 1024;

    private final ClipboardHistoryStore historyStore;
    private final List<ClipboardItem> history = new ArrayList<>();
    private final List<Runnable> historyListeners = new CopyOnWriteArrayList<>();
    private final List<Consumer<ClipboardItem>> desktopCopyListeners = new CopyOnWriteArrayList<>();

    private final String wlPastePath;
    private final String wlCopyPath;
    private final boolean waylandSession;

    private int maxHistoryItems = 100;
    private volatile String lastObservedSystemText = null;
    private volatile String lastSelfWrittenText = null;
    private ScheduledExecutorService monitorExecutor;

    public ClipboardService() {
        this(new ClipboardHistoryStore());
    }

    public ClipboardService(ClipboardHistoryStore historyStore) {
        this.historyStore = historyStore;
        this.waylandSession = System.getenv("WAYLAND_DISPLAY") != null && !System.getenv("WAYLAND_DISPLAY").isBlank();
        this.wlPastePath = findExecutable("/usr/bin/wl-paste", "/bin/wl-paste");
        this.wlCopyPath = findExecutable("/usr/bin/wl-copy", "/bin/wl-copy");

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
        if (waylandSession && wlPastePath != null) {
            Optional<String> wlResult = readWaylandText();
            if (wlResult.isPresent()) {
                return wlResult;
            }
        }
        return readAwtClipboardText();
    }

    public void writeSystemText(String text) {
        lastSelfWrittenText = text;
        lastObservedSystemText = text;
        if (waylandSession && wlCopyPath != null && writeWaylandText(text)) {
            return;
        }
        if (!GraphicsEnvironment.isHeadless()) {
            Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(text), null);
        }
    }

    public synchronized void setAutoMonitoring(boolean enabled) {
        if (enabled && monitorExecutor == null) {
            try {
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
        try {
            Transferable transferable = Toolkit.getDefaultToolkit().getSystemClipboard().getContents(null);
            if (transferable != null && transferable.isDataFlavorSupported(DataFlavor.stringFlavor)) {
                Object data = transferable.getTransferData(DataFlavor.stringFlavor);
                if (data instanceof String text) {
                    return Optional.of(text);
                }
            }
        } catch (Exception ignored) {
        }
        return Optional.empty();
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
            return proc.waitFor(2, TimeUnit.SECONDS) && proc.exitValue() == 0;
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
        try (InputStream in = proc.getInputStream()) {
            byte[] buf = new byte[4096];
            int total = 0;
            int read;
            while ((read = in.read(buf)) != -1) {
                if (total + read > MAX_CLIPBOARD_BYTES) {
                    proc.destroyForcibly();
                    return null;
                }
                baos.write(buf, 0, read);
                total += read;
            }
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
}
