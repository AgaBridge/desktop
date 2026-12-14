package agabridge.service;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Linux masaustundeki D-Bus (org.freedesktop.Notifications) bildirimlerini dinler
 * ve AgaBridge'in kendi gosterdigi bildirimleri haric tutarak telefona iletir.
 */
public final class DesktopNotificationMonitor {
    @FunctionalInterface
    public interface Listener {
        void onDesktopNotification(String appName, String summary, String body);
    }

    private static final long DEDUP_WINDOW_MS = 2500L;

    private final Listener listener;
    private final AtomicBoolean running = new AtomicBoolean(false);
    private volatile Process monitorProcess;
    private Thread monitorThread;

    private String lastSignature = "";
    private long lastSentMs = 0L;

    public DesktopNotificationMonitor(Listener listener) {
        this.listener = listener;
    }

    public void start() {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        if (!os.contains("linux")) {
            return;
        }
        if (!running.compareAndSet(false, true)) {
            return;
        }
        monitorThread = new Thread(this::runLoop, "agabridge-dbus-notify-monitor");
        monitorThread.setDaemon(true);
        monitorThread.start();
    }

    public void stop() {
        running.set(false);
        Process p = monitorProcess;
        monitorProcess = null;
        if (p != null) {
            p.destroyForcibly();
        }
        Thread t = monitorThread;
        if (t != null) {
            t.interrupt();
        }
    }

    private void runLoop() {
        try {
            ProcessBuilder pb = new ProcessBuilder(
                    "dbus-monitor",
                    "--session",
                    "type='method_call',interface='org.freedesktop.Notifications',member='Notify'"
            );
            pb.redirectError(ProcessBuilder.Redirect.DISCARD);
            Process proc = pb.start();
            this.monitorProcess = proc;

            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(proc.getInputStream(), StandardCharsets.UTF_8))) {
                boolean inNotify = false;
                List<String> topStrings = new ArrayList<>(4);
                StringBuilder multilineString = null;

                String line;
                while (running.get() && (line = reader.readLine()) != null) {
                    if (multilineString != null) {
                        if (line.endsWith("\"") && !isEscapedQuote(line, line.length() - 1)) {
                            multilineString.append('\n').append(line, 0, line.length() - 1);
                            topStrings.add(unescapeDbusString(multilineString.toString()));
                            multilineString = null;
                            if (topStrings.size() >= 4) {
                                dispatchIfValid(topStrings);
                                inNotify = false;
                                topStrings.clear();
                            }
                        } else {
                            multilineString.append('\n').append(line);
                        }
                        continue;
                    }

                    if (line.startsWith("method call") && line.contains("member=Notify")) {
                        if (inNotify && topStrings.size() >= 3) {
                            dispatchIfValid(topStrings);
                        }
                        inNotify = true;
                        topStrings.clear();
                        continue;
                    }

                    if (!inNotify) {
                        continue;
                    }

                    // Top-level arguments in dbus-monitor output are indented by 3 spaces ("   string ...")
                    if (line.startsWith("   array [") || line.startsWith("method return") || line.startsWith("signal ")) {
                        if (topStrings.size() >= 3) {
                            dispatchIfValid(topStrings);
                        }
                        inNotify = false;
                        topStrings.clear();
                        continue;
                    }

                    if (line.startsWith("   string \"")) {
                        String rest = line.substring("   string \"".length());
                        if (rest.endsWith("\"") && !isEscapedQuote(rest, rest.length() - 1)) {
                            topStrings.add(unescapeDbusString(rest.substring(0, rest.length() - 1)));
                            if (topStrings.size() >= 4) {
                                dispatchIfValid(topStrings);
                                inNotify = false;
                                topStrings.clear();
                            }
                        } else {
                            multilineString = new StringBuilder(rest);
                        }
                    }
                }
            }
        } catch (Exception ignored) {
            // dbus-monitor yoksa veya session bus erisilemezse sessizce devre disi kalir
        } finally {
            Process p = monitorProcess;
            monitorProcess = null;
            if (p != null) {
                p.destroyForcibly();
            }
        }
    }

    private void dispatchIfValid(List<String> topStrings) {
        if (listener == null || topStrings.size() < 3) {
            return;
        }
        String appName = topStrings.get(0).trim();
        // index 1 is app_icon
        String summary = topStrings.get(2).trim();
        String body = topStrings.size() >= 4 ? topStrings.get(3).trim() : "";

        // Sonsuz dongu korumasi: AgaBridge'in kendi gosterdigi bildirimleri geri yollama
        if (appName.equalsIgnoreCase("AgaBridge") || summary.startsWith("Gelen Arama") && appName.isEmpty()) {
            return;
        }
        if (summary.isEmpty() && body.isEmpty()) {
            return;
        }

        // HTML etiketlerini (notify-send / KDE zengin metin) hafifce temizle
        body = stripBasicHtml(body);

        long now = System.currentTimeMillis();
        String sig = appName + "|" + summary + "|" + body;
        if (sig.equals(lastSignature) && (now - lastSentMs) < DEDUP_WINDOW_MS) {
            return;
        }
        lastSignature = sig;
        lastSentMs = now;

        listener.onDesktopNotification(appName, summary, body);
    }

    private static boolean isEscapedQuote(String s, int quoteIdx) {
        int backslashes = 0;
        for (int i = quoteIdx - 1; i >= 0 && s.charAt(i) == '\\'; i--) {
            backslashes++;
        }
        return (backslashes % 2) == 1;
    }

    private static String unescapeDbusString(String s) {
        return s.replace("\\\"", "\"").replace("\\\\", "\\");
    }

    private static String stripBasicHtml(String text) {
        if (text == null || text.indexOf('<') < 0) {
            return text == null ? "" : text;
        }
        return text.replaceAll("<[^>]+>", "").trim();
    }
}
