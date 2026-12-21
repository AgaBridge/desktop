package agabridge.service;

import agabridge.Language;

import java.awt.GraphicsEnvironment;
import java.awt.MouseInfo;
import java.awt.Point;
import java.awt.PointerInfo;
import java.awt.Robot;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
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
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/**
 * Telefondan gelen fare hareketi, tiklama ve kaydirma komutlarini masaustune uygular.
 * Linux Wayland uzerinde dogrudan /dev/uinput sanal fare cihazi kullanir, uygun degilse AWT Robot'a duser.
 */
public class RemoteMouseService {
    public enum BackendType {
        UINPUT("Linux Wayland (/dev/uinput)"),
        WINDOWS_SENDINPUT("Windows SendInput (user32.dll)"),
        ROBOT("Java AWT Robot"),
        UNAVAILABLE(Language.text("Kullanılamıyor", "Unavailable"));

        private final String label;

        BackendType(String label) {
            this.label = label;
        }

        public String getLabel() {
            return label;
        }
    }

    public interface InputDriver {
        void open() throws Exception;

        void move(int dx, int dy);

        void buttonDown(String button);

        void buttonUp(String button);

        void click(String button);

        void scroll(int verticalSteps, int horizontalSteps);

        void typeText(String text, boolean turkishLayout);

        void pressSpecialKey(String keyName);

        void pressCombo(String modifiers, String keyName, boolean turkishLayout);

        void setKeyHold(String keyName, boolean down);

        void close();

        BackendType type();
    }

    private record KeyStrokeSpec(int keyCode, boolean shift, boolean altGr) {
    }

    private final ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "agabridge-remote-mouse");
        t.setDaemon(true);
        return t;
    });

    private volatile boolean enabled = false;
    private volatile double sensitivity = 1.5;
    private volatile int scrollSpeed = 2;
    private volatile boolean naturalScroll = false;
    private volatile boolean turkishKeyboardLayout = true;
    private volatile BackendType activeBackend = detectInitialBackend();

    private InputDriver activeDriver;
    private double remainderX = 0.0;
    private double remainderY = 0.0;
    private double scrollRemainderY = 0.0;
    private double scrollRemainderX = 0.0;

    public boolean isEnabled() {
        return enabled;
    }

    public double getSensitivity() {
        return sensitivity;
    }

    public void setSensitivity(double sensitivity) {
        this.sensitivity = Math.max(0.5, Math.min(3.5, sensitivity));
    }

    public int getScrollSpeed() {
        return scrollSpeed;
    }

    public void setScrollSpeed(int scrollSpeed) {
        this.scrollSpeed = Math.max(1, Math.min(5, scrollSpeed));
    }

    public boolean isNaturalScroll() {
        return naturalScroll;
    }

    public void setNaturalScroll(boolean naturalScroll) {
        this.naturalScroll = naturalScroll;
    }

    public boolean isTurkishKeyboardLayout() {
        return turkishKeyboardLayout;
    }

    public void setTurkishKeyboardLayout(boolean turkishKeyboardLayout) {
        this.turkishKeyboardLayout = turkishKeyboardLayout;
    }

    public BackendType getActiveBackend() {
        return activeBackend;
    }

    public void setEnabled(boolean enable, Consumer<String> statusCallback) {
        this.enabled = enable;
        executor.submit(() -> {
            if (enable) {
                if (activeDriver == null) {
                    openBestDriver(statusCallback);
                }
            } else {
                closeActiveDriver();
            }
        });
    }

    public void handleMouseEvent(String payload, Consumer<String> activityCallback) {
        if (!enabled || payload == null || payload.isBlank()) {
            return;
        }
        executor.submit(() -> {
            if (!enabled) {
                return;
            }
            if (activeDriver == null) {
                openBestDriver(activityCallback);
                if (activeDriver == null) {
                    return;
                }
            }
            processPayload(payload, activityCallback);
        });
    }

    public void handleKeyEvent(String payload, Consumer<String> activityCallback) {
        handleKeyEvent(payload, false, activityCallback);
    }

    public void handleKeyEvent(String payload, boolean allowShortcutByGamepad, Consumer<String> activityCallback) {
        if (payload == null || payload.isEmpty()) {
            return;
        }
        boolean isCombo = payload.startsWith("COMBO|");
        if (!enabled && !(isCombo && allowShortcutByGamepad)) {
            return;
        }
        executor.submit(() -> {
            if (!enabled && !(isCombo && allowShortcutByGamepad)) {
                return;
            }
            if (activeDriver == null) {
                openBestDriver(activityCallback);
                if (activeDriver == null) {
                    return;
                }
            }
            processKeyPayload(payload, activityCallback);
        });
    }

    public void shutdown() {
        enabled = false;
        executor.submit(this::closeActiveDriver);
        executor.shutdown();
    }

    public static InputDriver openBestInputDriver() throws Exception {
        if (canUseUinput()) {
            try {
                InputDriver uinput = new LinuxUinputDriver();
                uinput.open();
                return uinput;
            } catch (Exception ignored) {
            }
        }
        if (isWindows()) {
            try {
                InputDriver win = new WindowsSendInputDriver();
                win.open();
                return win;
            } catch (Exception ignored) {
            }
        }
        if (!GraphicsEnvironment.isHeadless()) {
            InputDriver robot = new AwtRobotDriver();
            robot.open();
            return robot;
        }
        throw new IllegalStateException(Language.text("Kullanılabilir klavye/fare sürücüsü yok.", "No keyboard or mouse driver available."));
    }

    private void openBestDriver(Consumer<String> statusCallback) {
        if (canUseUinput()) {
            try {
                InputDriver uinput = new LinuxUinputDriver();
                uinput.open();
                activeDriver = uinput;
                activeBackend = BackendType.UINPUT;
                if (statusCallback != null) {
                    statusCallback.accept(Language.text("Sanal fare hazır (", "Virtual mouse ready (") + activeBackend.getLabel() + ")");
                }
                return;
            } catch (Exception ex) {
                if (statusCallback != null) {
                    statusCallback.accept(Language.text("/dev/uinput açılamadı, yedeğe geçiliyor: ", "Cannot open /dev/uinput. Using fallback: ") + ex.getMessage());
                }
            }
        }
        if (isWindows()) {
            try {
                InputDriver win = new WindowsSendInputDriver();
                win.open();
                activeDriver = win;
                activeBackend = BackendType.WINDOWS_SENDINPUT;
                if (statusCallback != null) {
                    statusCallback.accept(Language.text("Sanal fare hazır (", "Virtual mouse ready (") + activeBackend.getLabel() + ")");
                }
                return;
            } catch (Exception ex) {
                if (statusCallback != null) {
                    statusCallback.accept(Language.text("Windows SendInput açılamadı, Robot yedeğine geçiliyor: ", "Cannot open Windows SendInput. Trying Robot: ") + ex.getMessage());
                }
            }
        }
        if (!GraphicsEnvironment.isHeadless()) {
            try {
                InputDriver robot = new AwtRobotDriver();
                robot.open();
                activeDriver = robot;
                activeBackend = BackendType.ROBOT;
                if (statusCallback != null) {
                    statusCallback.accept(Language.text("Sanal fare hazır (", "Virtual mouse ready (") + activeBackend.getLabel() + ")");
                }
                return;
            } catch (Exception ex) {
                if (statusCallback != null) {
                    statusCallback.accept(Language.text("Fare sürücüsü başlatılamadı: ", "Cannot start mouse driver: ") + ex.getMessage());
                }
            }
        }
        activeBackend = BackendType.UNAVAILABLE;
    }

    private void closeActiveDriver() {
        remainderX = 0.0;
        remainderY = 0.0;
        scrollRemainderX = 0.0;
        scrollRemainderY = 0.0;
        if (activeDriver != null) {
            try {
                activeDriver.close();
            } catch (Exception ignored) {
            }
            activeDriver = null;
        }
    }

    private void processPayload(String payload, Consumer<String> activityCallback) {
        String[] parts = payload.split("\\|");
        if (parts.length == 0) {
            return;
        }
        String action = parts[0].trim().toUpperCase(Locale.ROOT);
        switch (action) {
            case "MOVE" -> {
                if (parts.length < 3) {
                    return;
                }
                double rawDx = parseDoubleSafe(parts[1]);
                double rawDy = parseDoubleSafe(parts[2]);
                double scaledX = rawDx * sensitivity + remainderX;
                double scaledY = rawDy * sensitivity + remainderY;
                int dx = (int) Math.round(scaledX);
                int dy = (int) Math.round(scaledY);
                remainderX = scaledX - dx;
                remainderY = scaledY - dy;
                if (dx != 0 || dy != 0) {
                    activeDriver.move(dx, dy);
                    if (activityCallback != null) {
                        activityCallback.accept(Language.text("İmleç taşınıyor (", "Moving pointer (") + dx + ", " + dy + ")");
                    }
                }
            }
            case "CLICK" -> {
                String btn = parts.length >= 2 ? parts[1].trim().toUpperCase(Locale.ROOT) : "LEFT";
                activeDriver.click(btn);
                if (activityCallback != null) {
                    activityCallback.accept(buttonLabel(btn) + Language.text(" tıklandı", " clicked"));
                }
            }
            case "DOWN" -> {
                String btn = parts.length >= 2 ? parts[1].trim().toUpperCase(Locale.ROOT) : "LEFT";
                activeDriver.buttonDown(btn);
                if (activityCallback != null) {
                    activityCallback.accept(buttonLabel(btn) + Language.text(" basılı tutuluyor", " held"));
                }
            }
            case "UP" -> {
                String btn = parts.length >= 2 ? parts[1].trim().toUpperCase(Locale.ROOT) : "LEFT";
                activeDriver.buttonUp(btn);
                if (activityCallback != null) {
                    activityCallback.accept(buttonLabel(btn) + Language.text(" bırakıldı", " released"));
                }
            }
            case "SCROLL" -> {
                if (parts.length < 2) {
                    return;
                }
                double rawDy = parseDoubleSafe(parts[1]);
                double rawDx = parts.length >= 3 ? parseDoubleSafe(parts[2]) : 0.0;
                double dir = naturalScroll ? 1.0 : -1.0;
                double factor = scrollSpeed * 0.08;
                double scaledY = rawDy * dir * factor + scrollRemainderY;
                double scaledX = rawDx * dir * factor + scrollRemainderX;
                int stepY = (int) scaledY;
                int stepX = (int) scaledX;
                scrollRemainderY = scaledY - stepY;
                scrollRemainderX = scaledX - stepX;
                if (stepY != 0 || stepX != 0) {
                    activeDriver.scroll(stepY, stepX);
                    if (activityCallback != null) {
                        activityCallback.accept(Language.text("Kaydırma (", "Scrolling (") + stepY + ")");
                    }
                }
            }
            default -> {
            }
        }
    }

    private void processKeyPayload(String payload, Consumer<String> activityCallback) {
        String[] parts = payload.split("\\|", 2);
        if (parts.length == 0) {
            return;
        }
        String action = parts[0].trim().toUpperCase(Locale.ROOT);
        switch (action) {
            case "TEXT" -> {
                if (parts.length < 2 || parts[1].isEmpty()) {
                    return;
                }
                String text = parts[1];
                activeDriver.typeText(text, turkishKeyboardLayout);
                if (activityCallback != null) {
                    String preview = text.length() > 16 ? text.substring(0, 16) + "..." : text;
                    activityCallback.accept(Language.text("Klavye yazdı: ", "Typed: ") + preview.replace("\n", "⏎"));
                }
            }
            case "KEY" -> {
                if (parts.length < 2 || parts[1].isBlank()) {
                    return;
                }
                String keyName = parts[1].trim().toUpperCase(Locale.ROOT);
                activeDriver.pressSpecialKey(keyName);
                if (activityCallback != null) {
                    activityCallback.accept(Language.text("Klavye tuşu: ", "Key: ") + keyName);
                }
            }
            case "COMBO" -> {
                String[] comboParts = payload.split("\\|", 3);
                if (comboParts.length < 3) {
                    return;
                }
                String mods = comboParts[1].trim().toUpperCase(Locale.ROOT);
                String key = comboParts[2].trim().toUpperCase(Locale.ROOT);
                if (!key.isEmpty()) {
                    activeDriver.pressCombo(mods, key, turkishKeyboardLayout);
                    if (activityCallback != null) {
                        String label = mods.isEmpty() ? key : mods + "+" + key;
                        activityCallback.accept(Language.text("Kısayol: ", "Shortcut: ") + label);
                    }
                }
            }
            default -> {
            }
        }
    }

    private static String buttonLabel(String btn) {
        return switch (btn) {
            case "RIGHT" -> Language.text("Sağ tuş", "Right button");
            case "MIDDLE" -> Language.text("Orta tuş", "Middle button");
            default -> Language.text("Sol tuş", "Left button");
        };
    }

    private static double parseDoubleSafe(String raw) {
        try {
            return Double.parseDouble(raw.trim());
        } catch (NumberFormatException ex) {
            return 0.0;
        }
    }

    private static BackendType detectInitialBackend() {
        if (canUseUinput()) {
            return BackendType.UINPUT;
        }
        if (isWindows()) {
            return BackendType.WINDOWS_SENDINPUT;
        }
        return GraphicsEnvironment.isHeadless() ? BackendType.UNAVAILABLE : BackendType.ROBOT;
    }

    private static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
    }

    private static boolean canUseUinput() {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        if (!os.contains("linux")) {
            return false;
        }
        Path uinput = Path.of("/dev/uinput");
        return Files.exists(uinput) && Files.isWritable(uinput);
    }

    /**
     * Java 25 Foreign Function & Memory API ile dogrudan /dev/uinput sanal fare surucusu.
     */
    private static final class LinuxUinputDriver implements InputDriver {
        private static final int O_WRONLY_NONBLOCK = 1 | 04000;
        private static final long UI_DEV_CREATE = 0x5501L;
        private static final long UI_DEV_DESTROY = 0x5502L;
        private static final long UI_DEV_SETUP = 0x405c5503L;
        private static final long UI_SET_EVBIT = 0x40045564L;
        private static final long UI_SET_KEYBIT = 0x40045565L;
        private static final long UI_SET_RELBIT = 0x40045566L;

        private static final short EV_SYN = 0;
        private static final short EV_KEY = 1;
        private static final short EV_REL = 2;
        private static final short SYN_REPORT = 0;
        private static final short REL_X = 0;
        private static final short REL_Y = 1;
        private static final short REL_HWHEEL = 6;
        private static final short REL_WHEEL = 8;

        private static final int BTN_LEFT = 0x110;
        private static final int BTN_RIGHT = 0x111;
        private static final int BTN_MIDDLE = 0x112;
        private static final short BUS_USB = 0x03;

        private static final int KEY_ESC = 1;
        private static final int KEY_1 = 2;
        private static final int KEY_2 = 3;
        private static final int KEY_3 = 4;
        private static final int KEY_4 = 5;
        private static final int KEY_5 = 6;
        private static final int KEY_6 = 7;
        private static final int KEY_7 = 8;
        private static final int KEY_8 = 9;
        private static final int KEY_9 = 10;
        private static final int KEY_0 = 11;
        private static final int KEY_MINUS = 12;
        private static final int KEY_EQUAL = 13;
        private static final int KEY_BACKSPACE = 14;
        private static final int KEY_TAB = 15;
        private static final int KEY_Q = 16;
        private static final int KEY_W = 17;
        private static final int KEY_E = 18;
        private static final int KEY_R = 19;
        private static final int KEY_T = 20;
        private static final int KEY_Y = 21;
        private static final int KEY_U = 22;
        private static final int KEY_I = 23;
        private static final int KEY_O = 24;
        private static final int KEY_P = 25;
        private static final int KEY_LEFTBRACE = 26;
        private static final int KEY_RIGHTBRACE = 27;
        private static final int KEY_ENTER = 28;
        private static final int KEY_LEFTCTRL = 29;
        private static final int KEY_A = 30;
        private static final int KEY_S = 31;
        private static final int KEY_D = 32;
        private static final int KEY_F = 33;
        private static final int KEY_G = 34;
        private static final int KEY_H = 35;
        private static final int KEY_J = 36;
        private static final int KEY_K = 37;
        private static final int KEY_L = 38;
        private static final int KEY_SEMICOLON = 39;
        private static final int KEY_APOSTROPHE = 40;
        private static final int KEY_GRAVE = 41;
        private static final int KEY_LEFTSHIFT = 42;
        private static final int KEY_BACKSLASH = 43;
        private static final int KEY_Z = 44;
        private static final int KEY_X = 45;
        private static final int KEY_C = 46;
        private static final int KEY_V = 47;
        private static final int KEY_B = 48;
        private static final int KEY_N = 49;
        private static final int KEY_M = 50;
        private static final int KEY_COMMA = 51;
        private static final int KEY_DOT = 52;
        private static final int KEY_SLASH = 53;
        private static final int KEY_LEFTALT = 56;
        private static final int KEY_SPACE = 57;
        private static final int KEY_F1 = 59;
        private static final int KEY_F2 = 60;
        private static final int KEY_F3 = 61;
        private static final int KEY_F4 = 62;
        private static final int KEY_F5 = 63;
        private static final int KEY_F6 = 64;
        private static final int KEY_F7 = 65;
        private static final int KEY_F8 = 66;
        private static final int KEY_F9 = 67;
        private static final int KEY_F10 = 68;
        private static final int KEY_102ND = 86;
        private static final int KEY_F11 = 87;
        private static final int KEY_F12 = 88;
        private static final int KEY_RIGHTALT = 100;
        private static final int KEY_UP = 103;
        private static final int KEY_LEFT = 105;
        private static final int KEY_RIGHT = 106;
        private static final int KEY_DOWN = 108;
        private static final int KEY_DELETE = 111;

        private static final int UINPUT_SETUP_SIZE = 92;
        private static final int INPUT_EVENT_SIZE = 24;

        private MethodHandle openFn;
        private MethodHandle ioctlNoArgFn;
        private MethodHandle ioctlIntFn;
        private MethodHandle ioctlPtrFn;
        private MethodHandle writeFn;
        private MethodHandle closeFn;

        private final Object ioLock = new Object();
        private Arena arena;
        private MemorySegment eventBuf;
        private int fd = -1;

        @Override
        public void open() throws Exception {
            synchronized (ioLock) {
                Linker linker = Linker.nativeLinker();
                SymbolLookup libc = linker.defaultLookup();

                openFn = linker.downcallHandle(
                        libc.find("open").orElseThrow(),
                        FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_INT)
                );
                ioctlNoArgFn = linker.downcallHandle(
                        libc.find("ioctl").orElseThrow(),
                        FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG),
                        Linker.Option.firstVariadicArg(2)
                );
                ioctlIntFn = linker.downcallHandle(
                        libc.find("ioctl").orElseThrow(),
                        FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT),
                        Linker.Option.firstVariadicArg(2)
                );
                ioctlPtrFn = linker.downcallHandle(
                        libc.find("ioctl").orElseThrow(),
                        FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG, ValueLayout.ADDRESS),
                        Linker.Option.firstVariadicArg(2)
                );
                writeFn = linker.downcallHandle(
                        libc.find("write").orElseThrow(),
                        FunctionDescriptor.of(ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_LONG)
                );
                closeFn = linker.downcallHandle(
                        libc.find("close").orElseThrow(),
                        FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_INT)
                );

                arena = Arena.ofShared();
                eventBuf = arena.allocate(INPUT_EVENT_SIZE, 8);
                MemorySegment devPath = arena.allocateFrom("/dev/uinput");
                try {
                    fd = (int) openFn.invokeExact(devPath, O_WRONLY_NONBLOCK);
                    if (fd < 0) {
                        throw new IllegalStateException(Language.text("/dev/uinput açılamadı (fd=", "Cannot open /dev/uinput (fd=") + fd + ")");
                    }

                    checkIoctl((int) ioctlIntFn.invokeExact(fd, UI_SET_EVBIT, (int) EV_SYN), "UI_SET_EVBIT(EV_SYN)");
                    checkIoctl((int) ioctlIntFn.invokeExact(fd, UI_SET_EVBIT, (int) EV_KEY), "UI_SET_EVBIT(EV_KEY)");
                    checkIoctl((int) ioctlIntFn.invokeExact(fd, UI_SET_EVBIT, (int) EV_REL), "UI_SET_EVBIT(EV_REL)");

                    checkIoctl((int) ioctlIntFn.invokeExact(fd, UI_SET_KEYBIT, BTN_LEFT), "UI_SET_KEYBIT(BTN_LEFT)");
                    checkIoctl((int) ioctlIntFn.invokeExact(fd, UI_SET_KEYBIT, BTN_RIGHT), "UI_SET_KEYBIT(BTN_RIGHT)");
                    checkIoctl((int) ioctlIntFn.invokeExact(fd, UI_SET_KEYBIT, BTN_MIDDLE), "UI_SET_KEYBIT(BTN_MIDDLE)");
                    for (int keyCode = 1; keyCode <= 115; keyCode++) {
                        checkIoctl((int) ioctlIntFn.invokeExact(fd, UI_SET_KEYBIT, keyCode), "UI_SET_KEYBIT(" + keyCode + ")");
                    }

                    checkIoctl((int) ioctlIntFn.invokeExact(fd, UI_SET_RELBIT, (int) REL_X), "UI_SET_RELBIT(REL_X)");
                    checkIoctl((int) ioctlIntFn.invokeExact(fd, UI_SET_RELBIT, (int) REL_Y), "UI_SET_RELBIT(REL_Y)");
                    checkIoctl((int) ioctlIntFn.invokeExact(fd, UI_SET_RELBIT, (int) REL_WHEEL), "UI_SET_RELBIT(REL_WHEEL)");
                    checkIoctl((int) ioctlIntFn.invokeExact(fd, UI_SET_RELBIT, (int) REL_HWHEEL), "UI_SET_RELBIT(REL_HWHEEL)");

                    MemorySegment setup = arena.allocate(UINPUT_SETUP_SIZE, 4);
                    setup.fill((byte) 0);
                    setup.set(ValueLayout.JAVA_SHORT, 0, BUS_USB);
                    setup.set(ValueLayout.JAVA_SHORT, 2, (short) 0x1234);
                    setup.set(ValueLayout.JAVA_SHORT, 4, (short) 0x5678);
                    setup.set(ValueLayout.JAVA_SHORT, 6, (short) 1);
                    byte[] nameBytes = "AgaBridge Virtual Input".getBytes(StandardCharsets.UTF_8);
                    MemorySegment.copy(nameBytes, 0, setup, ValueLayout.JAVA_BYTE, 8, Math.min(nameBytes.length, 79));

                    checkIoctl((int) ioctlPtrFn.invokeExact(fd, UI_DEV_SETUP, setup), "UI_DEV_SETUP");
                    checkIoctl((int) ioctlNoArgFn.invokeExact(fd, UI_DEV_CREATE), "UI_DEV_CREATE");
                    Thread.sleep(60);
                } catch (Throwable t) {
                    close();
                    if (t instanceof Exception ex) {
                        throw ex;
                    }
                    throw new IllegalStateException(t);
                }
            }
        }

        @Override
        public void move(int dx, int dy) {
            if (fd < 0) {
                return;
            }
            if (dx != 0) {
                emit(EV_REL, REL_X, dx);
            }
            if (dy != 0) {
                emit(EV_REL, REL_Y, dy);
            }
            emit(EV_SYN, SYN_REPORT, 0);
        }

        @Override
        public void buttonDown(String button) {
            if (fd < 0) {
                return;
            }
            emit(EV_KEY, (short) mapKeyCode(button), 1);
            emit(EV_SYN, SYN_REPORT, 0);
        }

        @Override
        public void buttonUp(String button) {
            if (fd < 0) {
                return;
            }
            emit(EV_KEY, (short) mapKeyCode(button), 0);
            emit(EV_SYN, SYN_REPORT, 0);
        }

        @Override
        public void click(String button) {
            buttonDown(button);
            buttonUp(button);
        }

        @Override
        public void scroll(int verticalSteps, int horizontalSteps) {
            if (fd < 0) {
                return;
            }
            if (verticalSteps != 0) {
                emit(EV_REL, REL_WHEEL, verticalSteps);
            }
            if (horizontalSteps != 0) {
                emit(EV_REL, REL_HWHEEL, horizontalSteps);
            }
            emit(EV_SYN, SYN_REPORT, 0);
        }

        @Override
        public void typeText(String text, boolean turkishLayout) {
            if (fd < 0 || text == null || text.isEmpty()) {
                return;
            }
            for (int i = 0; i < text.length(); i++) {
                char c = text.charAt(i);
                if (c == '\n') {
                    tapKey(KEY_ENTER);
                    continue;
                }
                if (c == '\t') {
                    tapKey(KEY_TAB);
                    continue;
                }
                KeyStrokeSpec spec = turkishLayout ? mapTurkishChar(c) : mapUsChar(c);
                if (spec != null) {
                    emitChord(spec);
                }
            }
        }

        @Override
        public void pressSpecialKey(String keyName) {
            if (fd < 0 || keyName == null) {
                return;
            }
            int code = mapSpecialKeyCode(keyName);
            if (code > 0) {
                tapKey(code);
            }
        }

        @Override
        public void pressCombo(String modifiers, String keyName, boolean turkishLayout) {
            if (fd < 0 || keyName == null || keyName.isEmpty()) {
                return;
            }
            int code = resolveNamedKeyCode(keyName);
            if (code <= 0) {
                return;
            }
            boolean ctrl = modifiers != null && modifiers.contains("CTRL");
            boolean alt = modifiers != null && modifiers.contains("ALT");
            boolean shift = modifiers != null && modifiers.contains("SHIFT");
            if (ctrl) {
                emit(EV_KEY, (short) KEY_LEFTCTRL, 1);
                emit(EV_SYN, SYN_REPORT, 0);
            }
            if (alt) {
                emit(EV_KEY, (short) KEY_LEFTALT, 1);
                emit(EV_SYN, SYN_REPORT, 0);
            }
            if (shift) {
                emit(EV_KEY, (short) KEY_LEFTSHIFT, 1);
                emit(EV_SYN, SYN_REPORT, 0);
            }
            tapKey(code);
            if (shift) {
                emit(EV_KEY, (short) KEY_LEFTSHIFT, 0);
                emit(EV_SYN, SYN_REPORT, 0);
            }
            if (alt) {
                emit(EV_KEY, (short) KEY_LEFTALT, 0);
                emit(EV_SYN, SYN_REPORT, 0);
            }
            if (ctrl) {
                emit(EV_KEY, (short) KEY_LEFTCTRL, 0);
                emit(EV_SYN, SYN_REPORT, 0);
            }
        }

        @Override
        public void setKeyHold(String keyName, boolean down) {
            if (fd < 0 || keyName == null || keyName.isEmpty()) {
                return;
            }
            int code = resolveNamedKeyCode(keyName);
            if (code > 0) {
                emit(EV_KEY, (short) code, down ? 1 : 0);
                emit(EV_SYN, SYN_REPORT, 0);
            }
        }

        private static int resolveNamedKeyCode(String keyName) {
            String upper = keyName.trim().toUpperCase(Locale.ROOT);
            int code = mapSpecialKeyCode(upper);
            if (code > 0) {
                return code;
            }
            if ("CTRL".equals(upper)) return KEY_LEFTCTRL;
            if ("SHIFT".equals(upper)) return KEY_LEFTSHIFT;
            if ("ALT".equals(upper)) return KEY_LEFTALT;
            if (upper.length() == 1) {
                char ch = Character.toLowerCase(upper.charAt(0));
                if (ch >= 'a' && ch <= 'z') {
                    return usLetterCode(ch);
                }
                if (ch >= '0' && ch <= '9') {
                    return switch (ch) {
                        case '0' -> KEY_0;
                        case '1' -> KEY_1;
                        case '2' -> KEY_2;
                        case '3' -> KEY_3;
                        case '4' -> KEY_4;
                        case '5' -> KEY_5;
                        case '6' -> KEY_6;
                        case '7' -> KEY_7;
                        case '8' -> KEY_8;
                        case '9' -> KEY_9;
                        default -> -1;
                    };
                }
            }
            return -1;
        }

        private static int mapSpecialKeyCode(String keyName) {
            return switch (keyName) {
                case "BACKSPACE" -> KEY_BACKSPACE;
                case "ENTER" -> KEY_ENTER;
                case "TAB" -> KEY_TAB;
                case "ESC" -> KEY_ESC;
                case "SPACE" -> KEY_SPACE;
                case "DELETE" -> KEY_DELETE;
                case "UP" -> KEY_UP;
                case "DOWN" -> KEY_DOWN;
                case "LEFT" -> KEY_LEFT;
                case "RIGHT" -> KEY_RIGHT;
                case "F1" -> KEY_F1;
                case "F2" -> KEY_F2;
                case "F3" -> KEY_F3;
                case "F4" -> KEY_F4;
                case "F5" -> KEY_F5;
                case "F6" -> KEY_F6;
                case "F7" -> KEY_F7;
                case "F8" -> KEY_F8;
                case "F9" -> KEY_F9;
                case "F10" -> KEY_F10;
                case "F11" -> KEY_F11;
                case "F12" -> KEY_F12;
                default -> -1;
            };
        }

        private void tapKey(int keyCode) {
            emit(EV_KEY, (short) keyCode, 1);
            emit(EV_SYN, SYN_REPORT, 0);
            emit(EV_KEY, (short) keyCode, 0);
            emit(EV_SYN, SYN_REPORT, 0);
        }

        private void emitChord(KeyStrokeSpec spec) {
            if (spec.shift()) {
                emit(EV_KEY, (short) KEY_LEFTSHIFT, 1);
                emit(EV_SYN, SYN_REPORT, 0);
            }
            if (spec.altGr()) {
                emit(EV_KEY, (short) KEY_RIGHTALT, 1);
                emit(EV_SYN, SYN_REPORT, 0);
            }
            tapKey(spec.keyCode());
            if (spec.altGr()) {
                emit(EV_KEY, (short) KEY_RIGHTALT, 0);
                emit(EV_SYN, SYN_REPORT, 0);
            }
            if (spec.shift()) {
                emit(EV_KEY, (short) KEY_LEFTSHIFT, 0);
                emit(EV_SYN, SYN_REPORT, 0);
            }
        }

        private static KeyStrokeSpec mapTurkishChar(char c) {
            return switch (c) {
                case ' ' -> new KeyStrokeSpec(KEY_SPACE, false, false);
                case 'a' -> new KeyStrokeSpec(KEY_A, false, false);
                case 'A' -> new KeyStrokeSpec(KEY_A, true, false);
                case 'b' -> new KeyStrokeSpec(KEY_B, false, false);
                case 'B' -> new KeyStrokeSpec(KEY_B, true, false);
                case 'c' -> new KeyStrokeSpec(KEY_C, false, false);
                case 'C' -> new KeyStrokeSpec(KEY_C, true, false);
                case 'ç' -> new KeyStrokeSpec(KEY_DOT, false, false);
                case 'Ç' -> new KeyStrokeSpec(KEY_DOT, true, false);
                case 'd' -> new KeyStrokeSpec(KEY_D, false, false);
                case 'D' -> new KeyStrokeSpec(KEY_D, true, false);
                case 'e' -> new KeyStrokeSpec(KEY_E, false, false);
                case 'E' -> new KeyStrokeSpec(KEY_E, true, false);
                case 'f' -> new KeyStrokeSpec(KEY_F, false, false);
                case 'F' -> new KeyStrokeSpec(KEY_F, true, false);
                case 'g' -> new KeyStrokeSpec(KEY_G, false, false);
                case 'G' -> new KeyStrokeSpec(KEY_G, true, false);
                case 'ğ' -> new KeyStrokeSpec(KEY_LEFTBRACE, false, false);
                case 'Ğ' -> new KeyStrokeSpec(KEY_LEFTBRACE, true, false);
                case 'h' -> new KeyStrokeSpec(KEY_H, false, false);
                case 'H' -> new KeyStrokeSpec(KEY_H, true, false);
                case 'ı' -> new KeyStrokeSpec(KEY_I, false, false);
                case 'I' -> new KeyStrokeSpec(KEY_I, true, false);
                case 'i' -> new KeyStrokeSpec(KEY_APOSTROPHE, false, false);
                case 'İ' -> new KeyStrokeSpec(KEY_APOSTROPHE, true, false);
                case 'j' -> new KeyStrokeSpec(KEY_J, false, false);
                case 'J' -> new KeyStrokeSpec(KEY_J, true, false);
                case 'k' -> new KeyStrokeSpec(KEY_K, false, false);
                case 'K' -> new KeyStrokeSpec(KEY_K, true, false);
                case 'l' -> new KeyStrokeSpec(KEY_L, false, false);
                case 'L' -> new KeyStrokeSpec(KEY_L, true, false);
                case 'm' -> new KeyStrokeSpec(KEY_M, false, false);
                case 'M' -> new KeyStrokeSpec(KEY_M, true, false);
                case 'n' -> new KeyStrokeSpec(KEY_N, false, false);
                case 'N' -> new KeyStrokeSpec(KEY_N, true, false);
                case 'o' -> new KeyStrokeSpec(KEY_O, false, false);
                case 'O' -> new KeyStrokeSpec(KEY_O, true, false);
                case 'ö' -> new KeyStrokeSpec(KEY_COMMA, false, false);
                case 'Ö' -> new KeyStrokeSpec(KEY_COMMA, true, false);
                case 'p' -> new KeyStrokeSpec(KEY_P, false, false);
                case 'P' -> new KeyStrokeSpec(KEY_P, true, false);
                case 'q' -> new KeyStrokeSpec(KEY_Q, false, false);
                case 'Q' -> new KeyStrokeSpec(KEY_Q, true, false);
                case 'r' -> new KeyStrokeSpec(KEY_R, false, false);
                case 'R' -> new KeyStrokeSpec(KEY_R, true, false);
                case 's' -> new KeyStrokeSpec(KEY_S, false, false);
                case 'S' -> new KeyStrokeSpec(KEY_S, true, false);
                case 'ş' -> new KeyStrokeSpec(KEY_SEMICOLON, false, false);
                case 'Ş' -> new KeyStrokeSpec(KEY_SEMICOLON, true, false);
                case 't' -> new KeyStrokeSpec(KEY_T, false, false);
                case 'T' -> new KeyStrokeSpec(KEY_T, true, false);
                case 'u' -> new KeyStrokeSpec(KEY_U, false, false);
                case 'U' -> new KeyStrokeSpec(KEY_U, true, false);
                case 'ü' -> new KeyStrokeSpec(KEY_RIGHTBRACE, false, false);
                case 'Ü' -> new KeyStrokeSpec(KEY_RIGHTBRACE, true, false);
                case 'v' -> new KeyStrokeSpec(KEY_V, false, false);
                case 'V' -> new KeyStrokeSpec(KEY_V, true, false);
                case 'w' -> new KeyStrokeSpec(KEY_W, false, false);
                case 'W' -> new KeyStrokeSpec(KEY_W, true, false);
                case 'x' -> new KeyStrokeSpec(KEY_X, false, false);
                case 'X' -> new KeyStrokeSpec(KEY_X, true, false);
                case 'y' -> new KeyStrokeSpec(KEY_Y, false, false);
                case 'Y' -> new KeyStrokeSpec(KEY_Y, true, false);
                case 'z' -> new KeyStrokeSpec(KEY_Z, false, false);
                case 'Z' -> new KeyStrokeSpec(KEY_Z, true, false);
                case '1' -> new KeyStrokeSpec(KEY_1, false, false);
                case '2' -> new KeyStrokeSpec(KEY_2, false, false);
                case '3' -> new KeyStrokeSpec(KEY_3, false, false);
                case '4' -> new KeyStrokeSpec(KEY_4, false, false);
                case '5' -> new KeyStrokeSpec(KEY_5, false, false);
                case '6' -> new KeyStrokeSpec(KEY_6, false, false);
                case '7' -> new KeyStrokeSpec(KEY_7, false, false);
                case '8' -> new KeyStrokeSpec(KEY_8, false, false);
                case '9' -> new KeyStrokeSpec(KEY_9, false, false);
                case '0' -> new KeyStrokeSpec(KEY_0, false, false);
                case '!' -> new KeyStrokeSpec(KEY_1, true, false);
                case '\'' -> new KeyStrokeSpec(KEY_2, true, false);
                case '^' -> new KeyStrokeSpec(KEY_3, true, false);
                case '+' -> new KeyStrokeSpec(KEY_4, true, false);
                case '%' -> new KeyStrokeSpec(KEY_5, true, false);
                case '&' -> new KeyStrokeSpec(KEY_6, true, false);
                case '/' -> new KeyStrokeSpec(KEY_7, true, false);
                case '(' -> new KeyStrokeSpec(KEY_8, true, false);
                case ')' -> new KeyStrokeSpec(KEY_9, true, false);
                case '=' -> new KeyStrokeSpec(KEY_0, true, false);
                case '*' -> new KeyStrokeSpec(KEY_MINUS, false, false);
                case '?' -> new KeyStrokeSpec(KEY_MINUS, true, false);
                case '-' -> new KeyStrokeSpec(KEY_EQUAL, false, false);
                case '_' -> new KeyStrokeSpec(KEY_EQUAL, true, false);
                case '"' -> new KeyStrokeSpec(KEY_GRAVE, false, false);
                case ',' -> new KeyStrokeSpec(KEY_BACKSLASH, false, false);
                case ';' -> new KeyStrokeSpec(KEY_BACKSLASH, true, false);
                case '.' -> new KeyStrokeSpec(KEY_SLASH, false, false);
                case ':' -> new KeyStrokeSpec(KEY_SLASH, true, false);
                case '<' -> new KeyStrokeSpec(KEY_102ND, false, false);
                case '>' -> new KeyStrokeSpec(KEY_102ND, true, false);
                case '|' -> new KeyStrokeSpec(KEY_102ND, false, true);
                case '@' -> new KeyStrokeSpec(KEY_Q, false, true);
                case '€' -> new KeyStrokeSpec(KEY_E, false, true);
                case '₺' -> new KeyStrokeSpec(KEY_T, false, true);
                case '#' -> new KeyStrokeSpec(KEY_3, false, true);
                case '$' -> new KeyStrokeSpec(KEY_4, false, true);
                case '{' -> new KeyStrokeSpec(KEY_7, false, true);
                case '[' -> new KeyStrokeSpec(KEY_8, false, true);
                case ']' -> new KeyStrokeSpec(KEY_9, false, true);
                case '}' -> new KeyStrokeSpec(KEY_0, false, true);
                case '\\' -> new KeyStrokeSpec(KEY_MINUS, false, true);
                case '~' -> new KeyStrokeSpec(KEY_RIGHTBRACE, false, true);
                case '`' -> new KeyStrokeSpec(KEY_BACKSLASH, false, true);
                default -> null;
            };
        }

        private static KeyStrokeSpec mapUsChar(char c) {
            if (c >= 'a' && c <= 'z') {
                return new KeyStrokeSpec(usLetterCode(c), false, false);
            }
            if (c >= 'A' && c <= 'Z') {
                return new KeyStrokeSpec(usLetterCode(Character.toLowerCase(c)), true, false);
            }
            return switch (c) {
                case ' ' -> new KeyStrokeSpec(KEY_SPACE, false, false);
                case '1' -> new KeyStrokeSpec(KEY_1, false, false);
                case '2' -> new KeyStrokeSpec(KEY_2, false, false);
                case '3' -> new KeyStrokeSpec(KEY_3, false, false);
                case '4' -> new KeyStrokeSpec(KEY_4, false, false);
                case '5' -> new KeyStrokeSpec(KEY_5, false, false);
                case '6' -> new KeyStrokeSpec(KEY_6, false, false);
                case '7' -> new KeyStrokeSpec(KEY_7, false, false);
                case '8' -> new KeyStrokeSpec(KEY_8, false, false);
                case '9' -> new KeyStrokeSpec(KEY_9, false, false);
                case '0' -> new KeyStrokeSpec(KEY_0, false, false);
                case '!' -> new KeyStrokeSpec(KEY_1, true, false);
                case '@' -> new KeyStrokeSpec(KEY_2, true, false);
                case '#' -> new KeyStrokeSpec(KEY_3, true, false);
                case '$' -> new KeyStrokeSpec(KEY_4, true, false);
                case '%' -> new KeyStrokeSpec(KEY_5, true, false);
                case '^' -> new KeyStrokeSpec(KEY_6, true, false);
                case '&' -> new KeyStrokeSpec(KEY_7, true, false);
                case '*' -> new KeyStrokeSpec(KEY_8, true, false);
                case '(' -> new KeyStrokeSpec(KEY_9, true, false);
                case ')' -> new KeyStrokeSpec(KEY_0, true, false);
                case '-' -> new KeyStrokeSpec(KEY_MINUS, false, false);
                case '_' -> new KeyStrokeSpec(KEY_MINUS, true, false);
                case '=' -> new KeyStrokeSpec(KEY_EQUAL, false, false);
                case '+' -> new KeyStrokeSpec(KEY_EQUAL, true, false);
                case '[' -> new KeyStrokeSpec(KEY_LEFTBRACE, false, false);
                case '{' -> new KeyStrokeSpec(KEY_LEFTBRACE, true, false);
                case ']' -> new KeyStrokeSpec(KEY_RIGHTBRACE, false, false);
                case '}' -> new KeyStrokeSpec(KEY_RIGHTBRACE, true, false);
                case '\\' -> new KeyStrokeSpec(KEY_BACKSLASH, false, false);
                case '|' -> new KeyStrokeSpec(KEY_BACKSLASH, true, false);
                case ';' -> new KeyStrokeSpec(KEY_SEMICOLON, false, false);
                case ':' -> new KeyStrokeSpec(KEY_SEMICOLON, true, false);
                case '\'' -> new KeyStrokeSpec(KEY_APOSTROPHE, false, false);
                case '"' -> new KeyStrokeSpec(KEY_APOSTROPHE, true, false);
                case ',' -> new KeyStrokeSpec(KEY_COMMA, false, false);
                case '<' -> new KeyStrokeSpec(KEY_COMMA, true, false);
                case '.' -> new KeyStrokeSpec(KEY_DOT, false, false);
                case '>' -> new KeyStrokeSpec(KEY_DOT, true, false);
                case '/' -> new KeyStrokeSpec(KEY_SLASH, false, false);
                case '?' -> new KeyStrokeSpec(KEY_SLASH, true, false);
                case '`' -> new KeyStrokeSpec(KEY_GRAVE, false, false);
                case '~' -> new KeyStrokeSpec(KEY_GRAVE, true, false);
                default -> null;
            };
        }

        private static int usLetterCode(char lower) {
            return switch (lower) {
                case 'a' -> KEY_A;
                case 'b' -> KEY_B;
                case 'c' -> KEY_C;
                case 'd' -> KEY_D;
                case 'e' -> KEY_E;
                case 'f' -> KEY_F;
                case 'g' -> KEY_G;
                case 'h' -> KEY_H;
                case 'i' -> KEY_I;
                case 'j' -> KEY_J;
                case 'k' -> KEY_K;
                case 'l' -> KEY_L;
                case 'm' -> KEY_M;
                case 'n' -> KEY_N;
                case 'o' -> KEY_O;
                case 'p' -> KEY_P;
                case 'q' -> KEY_Q;
                case 'r' -> KEY_R;
                case 's' -> KEY_S;
                case 't' -> KEY_T;
                case 'u' -> KEY_U;
                case 'v' -> KEY_V;
                case 'w' -> KEY_W;
                case 'x' -> KEY_X;
                case 'y' -> KEY_Y;
                case 'z' -> KEY_Z;
                default -> -1;
            };
        }

        @Override
        public void close() {
            synchronized (ioLock) {
                if (fd >= 0) {
                    try {
                        int ignoredDestroy = (int) ioctlNoArgFn.invokeExact(fd, UI_DEV_DESTROY);
                    } catch (Throwable ignored) {
                    }
                    try {
                        int ignoredClose = (int) closeFn.invokeExact(fd);
                    } catch (Throwable ignored) {
                    }
                    fd = -1;
                }
                eventBuf = null;
                if (arena != null) {
                    arena.close();
                    arena = null;
                }
            }
        }

        @Override
        public BackendType type() {
            return BackendType.UINPUT;
        }

        private void emit(short type, short code, int value) {
            synchronized (ioLock) {
                if (fd < 0 || eventBuf == null || arena == null) {
                    return;
                }
                eventBuf.set(ValueLayout.JAVA_LONG, 0, 0L);
                eventBuf.set(ValueLayout.JAVA_LONG, 8, 0L);
                eventBuf.set(ValueLayout.JAVA_SHORT, 16, type);
                eventBuf.set(ValueLayout.JAVA_SHORT, 18, code);
                eventBuf.set(ValueLayout.JAVA_INT, 20, value);
                try {
                    long ignored = (long) writeFn.invokeExact(fd, eventBuf, (long) INPUT_EVENT_SIZE);
                } catch (Throwable ignored) {
                }
            }
        }

        private static int mapKeyCode(String button) {
            return switch (button) {
                case "RIGHT" -> BTN_RIGHT;
                case "MIDDLE" -> BTN_MIDDLE;
                default -> BTN_LEFT;
            };
        }

        private static void checkIoctl(int rc, String label) {
            if (rc < 0) {
                throw new IllegalStateException(label + Language.text(" başarısız (rc=", " failed (rc=") + rc + ")");
            }
        }
    }

    private static final class WindowsSendInputDriver implements InputDriver {
        private static final int INPUT_MOUSE = 0;
        private static final int INPUT_KEYBOARD = 1;
        private static final boolean IS_64_BIT = ValueLayout.ADDRESS.byteSize() == 8;
        private static final int INPUT_SIZE = IS_64_BIT ? 40 : 28;
        private static final int UNION_OFFSET = IS_64_BIT ? 8 : 4;

        private static final int MOUSEEVENTF_MOVE = 0x0001;
        private static final int MOUSEEVENTF_LEFTDOWN = 0x0002;
        private static final int MOUSEEVENTF_LEFTUP = 0x0004;
        private static final int MOUSEEVENTF_RIGHTDOWN = 0x0008;
        private static final int MOUSEEVENTF_RIGHTUP = 0x0010;
        private static final int MOUSEEVENTF_MIDDLEDOWN = 0x0020;
        private static final int MOUSEEVENTF_MIDDLEUP = 0x0040;
        private static final int MOUSEEVENTF_WHEEL = 0x0800;
        private static final int MOUSEEVENTF_HWHEEL = 0x1000;
        private static final int WHEEL_DELTA = 120;

        private static final int KEYEVENTF_EXTENDEDKEY = 0x0001;
        private static final int KEYEVENTF_KEYUP = 0x0002;
        private static final int KEYEVENTF_UNICODE = 0x0004;
        private static final int MAPVK_VK_TO_VSC = 0;

        private MethodHandle sendInputFn;
        private MethodHandle mapVirtualKeyFn;

        @Override
        public void open() throws Exception {
            if (!isWindows()) {
                throw new IllegalStateException(Language.text("Yalnızca Windows'ta çalışır.", "Requires Windows."));
            }
            try {
                Linker linker = Linker.nativeLinker();
                SymbolLookup user32 = SymbolLookup.libraryLookup("user32.dll", Arena.global());
                sendInputFn = linker.downcallHandle(
                        user32.find("SendInput").orElseThrow(),
                        FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_INT)
                );
                mapVirtualKeyFn = linker.downcallHandle(
                        user32.find("MapVirtualKeyW").orElseThrow(),
                        FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT)
                );
            } catch (Throwable t) {
                close();
                throw new IllegalStateException(Language.text("user32 SendInput yüklenemedi: ", "Cannot load user32 SendInput: ") + t.getMessage(), t);
            }
        }

        @Override
        public void move(int dx, int dy) {
            sendMouseInput(dx, dy, 0, MOUSEEVENTF_MOVE);
        }

        @Override
        public void buttonDown(String button) {
            int flag = switch (button) {
                case "RIGHT" -> MOUSEEVENTF_RIGHTDOWN;
                case "MIDDLE" -> MOUSEEVENTF_MIDDLEDOWN;
                default -> MOUSEEVENTF_LEFTDOWN;
            };
            sendMouseInput(0, 0, 0, flag);
        }

        @Override
        public void buttonUp(String button) {
            int flag = switch (button) {
                case "RIGHT" -> MOUSEEVENTF_RIGHTUP;
                case "MIDDLE" -> MOUSEEVENTF_MIDDLEUP;
                default -> MOUSEEVENTF_LEFTUP;
            };
            sendMouseInput(0, 0, 0, flag);
        }

        @Override
        public void click(String button) {
            buttonDown(button);
            buttonUp(button);
        }

        @Override
        public void scroll(int verticalSteps, int horizontalSteps) {
            if (verticalSteps != 0) {
                sendMouseInput(0, 0, verticalSteps * WHEEL_DELTA, MOUSEEVENTF_WHEEL);
            }
            if (horizontalSteps != 0) {
                sendMouseInput(0, 0, horizontalSteps * WHEEL_DELTA, MOUSEEVENTF_HWHEEL);
            }
        }

        @Override
        public void typeText(String text, boolean turkishLayout) {
            if (text == null || text.isEmpty()) {
                return;
            }
            for (int i = 0; i < text.length(); i++) {
                char c = text.charAt(i);
                if (c == '\r') {
                    continue;
                }
                if (c == '\n') {
                    tapVirtualKey(0x0D);
                } else if (c == '\t') {
                    tapVirtualKey(0x09);
                } else {
                    sendUnicodeChar(c);
                }
            }
        }

        @Override
        public void pressSpecialKey(String keyName) {
            int vk = mapWinVirtualKey(keyName);
            if (vk > 0) {
                tapVirtualKey(vk);
            }
        }

        @Override
        public void pressCombo(String modifiers, String keyName, boolean turkishLayout) {
            int vk = mapWinVirtualKey(keyName);
            if (vk <= 0) {
                return;
            }
            boolean ctrl = modifiers != null && modifiers.contains("CTRL");
            boolean alt = modifiers != null && modifiers.contains("ALT");
            boolean shift = modifiers != null && modifiers.contains("SHIFT");
            if (ctrl) sendVirtualKey(0x11, true);
            if (alt) sendVirtualKey(0x12, true);
            if (shift) sendVirtualKey(0x10, true);
            tapVirtualKey(vk);
            if (shift) sendVirtualKey(0x10, false);
            if (alt) sendVirtualKey(0x12, false);
            if (ctrl) sendVirtualKey(0x11, false);
        }

        @Override
        public void setKeyHold(String keyName, boolean down) {
            int vk = mapWinVirtualKey(keyName);
            if (vk > 0) {
                sendVirtualKey(vk, down);
            }
        }

        @Override
        public void close() {
            sendInputFn = null;
            mapVirtualKeyFn = null;
        }

        @Override
        public BackendType type() {
            return BackendType.WINDOWS_SENDINPUT;
        }

        private void tapVirtualKey(int vk) {
            sendVirtualKey(vk, true);
            sendVirtualKey(vk, false);
        }

        private void sendVirtualKey(int vk, boolean down) {
            int scan = resolveScanCode(vk);
            int flags = isExtendedVirtualKey(vk) ? KEYEVENTF_EXTENDEDKEY : 0;
            if (!down) {
                flags |= KEYEVENTF_KEYUP;
            }
            sendKeyInput(vk, scan, flags);
        }

        private int resolveScanCode(int vk) {
            if (mapVirtualKeyFn == null || vk <= 0) {
                return 0;
            }
            try {
                return (int) mapVirtualKeyFn.invokeExact(vk, MAPVK_VK_TO_VSC) & 0xFF;
            } catch (Throwable ignored) {
                return 0;
            }
        }

        private static boolean isExtendedVirtualKey(int vk) {
            return switch (vk) {
                case 0x21, 0x22, 0x23, 0x24, 0x25, 0x26, 0x27, 0x28, 0x2D, 0x2E -> true;
                default -> false;
            };
        }

        private void sendUnicodeChar(char ch) {
            sendKeyInput(0, ch, KEYEVENTF_UNICODE);
            sendKeyInput(0, ch, KEYEVENTF_UNICODE | KEYEVENTF_KEYUP);
        }

        private void sendMouseInput(int dx, int dy, int mouseData, int flags) {
            if (sendInputFn == null) {
                return;
            }
            try (Arena call = Arena.ofConfined()) {
                MemorySegment input = call.allocate(INPUT_SIZE, 8);
                input.fill((byte) 0);
                input.set(ValueLayout.JAVA_INT, 0, INPUT_MOUSE);
                input.set(ValueLayout.JAVA_INT, UNION_OFFSET, dx);
                input.set(ValueLayout.JAVA_INT, UNION_OFFSET + 4, dy);
                input.set(ValueLayout.JAVA_INT, UNION_OFFSET + 8, mouseData);
                input.set(ValueLayout.JAVA_INT, UNION_OFFSET + 12, flags);
                int ignored = (int) sendInputFn.invokeExact(1, input, INPUT_SIZE);
            } catch (Throwable ignored) {
            }
        }

        private void sendKeyInput(int vk, int scan, int flags) {
            if (sendInputFn == null) {
                return;
            }
            try (Arena call = Arena.ofConfined()) {
                MemorySegment input = call.allocate(INPUT_SIZE, 8);
                input.fill((byte) 0);
                input.set(ValueLayout.JAVA_INT, 0, INPUT_KEYBOARD);
                input.set(ValueLayout.JAVA_SHORT, UNION_OFFSET, (short) vk);
                input.set(ValueLayout.JAVA_SHORT, UNION_OFFSET + 2, (short) scan);
                input.set(ValueLayout.JAVA_INT, UNION_OFFSET + 4, flags);
                int ignored = (int) sendInputFn.invokeExact(1, input, INPUT_SIZE);
            } catch (Throwable ignored) {
            }
        }

        private static int mapWinVirtualKey(String keyName) {
            if (keyName == null || keyName.isEmpty()) {
                return -1;
            }
            String u = keyName.trim().toUpperCase(Locale.ROOT);
            return switch (u) {
                case "BACKSPACE" -> 0x08;
                case "TAB" -> 0x09;
                case "ENTER" -> 0x0D;
                case "SHIFT" -> 0x10;
                case "CTRL" -> 0x11;
                case "ALT" -> 0x12;
                case "ESC" -> 0x1B;
                case "SPACE" -> 0x20;
                case "LEFT" -> 0x25;
                case "UP" -> 0x26;
                case "RIGHT" -> 0x27;
                case "DOWN" -> 0x28;
                case "DELETE" -> 0x2E;
                case "F1" -> 0x70;
                case "F2" -> 0x71;
                case "F3" -> 0x72;
                case "F4" -> 0x73;
                case "F5" -> 0x74;
                case "F6" -> 0x75;
                case "F7" -> 0x76;
                case "F8" -> 0x77;
                case "F9" -> 0x78;
                case "F10" -> 0x79;
                case "F11" -> 0x7A;
                case "F12" -> 0x7B;
                default -> {
                    if (u.length() == 1) {
                        char ch = u.charAt(0);
                        if ((ch >= 'A' && ch <= 'Z') || (ch >= '0' && ch <= '9')) {
                            yield (int) ch;
                        }
                    }
                    yield -1;
                }
            };
        }
    }

    private static final class AwtRobotDriver implements InputDriver {
        private Robot robot;

        @Override
        public void open() throws Exception {
            robot = new Robot();
        }

        @Override
        public void move(int dx, int dy) {
            PointerInfo info = MouseInfo.getPointerInfo();
            if (info == null) {
                return;
            }
            Point p = info.getLocation();
            robot.mouseMove(p.x + dx, p.y + dy);
        }

        @Override
        public void buttonDown(String button) {
            robot.mousePress(mapMask(button));
        }

        @Override
        public void buttonUp(String button) {
            robot.mouseRelease(mapMask(button));
        }

        @Override
        public void click(String button) {
            int mask = mapMask(button);
            robot.mousePress(mask);
            robot.mouseRelease(mask);
        }

        @Override
        public void scroll(int verticalSteps, int horizontalSteps) {
            if (verticalSteps != 0) {
                robot.mouseWheel(-verticalSteps);
            }
        }

        @Override
        public void typeText(String text, boolean turkishLayout) {
            if (text == null) {
                return;
            }
            for (int i = 0; i < text.length(); i++) {
                char c = text.charAt(i);
                if (c == '\n') {
                    tapRobotKey(KeyEvent.VK_ENTER, false);
                } else if (c == '\t') {
                    tapRobotKey(KeyEvent.VK_TAB, false);
                } else {
                    int code = KeyEvent.getExtendedKeyCodeForChar(c);
                    if (code != KeyEvent.VK_UNDEFINED) {
                        boolean upper = Character.isUpperCase(c);
                        tapRobotKey(code, upper);
                    }
                }
            }
        }

        @Override
        public void pressSpecialKey(String keyName) {
            int code = mapRobotSpecialKey(keyName);
            if (code != KeyEvent.VK_UNDEFINED) {
                tapRobotKey(code, false);
            }
        }

        @Override
        public void pressCombo(String modifiers, String keyName, boolean turkishLayout) {
            int code = mapRobotKey(keyName);
            if (code == KeyEvent.VK_UNDEFINED) {
                return;
            }
            boolean ctrl = modifiers != null && modifiers.contains("CTRL");
            boolean alt = modifiers != null && modifiers.contains("ALT");
            boolean shift = modifiers != null && modifiers.contains("SHIFT");
            try {
                if (ctrl) {
                    robot.keyPress(KeyEvent.VK_CONTROL);
                }
                if (alt) {
                    robot.keyPress(KeyEvent.VK_ALT);
                }
                if (shift) {
                    robot.keyPress(KeyEvent.VK_SHIFT);
                }
                robot.keyPress(code);
                robot.keyRelease(code);
                if (shift) {
                    robot.keyRelease(KeyEvent.VK_SHIFT);
                }
                if (alt) {
                    robot.keyRelease(KeyEvent.VK_ALT);
                }
                if (ctrl) {
                    robot.keyRelease(KeyEvent.VK_CONTROL);
                }
            } catch (IllegalArgumentException ignored) {
            }
        }

        @Override
        public void setKeyHold(String keyName, boolean down) {
            if (robot == null) {
                return;
            }
            int code = mapRobotKey(keyName);
            if (code == KeyEvent.VK_UNDEFINED) {
                return;
            }
            try {
                if (down) {
                    robot.keyPress(code);
                } else {
                    robot.keyRelease(code);
                }
            } catch (IllegalArgumentException ignored) {
            }
        }

        private static int mapRobotKey(String keyName) {
            int code = mapRobotSpecialKey(keyName);
            if (code != KeyEvent.VK_UNDEFINED) {
                return code;
            }
            if (keyName == null || keyName.isEmpty()) {
                return KeyEvent.VK_UNDEFINED;
            }
            String upper = keyName.trim().toUpperCase(Locale.ROOT);
            if ("CTRL".equals(upper)) return KeyEvent.VK_CONTROL;
            if ("SHIFT".equals(upper)) return KeyEvent.VK_SHIFT;
            if ("ALT".equals(upper)) return KeyEvent.VK_ALT;
            if (upper.length() == 1) {
                return KeyEvent.getExtendedKeyCodeForChar(Character.toLowerCase(upper.charAt(0)));
            }
            return KeyEvent.VK_UNDEFINED;
        }

        private static int mapRobotSpecialKey(String keyName) {
            if (keyName == null) {
                return KeyEvent.VK_UNDEFINED;
            }
            return switch (keyName) {
                case "BACKSPACE" -> KeyEvent.VK_BACK_SPACE;
                case "ENTER" -> KeyEvent.VK_ENTER;
                case "TAB" -> KeyEvent.VK_TAB;
                case "ESC" -> KeyEvent.VK_ESCAPE;
                case "SPACE" -> KeyEvent.VK_SPACE;
                case "DELETE" -> KeyEvent.VK_DELETE;
                case "UP" -> KeyEvent.VK_UP;
                case "DOWN" -> KeyEvent.VK_DOWN;
                case "LEFT" -> KeyEvent.VK_LEFT;
                case "RIGHT" -> KeyEvent.VK_RIGHT;
                case "F1" -> KeyEvent.VK_F1;
                case "F2" -> KeyEvent.VK_F2;
                case "F3" -> KeyEvent.VK_F3;
                case "F4" -> KeyEvent.VK_F4;
                case "F5" -> KeyEvent.VK_F5;
                case "F6" -> KeyEvent.VK_F6;
                case "F7" -> KeyEvent.VK_F7;
                case "F8" -> KeyEvent.VK_F8;
                case "F9" -> KeyEvent.VK_F9;
                case "F10" -> KeyEvent.VK_F10;
                case "F11" -> KeyEvent.VK_F11;
                case "F12" -> KeyEvent.VK_F12;
                default -> KeyEvent.VK_UNDEFINED;
            };
        }

        private void tapRobotKey(int keyCode, boolean shift) {
            try {
                if (shift) {
                    robot.keyPress(KeyEvent.VK_SHIFT);
                }
                robot.keyPress(keyCode);
                robot.keyRelease(keyCode);
                if (shift) {
                    robot.keyRelease(KeyEvent.VK_SHIFT);
                }
            } catch (IllegalArgumentException ignored) {
            }
        }

        @Override
        public void close() {
            robot = null;
        }

        @Override
        public BackendType type() {
            return BackendType.ROBOT;
        }

        private static int mapMask(String button) {
            return switch (button) {
                case "RIGHT" -> InputEvent.BUTTON3_DOWN_MASK;
                case "MIDDLE" -> InputEvent.BUTTON2_DOWN_MASK;
                default -> InputEvent.BUTTON1_DOWN_MASK;
            };
        }
    }
}
