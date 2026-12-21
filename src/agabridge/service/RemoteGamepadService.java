package agabridge.service;

import agabridge.Language;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.GroupLayout;
import java.lang.foreign.Linker;
import java.lang.foreign.MemoryLayout;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * Telefondan gelen oyun kolu (Gamepad) komutlarini Linux (/dev/uinput), Windows (vJoy / ViGEmBus)
 * veya surucusuz Klavye+Fare (WASD) uzerinden masaustune iletir.
 */
public class RemoteGamepadService {
    public enum DriverMode {
        AUTO("Otomatik"),
        VJOY("Genel Joystick (vJoy)"),
        XBOX_DRIVER("Xbox 360 (ViGEm / uinput)"),
        KEYBOARD_MOUSE("Klavye & Fare (Sürücüsüz)");

        private final String label;

        DriverMode(String label) {
            this.label = label;
        }

        public String getLabel() {
            return label;
        }
    }

    public record GamepadSnapshot(
            int lx,
            int ly,
            int rx,
            int ry,
            int lt,
            int rt,
            int hx,
            int hy,
            Set<String> pressedButtons
    ) {
        public static GamepadSnapshot empty() {
            return new GamepadSnapshot(0, 0, 0, 0, 0, 0, 0, 0, Set.of());
        }
    }

    private interface GamepadDriver {
        void open() throws Exception;

        void setButton(String name, boolean pressed);

        void setAxes(int lx, int ly, int rx, int ry, int lt, int rt);

        void setHat(int hx, int hy);

        void close();

        String backendLabel();
    }

    private final ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "agabridge-remote-gamepad");
        t.setDaemon(true);
        return t;
    });

    private volatile boolean enabled = false;
    private volatile int deadzonePercent = 8;
    private volatile DriverMode driverMode = DriverMode.AUTO;
    private volatile String activeBackendLabel = detectInitialBackendLabel(DriverMode.AUTO);
    private volatile boolean available = detectInitialAvailability();

    private GamepadDriver driver;
    private int lx;
    private int ly;
    private int rx;
    private int ry;
    private int lt;
    private int rt;
    private int hx;
    private int hy;
    private final Set<String> pressedButtons = new HashSet<>();

    public boolean isEnabled() {
        return enabled;
    }

    public boolean isAvailable() {
        return available;
    }

    public DriverMode getDriverMode() {
        return driverMode;
    }

    public WindowsGamepadDriverInstaller.InstallTarget getMissingWindowsInstallTarget() {
        if (!isWindows()) {
            return null;
        }
        if (driverMode == DriverMode.VJOY && !isVJoyInstalled()) {
            return WindowsGamepadDriverInstaller.InstallTarget.VJOY;
        }
        if (driverMode == DriverMode.XBOX_DRIVER && !isViGEmAvailable()) {
            return WindowsGamepadDriverInstaller.InstallTarget.VIGEM;
        }
        return null;
    }

    public void refreshDriverStatus(
            Consumer<String> statusCallback,
            Consumer<GamepadSnapshot> snapshotCallback
    ) {
        executor.submit(() -> {
            if (enabled) {
                if (driver == null) {
                    openDriver(statusCallback);
                } else {
                    activeBackendLabel = driver.backendLabel();
                    if (statusCallback != null) {
                        statusCallback.accept(Language.text("Oyun kolu hazır: ", "Gamepad ready: ") + activeBackendLabel);
                    }
                }
                if (snapshotCallback != null && driver == null) {
                    snapshotCallback.accept(GamepadSnapshot.empty());
                }
            } else {
                activeBackendLabel = detectInitialBackendLabel(driverMode);
                available = true;
                if (statusCallback != null) {
                    statusCallback.accept(Language.text("Sürücü durumu güncellendi: ", "Driver status updated: ") + activeBackendLabel);
                }
            }
        });
    }

    public void setDriverMode(
            DriverMode mode,
            Consumer<String> statusCallback,
            Consumer<GamepadSnapshot> snapshotCallback
    ) {
        DriverMode next = mode != null ? mode : DriverMode.AUTO;
        this.driverMode = next;
        executor.submit(() -> {
            if (enabled) {
                closeDriver();
                openDriver(statusCallback);
                if (snapshotCallback != null) {
                    snapshotCallback.accept(GamepadSnapshot.empty());
                }
            } else {
                activeBackendLabel = detectInitialBackendLabel(next);
                available = true;
                if (statusCallback != null) {
                    statusCallback.accept(Language.text("Mod seçildi: ", "Mode selected: ") + activeBackendLabel);
                }
            }
        });
    }

    public int getDeadzonePercent() {
        return deadzonePercent;
    }

    public void setDeadzonePercent(int deadzonePercent) {
        this.deadzonePercent = Math.max(0, Math.min(25, deadzonePercent));
    }

    public String getBackendLabel() {
        return activeBackendLabel;
    }

    public void setEnabled(boolean enable, Consumer<String> statusCallback, Consumer<GamepadSnapshot> snapshotCallback) {
        this.enabled = enable;
        executor.submit(() -> {
            if (enable) {
                if (driver == null) {
                    openDriver(statusCallback);
                }
            } else {
                closeDriver();
                activeBackendLabel = detectInitialBackendLabel(driverMode);
                if (snapshotCallback != null) {
                    snapshotCallback.accept(GamepadSnapshot.empty());
                }
            }
        });
    }

    public void handleGamepadEvent(
            String payload,
            Consumer<String> statusCallback,
            Consumer<GamepadSnapshot> snapshotCallback
    ) {
        if (!enabled || payload == null || payload.isBlank()) {
            return;
        }
        executor.submit(() -> {
            if (!enabled) {
                return;
            }
            if (driver == null) {
                openDriver(statusCallback);
                if (driver == null) {
                    return;
                }
            }
            processPayload(payload, snapshotCallback);
        });
    }

    public void shutdown() {
        enabled = false;
        executor.submit(this::closeDriver);
        executor.shutdown();
    }

    private void openDriver(Consumer<String> statusCallback) {
        GamepadDriver chosen = null;
        String errorDetail = null;

        switch (driverMode) {
            case VJOY -> {
                if (!isWindows()) {
                    errorDetail = Language.text("vJoy yalnızca Windows üzerinde çalışır.", "vJoy requires Windows.");
                } else {
                    try {
                        VJoyGamepadDriver vjoy = new VJoyGamepadDriver();
                        vjoy.open();
                        chosen = vjoy;
                    } catch (Exception ex) {
                        errorDetail = Language.text("vJoy açılamadı (", "Could not open vJoy (") + ex.getMessage() + ").";
                    }
                }
            }
            case XBOX_DRIVER -> {
                if (canUseUinput()) {
                    try {
                        LinuxGamepadDriver linux = new LinuxGamepadDriver();
                        linux.open();
                        chosen = linux;
                    } catch (Exception ex) {
                        errorDetail = Language.text("/dev/uinput açılamadı (", "Could not open /dev/uinput (") + ex.getMessage() + ").";
                    }
                } else if (isWindows()) {
                    try {
                        DirectViGEmBusDriver direct = new DirectViGEmBusDriver();
                        direct.open();
                        chosen = direct;
                    } catch (Exception directEx) {
                        try {
                            ViGEmGamepadDriver vigem = new ViGEmGamepadDriver();
                            vigem.open();
                            chosen = vigem;
                        } catch (Exception dllEx) {
                            errorDetail = Language.text("ViGEmBus açılamadı (", "Could not open ViGEmBus (") + directEx.getMessage() + ").";
                        }
                    }
                } else {
                    errorDetail = Language.text("Bu sistemde Xbox sürücüsü desteklenmiyor.", "Xbox drivers are unavailable on this system.");
                }
            }
            case KEYBOARD_MOUSE -> {
                try {
                    KeyboardMouseGamepadDriver km = new KeyboardMouseGamepadDriver();
                    km.open();
                    chosen = km;
                } catch (Exception ex) {
                    errorDetail = Language.text("Klavye & Fare modu başlatılamadı: ", "Could not start keyboard and mouse mode: ") + ex.getMessage();
                }
            }
            case AUTO -> {
                if (canUseUinput()) {
                    try {
                        LinuxGamepadDriver linux = new LinuxGamepadDriver();
                        linux.open();
                        chosen = linux;
                    } catch (Exception ignored) {
                    }
                } else if (isWindows()) {
                    try {
                        VJoyGamepadDriver vjoy = new VJoyGamepadDriver();
                        vjoy.open();
                        chosen = vjoy;
                    } catch (Exception ignored) {
                    }
                    if (chosen == null) {
                        try {
                            DirectViGEmBusDriver direct = new DirectViGEmBusDriver();
                            direct.open();
                            chosen = direct;
                        } catch (Exception ignored) {
                        }
                    }
                    if (chosen == null) {
                        try {
                            ViGEmGamepadDriver vigem = new ViGEmGamepadDriver();
                            vigem.open();
                            chosen = vigem;
                        } catch (Exception ignored) {
                        }
                    }
                }
                if (chosen == null) {
                    try {
                        KeyboardMouseGamepadDriver km = new KeyboardMouseGamepadDriver();
                        km.open();
                        chosen = km;
                    } catch (Exception ex) {
                        errorDetail = Language.text("Hiçbir kontrolcü sürücüsü başlatılamadı: ", "Could not start a controller driver: ") + ex.getMessage();
                    }
                }
            }
        }

        if (chosen != null) {
            driver = chosen;
            available = true;
            activeBackendLabel = chosen.backendLabel();
            if (statusCallback != null) {
                statusCallback.accept(Language.text("Oyun kolu hazır: ", "Gamepad ready: ") + activeBackendLabel);
            }
        } else {
            available = false;
            activeBackendLabel = errorDetail != null ? errorDetail : Language.text("Kullanılamıyor", "Unavailable");
            if (statusCallback != null) {
                statusCallback.accept(activeBackendLabel);
            }
        }
    }

    private void closeDriver() {
        lx = 0;
        ly = 0;
        rx = 0;
        ry = 0;
        lt = 0;
        rt = 0;
        hx = 0;
        hy = 0;
        pressedButtons.clear();
        if (driver != null) {
            try {
                driver.close();
            } catch (Exception ignored) {
            }
            driver = null;
        }
    }

    private void processPayload(String payload, Consumer<GamepadSnapshot> snapshotCallback) {
        String[] parts = payload.split("\\|");
        if (parts.length == 0) {
            return;
        }
        String kind = parts[0].trim().toUpperCase(Locale.ROOT);
        switch (kind) {
            case "BTN" -> {
                if (parts.length < 3) {
                    return;
                }
                String btn = parts[1].trim().toUpperCase(Locale.ROOT);
                boolean down = "1".equals(parts[2].trim()) || "true".equalsIgnoreCase(parts[2].trim());
                if (down) {
                    pressedButtons.add(btn);
                } else {
                    pressedButtons.remove(btn);
                }
                driver.setButton(btn, down);
            }
            case "AXIS" -> {
                if (parts.length < 7) {
                    return;
                }
                lx = applyDeadzone(clamp(parseIntSafe(parts[1]), -32767, 32767));
                ly = applyDeadzone(clamp(parseIntSafe(parts[2]), -32767, 32767));
                rx = applyDeadzone(clamp(parseIntSafe(parts[3]), -32767, 32767));
                ry = applyDeadzone(clamp(parseIntSafe(parts[4]), -32767, 32767));
                lt = clamp(parseIntSafe(parts[5]), 0, 255);
                rt = clamp(parseIntSafe(parts[6]), 0, 255);
                driver.setAxes(lx, ly, rx, ry, lt, rt);
            }
            case "HAT" -> {
                if (parts.length < 3) {
                    return;
                }
                hx = clamp(parseIntSafe(parts[1]), -1, 1);
                hy = clamp(parseIntSafe(parts[2]), -1, 1);
                driver.setHat(hx, hy);
            }
            case "RESET" -> {
                lx = 0;
                ly = 0;
                rx = 0;
                ry = 0;
                lt = 0;
                rt = 0;
                hx = 0;
                hy = 0;
                for (String btn : new HashSet<>(pressedButtons)) {
                    driver.setButton(btn, false);
                }
                pressedButtons.clear();
                driver.setAxes(0, 0, 0, 0, 0, 0);
                driver.setHat(0, 0);
            }
            default -> {
                return;
            }
        }
        if (snapshotCallback != null) {
            snapshotCallback.accept(new GamepadSnapshot(
                    lx, ly, rx, ry, lt, rt, hx, hy,
                    Collections.unmodifiableSet(new HashSet<>(pressedButtons))
            ));
        }
    }

    private int applyDeadzone(int value) {
        int threshold = (32767 * deadzonePercent) / 100;
        return Math.abs(value) < threshold ? 0 : value;
    }

    private static int clamp(int val, int min, int max) {
        return Math.max(min, Math.min(max, val));
    }

    private static int parseIntSafe(String raw) {
        try {
            return Integer.parseInt(raw.trim());
        } catch (NumberFormatException ex) {
            return 0;
        }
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

    private static boolean detectInitialAvailability() {
        return true;
    }

    private static List<String> vJoyLibraryCandidates() {
        String archDir = ValueLayout.ADDRESS.byteSize() == 8 ? "x64" : "x86";
        java.util.ArrayList<String> list = new java.util.ArrayList<>();
        list.add("vJoyInterface.dll");
        list.add("libs\\vJoyInterface.dll");
        String pf = System.getenv("ProgramFiles");
        if (pf != null && !pf.isBlank()) {
            list.add(pf + "\\vJoy\\" + archDir + "\\vJoyInterface.dll");
        }
        list.add("C:\\Program Files\\vJoy\\" + archDir + "\\vJoyInterface.dll");
        list.add("C:\\Program Files (x86)\\vJoy\\" + archDir + "\\vJoyInterface.dll");
        return list;
    }

    private static boolean isVJoyInstalled() {
        return findWindowsLibrary(vJoyLibraryCandidates()) != null;
    }

    private static boolean isViGEmAvailable() {
        return DirectViGEmBusDriver.isBusPresent()
                || findWindowsLibrary(List.of("ViGEmClient.dll", "libs\\ViGEmClient.dll")) != null;
    }

    private static String detectInitialBackendLabel(DriverMode mode) {
        if (mode == DriverMode.KEYBOARD_MOUSE) {
            return "Klavye & Fare Modu (Sürücüsüz WASD)";
        }
        if (mode == DriverMode.VJOY) {
            if (!isWindows()) {
                return "vJoy yalnızca Windows içindir";
            }
            return isVJoyInstalled()
                    ? "Genel HID Joystick (vJoy hazır)"
                    : "vJoy bulunamadı (vJoy kurulu değil)";
        }
        if (mode == DriverMode.XBOX_DRIVER) {
            if (canUseUinput()) {
                return "Linux Sanal Xbox 360 Kolu (/dev/uinput)";
            }
            if (isWindows()) {
                return isViGEmAvailable()
                        ? "Sanal Xbox 360 (ViGEmBus hazır)"
                        : "ViGEmBus bulunamadı (kurulu değil)";
            }
            return "Xbox sürücüsü kullanılamıyor";
        }
        if (canUseUinput()) {
            return "Otomatik: Linux Sanal Xbox 360 (/dev/uinput)";
        }
        if (isWindows()) {
            if (isVJoyInstalled()) {
                return "Otomatik: Genel HID Joystick (vJoy)";
            }
            if (isViGEmAvailable()) {
                return "Otomatik: Sanal Xbox 360 (ViGEmBus)";
            }
            return "Otomatik: Klavye & Fare Modu (Sürücüsüz)";
        }
        return "Otomatik: Klavye & Fare Modu (Sürücüsüz)";
    }

    private static SymbolLookup loadLibrary(Arena arena, List<String> candidates) {
        for (String name : candidates) {
            try {
                Path p = Path.of(name);
                if (p.isAbsolute()) {
                    if (Files.isRegularFile(p)) {
                        return SymbolLookup.libraryLookup(p, arena);
                    }
                } else {
                    Path local = p.toAbsolutePath();
                    if (Files.isRegularFile(local)) {
                        return SymbolLookup.libraryLookup(local, arena);
                    }
                    Path userCfg = Path.of(System.getProperty("user.home"), ".agabridge", p.getFileName().toString());
                    if (Files.isRegularFile(userCfg)) {
                        return SymbolLookup.libraryLookup(userCfg, arena);
                    }
                    return SymbolLookup.libraryLookup(name, arena);
                }
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    private static String findWindowsLibrary(List<String> candidates) {
        if (!isWindows()) {
            return null;
        }
        try (Arena probe = Arena.ofConfined()) {
            for (String c : candidates) {
                Path p = Path.of(c);
                if (Files.isRegularFile(p) || Files.isRegularFile(Path.of(System.getProperty("user.home"), ".agabridge", p.getFileName().toString()))) {
                    return c;
                }
                if (!p.isAbsolute()) {
                    try {
                        SymbolLookup.libraryLookup(c, probe);
                        return c;
                    } catch (Throwable ignored) {
                    }
                }
            }
        }
        return null;
    }

    private static final class LinuxGamepadDriver implements GamepadDriver {
        private static final int O_WRONLY_NONBLOCK = 1 | 04000;
        private static final long UI_DEV_CREATE = 0x5501L;
        private static final long UI_DEV_DESTROY = 0x5502L;
        private static final long UI_DEV_SETUP = 0x405c5503L;
        private static final long UI_ABS_SETUP = 0x401c5504L;
        private static final long UI_SET_EVBIT = 0x40045564L;
        private static final long UI_SET_KEYBIT = 0x40045565L;
        private static final long UI_SET_ABSBIT = 0x40045567L;

        private static final short EV_SYN = 0;
        private static final short EV_KEY = 1;
        private static final short EV_ABS = 3;
        private static final short SYN_REPORT = 0;

        private static final int ABS_X = 0;
        private static final int ABS_Y = 1;
        private static final int ABS_Z = 2;
        private static final int ABS_RX = 3;
        private static final int ABS_RY = 4;
        private static final int ABS_RZ = 5;
        private static final int ABS_HAT0X = 16;
        private static final int ABS_HAT0Y = 17;

        private static final int BTN_A = 0x130;
        private static final int BTN_B = 0x131;
        private static final int BTN_X = 0x133;
        private static final int BTN_Y = 0x134;
        private static final int BTN_TL = 0x136;
        private static final int BTN_TR = 0x137;
        private static final int BTN_SELECT = 0x13a;
        private static final int BTN_START = 0x13b;
        private static final int BTN_THUMBL = 0x13d;
        private static final int BTN_THUMBR = 0x13e;

        private static final short BUS_USB = 0x03;
        private static final int UINPUT_SETUP_SIZE = 92;
        private static final int UINPUT_ABS_SETUP_SIZE = 28;
        private static final int INPUT_EVENT_SIZE = 24;

        private MethodHandle openFn;
        private MethodHandle ioctlNoArgFn;
        private MethodHandle ioctlIntFn;
        private MethodHandle ioctlPtrFn;
        private MethodHandle writeFn;
        private MethodHandle closeFn;

        private Arena arena;
        private MemorySegment eventBuf;
        private int fd = -1;

        @Override
        public void open() throws Exception {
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
                checkIoctl((int) ioctlIntFn.invokeExact(fd, UI_SET_EVBIT, (int) EV_ABS), "UI_SET_EVBIT(EV_ABS)");

                int[] buttons = {
                        BTN_A, BTN_B, BTN_X, BTN_Y,
                        BTN_TL, BTN_TR, BTN_SELECT, BTN_START, BTN_THUMBL, BTN_THUMBR
                };
                for (int btn : buttons) {
                    checkIoctl((int) ioctlIntFn.invokeExact(fd, UI_SET_KEYBIT, btn), "UI_SET_KEYBIT(" + btn + ")");
                }

                setupAbsAxis(ABS_X, -32767, 32767, 16, 128);
                setupAbsAxis(ABS_Y, -32767, 32767, 16, 128);
                setupAbsAxis(ABS_RX, -32767, 32767, 16, 128);
                setupAbsAxis(ABS_RY, -32767, 32767, 16, 128);
                setupAbsAxis(ABS_Z, 0, 255, 0, 0);
                setupAbsAxis(ABS_RZ, 0, 255, 0, 0);
                setupAbsAxis(ABS_HAT0X, -1, 1, 0, 0);
                setupAbsAxis(ABS_HAT0Y, -1, 1, 0, 0);

                MemorySegment setup = arena.allocate(UINPUT_SETUP_SIZE, 4);
                setup.fill((byte) 0);
                setup.set(ValueLayout.JAVA_SHORT, 0, BUS_USB);
                setup.set(ValueLayout.JAVA_SHORT, 2, (short) 0x045e);
                setup.set(ValueLayout.JAVA_SHORT, 4, (short) 0x028e);
                setup.set(ValueLayout.JAVA_SHORT, 6, (short) 0x0110);
                byte[] nameBytes = "Microsoft X-Box 360 pad".getBytes(StandardCharsets.UTF_8);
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

        private void setupAbsAxis(int code, int min, int max, int fuzz, int flat) throws Throwable {
            checkIoctl((int) ioctlIntFn.invokeExact(fd, UI_SET_ABSBIT, code), "UI_SET_ABSBIT(" + code + ")");
            MemorySegment absSetup = arena.allocate(UINPUT_ABS_SETUP_SIZE, 4);
            absSetup.fill((byte) 0);
            absSetup.set(ValueLayout.JAVA_SHORT, 0, (short) code);
            absSetup.set(ValueLayout.JAVA_INT, 4, 0);
            absSetup.set(ValueLayout.JAVA_INT, 8, min);
            absSetup.set(ValueLayout.JAVA_INT, 12, max);
            absSetup.set(ValueLayout.JAVA_INT, 16, fuzz);
            absSetup.set(ValueLayout.JAVA_INT, 20, flat);
            absSetup.set(ValueLayout.JAVA_INT, 24, 0);
            checkIoctl((int) ioctlPtrFn.invokeExact(fd, UI_ABS_SETUP, absSetup), "UI_ABS_SETUP(" + code + ")");
        }

        @Override
        public void setButton(String name, boolean pressed) {
            int code = mapButtonCode(name);
            if (fd < 0 || code < 0) {
                return;
            }
            emit(EV_KEY, (short) code, pressed ? 1 : 0);
            emit(EV_SYN, SYN_REPORT, 0);
        }

        @Override
        public void setAxes(int lx, int ly, int rx, int ry, int lt, int rt) {
            if (fd < 0) {
                return;
            }
            emit(EV_ABS, (short) ABS_X, lx);
            emit(EV_ABS, (short) ABS_Y, ly);
            emit(EV_ABS, (short) ABS_RX, rx);
            emit(EV_ABS, (short) ABS_RY, ry);
            emit(EV_ABS, (short) ABS_Z, lt);
            emit(EV_ABS, (short) ABS_RZ, rt);
            emit(EV_SYN, SYN_REPORT, 0);
        }

        @Override
        public void setHat(int hx, int hy) {
            if (fd < 0) {
                return;
            }
            emit(EV_ABS, (short) ABS_HAT0X, hx);
            emit(EV_ABS, (short) ABS_HAT0Y, hy);
            emit(EV_SYN, SYN_REPORT, 0);
        }

        @Override
        public void close() {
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
            if (arena != null) {
                arena.close();
                arena = null;
            }
        }

        private void emit(short type, short code, int value) {
            if (fd < 0 || eventBuf == null) {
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

        private static int mapButtonCode(String name) {
            return switch (name) {
                case "A" -> BTN_A;
                case "B" -> BTN_B;
                case "X" -> BTN_X;
                case "Y" -> BTN_Y;
                case "LB" -> BTN_TL;
                case "RB" -> BTN_TR;
                case "BACK" -> BTN_SELECT;
                case "START" -> BTN_START;
                case "L3" -> BTN_THUMBL;
                case "R3" -> BTN_THUMBR;
                default -> -1;
            };
        }

        @Override
        public String backendLabel() {
            return "Linux Sanal Xbox 360 Kolu (/dev/uinput)";
        }

        private static void checkIoctl(int rc, String label) {
            if (rc < 0) {
                throw new IllegalStateException(label + Language.text(" başarısız (rc=", " failed (rc=") + rc + ")");
            }
        }
    }

    /**
     * Windows uzerinde vJoyInterface.dll ile genel HID Joystick kontrolcusu olusturur.
     */
    private static final class VJoyGamepadDriver implements GamepadDriver {
        private static final int VJD_STAT_OWN = 0;
        private static final int VJD_STAT_FREE = 1;
        private static final int HID_USAGE_X = 0x30;
        private static final int HID_USAGE_Y = 0x31;
        private static final int HID_USAGE_Z = 0x32;
        private static final int HID_USAGE_RX = 0x33;
        private static final int HID_USAGE_RY = 0x34;
        private static final int HID_USAGE_RZ = 0x35;

        private Arena arena;
        private int deviceId = 1;
        private MethodHandle vJoyEnabledFn;
        private MethodHandle getVjdStatusFn;
        private MethodHandle acquireVjdFn;
        private MethodHandle relinquishVjdFn;
        private MethodHandle resetVjdFn;
        private MethodHandle setAxisFn;
        private MethodHandle setBtnFn;
        private MethodHandle setDiscPovFn;

        @Override
        public void open() throws Exception {
            arena = Arena.ofShared();
            SymbolLookup vjoy = loadLibrary(arena, vJoyLibraryCandidates());
            if (vjoy == null) {
                close();
                throw new IllegalStateException(Language.text("vJoyInterface.dll bulunamadı", "vJoyInterface.dll not found"));
            }
            try {
                Linker linker = Linker.nativeLinker();
                vJoyEnabledFn = linker.downcallHandle(vjoy.find("vJoyEnabled").orElseThrow(), FunctionDescriptor.of(ValueLayout.JAVA_INT));
                getVjdStatusFn = linker.downcallHandle(vjoy.find("GetVJDStatus").orElseThrow(), FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_INT));
                acquireVjdFn = linker.downcallHandle(vjoy.find("AcquireVJD").orElseThrow(), FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_INT));
                relinquishVjdFn = linker.downcallHandle(vjoy.find("RelinquishVJD").orElseThrow(), FunctionDescriptor.ofVoid(ValueLayout.JAVA_INT));
                resetVjdFn = linker.downcallHandle(vjoy.find("ResetVJD").orElseThrow(), FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_INT));
                setAxisFn = linker.downcallHandle(vjoy.find("SetAxis").orElseThrow(), FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT));
                setBtnFn = linker.downcallHandle(vjoy.find("SetBtn").orElseThrow(), FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_BYTE));
                setDiscPovFn = linker.downcallHandle(vjoy.find("SetDiscPov").orElseThrow(), FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_BYTE));

                if ((int) vJoyEnabledFn.invokeExact() == 0) {
                    throw new IllegalStateException(Language.text("vJoy sürücüsü etkin değil", "vJoy driver disabled"));
                }
                int selected = -1;
                for (int id = 1; id <= 16; id++) {
                    int stat = (int) getVjdStatusFn.invokeExact(id);
                    if (stat == VJD_STAT_FREE || stat == VJD_STAT_OWN) {
                        selected = id;
                        break;
                    }
                }
                if (selected < 0) {
                    throw new IllegalStateException(Language.text("Boşta vJoy cihazı yok", "No available vJoy device"));
                }
                deviceId = selected;
                if ((int) acquireVjdFn.invokeExact(deviceId) == 0) {
                    throw new IllegalStateException("vJoy #" + deviceId + Language.text(" alınamadı", " could not be acquired"));
                }
                int ignored = (int) resetVjdFn.invokeExact(deviceId);
                setAxes(0, 0, 0, 0, 0, 0);
                setHat(0, 0);
            } catch (Throwable t) {
                close();
                if (t instanceof Exception ex) {
                    throw ex;
                }
                throw new IllegalStateException(t);
            }
        }

        @Override
        public void setButton(String name, boolean pressed) {
            int btnIdx = switch (name) {
                case "A" -> 1;
                case "B" -> 2;
                case "X" -> 3;
                case "Y" -> 4;
                case "LB" -> 5;
                case "RB" -> 6;
                case "BACK" -> 7;
                case "START" -> 8;
                case "L3" -> 9;
                case "R3" -> 10;
                default -> -1;
            };
            if (btnIdx < 0 || setBtnFn == null) {
                return;
            }
            try {
                int ignored = (int) setBtnFn.invokeExact(pressed ? 1 : 0, deviceId, (byte) btnIdx);
            } catch (Throwable ignored) {
            }
        }

        @Override
        public void setAxes(int lx, int ly, int rx, int ry, int lt, int rt) {
            if (setAxisFn == null) {
                return;
            }
            try {
                int ignored1 = (int) setAxisFn.invokeExact(scaleSignedAxis(lx), deviceId, HID_USAGE_X);
                int ignored2 = (int) setAxisFn.invokeExact(scaleSignedAxis(ly), deviceId, HID_USAGE_Y);
                int ignored3 = (int) setAxisFn.invokeExact(scaleSignedAxis(rx), deviceId, HID_USAGE_RX);
                int ignored4 = (int) setAxisFn.invokeExact(scaleSignedAxis(ry), deviceId, HID_USAGE_RY);
                int ignored5 = (int) setAxisFn.invokeExact(scaleTrigger(lt), deviceId, HID_USAGE_Z);
                int ignored6 = (int) setAxisFn.invokeExact(scaleTrigger(rt), deviceId, HID_USAGE_RZ);
            } catch (Throwable ignored) {
            }
        }

        @Override
        public void setHat(int hx, int hy) {
            if (setDiscPovFn == null) {
                return;
            }
            int dir = -1;
            if (hy < 0) dir = 0;
            else if (hx > 0) dir = 1;
            else if (hy > 0) dir = 2;
            else if (hx < 0) dir = 3;
            try {
                int ignored = (int) setDiscPovFn.invokeExact(dir, deviceId, (byte) 1);
            } catch (Throwable ignored) {
            }
        }

        @Override
        public void close() {
            if (relinquishVjdFn != null) {
                try {
                    relinquishVjdFn.invokeExact(deviceId);
                } catch (Throwable ignored) {
                }
            }
            relinquishVjdFn = null;
            setAxisFn = null;
            setBtnFn = null;
            setDiscPovFn = null;
            if (arena != null) {
                arena.close();
                arena = null;
            }
        }

        @Override
        public String backendLabel() {
            return Language.text("Windows Genel HID Joystick (vJoy #", "Windows generic HID joystick (vJoy #") + deviceId + ")";
        }

        private static int scaleSignedAxis(int val) {
            double norm = (val + 32767.0) / 65534.0;
            return Math.max(1, Math.min(32768, (int) Math.round(norm * 32767.0) + 1));
        }

        private static int scaleTrigger(int val) {
            return Math.max(1, Math.min(32768, 1 + (val * 32767) / 255));
        }
    }

    /**
     * Windows uzerinde harici ViGEmClient.dll olmadan SetupAPI + DeviceIoControl ile
     * dogrudan ViGEmBus cekirdek surucusune baglanip sanal Xbox 360 kolu olusturur.
     */
    private static final class DirectViGEmBusDriver implements GamepadDriver {
        private static final int DIGCF_PRESENT = 0x00000002;
        private static final int DIGCF_DEVICEINTERFACE = 0x00000010;
        private static final int GENERIC_READ_WRITE = 0xC0000000;
        private static final int FILE_SHARE_READ_WRITE = 0x00000003;
        private static final int OPEN_EXISTING = 3;
        private static final int FILE_FLAGS_VIGEM = 0x00000080 | 0x20000000 | 0x80000000 | 0x40000000;
        private static final int ERROR_IO_PENDING = 997;

        private static final int IOCTL_VIGEM_PLUGIN_TARGET = 0x002AA004;
        private static final int IOCTL_VIGEM_UNPLUG_TARGET = 0x002AA008;
        private static final int IOCTL_VIGEM_CHECK_VERSION = 0x002AA00C;
        private static final int IOCTL_XUSB_SUBMIT_REPORT = 0x002AA808;
        private static final int VIGEM_COMMON_VERSION = 0x0001;
        private static final int VIGEM_TARGET_XBOX360_WIRED = 0;

        private Arena arena;
        private MemorySegment busHandle = MemorySegment.NULL;
        private MemorySegment ioEvent = MemorySegment.NULL;
        private MemorySegment overlapped;
        private MemorySegment bytesReturned;
        private MemorySegment callState;
        private MemorySegment reportBuf;
        private int serialNo = -1;

        private MethodHandle deviceIoControlFn;
        private MethodHandle getOverlappedResultFn;
        private MethodHandle closeHandleFn;
        private long lastErrorOffset;

        private int buttonsMask = 0;
        private int dpadMask = 0;
        private int curLx, curLy, curRx, curRy, curLt, curRt;

        static boolean isBusPresent() {
            if (!isWindows()) {
                return false;
            }
            try (Arena probe = Arena.ofConfined()) {
                return findDevicePath(probe) != null;
            } catch (Throwable ignored) {
                return false;
            }
        }

        private static MemorySegment allocateViGEmGuid(Arena targetArena) {
            // GUID_DEVINTERFACE_BUSENUM_VIGEM = {96E42B22-F5E9-42F8-B043-ED0F932F014F}
            MemorySegment guid = targetArena.allocate(16, 4);
            guid.set(ValueLayout.JAVA_INT, 0, 0x96E42B22);
            guid.set(ValueLayout.JAVA_SHORT, 4, (short) 0xF5E9);
            guid.set(ValueLayout.JAVA_SHORT, 6, (short) 0x42F8);
            byte[] d4 = {
                    (byte) 0xB0, (byte) 0x43, (byte) 0xED, (byte) 0x0F,
                    (byte) 0x93, (byte) 0x2F, (byte) 0x01, (byte) 0x4F
            };
            MemorySegment.copy(d4, 0, guid, ValueLayout.JAVA_BYTE, 8, 8);
            return guid;
        }

        private static MemorySegment findDevicePath(Arena targetArena) throws Throwable {
            SymbolLookup setupApi = SymbolLookup.libraryLookup("setupapi.dll", Arena.global());
            Linker linker = Linker.nativeLinker();

            MethodHandle getClassDevs = linker.downcallHandle(
                    setupApi.find("SetupDiGetClassDevsW").orElseThrow(),
                    FunctionDescriptor.of(ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.JAVA_INT)
            );
            MethodHandle enumInterfaces = linker.downcallHandle(
                    setupApi.find("SetupDiEnumDeviceInterfaces").orElseThrow(),
                    FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.ADDRESS)
            );
            MethodHandle getDetail = linker.downcallHandle(
                    setupApi.find("SetupDiGetDeviceInterfaceDetailW").orElseThrow(),
                    FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS)
            );
            MethodHandle destroyList = linker.downcallHandle(
                    setupApi.find("SetupDiDestroyDeviceInfoList").orElseThrow(),
                    FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS)
            );

            MemorySegment guid = allocateViGEmGuid(targetArena);
            MemorySegment devInfo = (MemorySegment) getClassDevs.invokeExact(
                    guid, MemorySegment.NULL, MemorySegment.NULL, DIGCF_PRESENT | DIGCF_DEVICEINTERFACE
            );
            if (isInvalidHandle(devInfo)) {
                return null;
            }
            try {
                boolean is64 = ValueLayout.ADDRESS.byteSize() == 8;
                int ifDataSize = is64 ? 32 : 28;
                MemorySegment ifData = targetArena.allocate(ifDataSize, 8);
                ifData.fill((byte) 0);
                ifData.set(ValueLayout.JAVA_INT, 0, ifDataSize);

                int found = (int) enumInterfaces.invokeExact(devInfo, MemorySegment.NULL, guid, 0, ifData);
                if (found == 0) {
                    return null;
                }

                MemorySegment reqSizeSeg = targetArena.allocate(ValueLayout.JAVA_INT);
                reqSizeSeg.set(ValueLayout.JAVA_INT, 0, 0);
                int ignoredProbe = (int) getDetail.invokeExact(
                        devInfo, ifData, MemorySegment.NULL, 0, reqSizeSeg, MemorySegment.NULL
                );
                int requiredSize = reqSizeSeg.get(ValueLayout.JAVA_INT, 0);
                if (requiredSize <= 6 || requiredSize > 65536) {
                    return null;
                }

                MemorySegment detailBuf = targetArena.allocate(requiredSize, 8);
                detailBuf.fill((byte) 0);
                detailBuf.set(ValueLayout.JAVA_INT, 0, is64 ? 8 : 6);
                int ok = (int) getDetail.invokeExact(
                        devInfo, ifData, detailBuf, requiredSize, MemorySegment.NULL, MemorySegment.NULL
                );
                if (ok == 0) {
                    return null;
                }
                return detailBuf.asSlice(4);
            } finally {
                int ignoredDestroy = (int) destroyList.invokeExact(devInfo);
            }
        }

        private static boolean isInvalidHandle(MemorySegment handle) {
            return handle == null || handle.address() == 0L || handle.address() == -1L;
        }

        @Override
        public void open() throws Exception {
            arena = Arena.ofShared();
            try {
                MemorySegment devicePath = findDevicePath(arena);
                if (devicePath == null) {
                    throw new IllegalStateException(Language.text("ViGEmBus sürücüsü bulunamadı", "ViGEmBus driver missing"));
                }

                SymbolLookup kernel32 = SymbolLookup.libraryLookup("kernel32.dll", Arena.global());
                Linker linker = Linker.nativeLinker();
                Linker.Option captureLastError = Linker.Option.captureCallState("GetLastError");
                MemoryLayout callStateLayout = Linker.Option.captureStateLayout();
                lastErrorOffset = callStateLayout.byteOffset(MemoryLayout.PathElement.groupElement("GetLastError"));
                callState = arena.allocate(callStateLayout);

                MethodHandle createFileFn = linker.downcallHandle(
                        kernel32.find("CreateFileW").orElseThrow(),
                        FunctionDescriptor.of(
                                ValueLayout.ADDRESS,
                                ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                                ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.ADDRESS
                        )
                );
                MethodHandle createEventFn = linker.downcallHandle(
                        kernel32.find("CreateEventW").orElseThrow(),
                        FunctionDescriptor.of(
                                ValueLayout.ADDRESS,
                                ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.ADDRESS
                        )
                );
                deviceIoControlFn = linker.downcallHandle(
                        kernel32.find("DeviceIoControl").orElseThrow(),
                        FunctionDescriptor.of(
                                ValueLayout.JAVA_INT,
                                ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                                ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                                ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                                ValueLayout.ADDRESS, ValueLayout.ADDRESS
                        ),
                        captureLastError
                );
                getOverlappedResultFn = linker.downcallHandle(
                        kernel32.find("GetOverlappedResult").orElseThrow(),
                        FunctionDescriptor.of(
                                ValueLayout.JAVA_INT,
                                ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.JAVA_INT
                        )
                );
                closeHandleFn = linker.downcallHandle(
                        kernel32.find("CloseHandle").orElseThrow(),
                        FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS)
                );

                busHandle = (MemorySegment) createFileFn.invokeExact(
                        devicePath,
                        GENERIC_READ_WRITE,
                        FILE_SHARE_READ_WRITE,
                        MemorySegment.NULL,
                        OPEN_EXISTING,
                        FILE_FLAGS_VIGEM,
                        MemorySegment.NULL
                );
                if (isInvalidHandle(busHandle)) {
                    throw new IllegalStateException(Language.text("ViGEmBus aygıtı açılamadı", "Cannot open ViGEmBus device"));
                }

                ioEvent = (MemorySegment) createEventFn.invokeExact(MemorySegment.NULL, 1, 0, MemorySegment.NULL);
                if (isInvalidHandle(ioEvent)) {
                    throw new IllegalStateException(Language.text("ViGEmBus olay nesnesi oluşturulamadı", "Cannot create ViGEmBus event"));
                }

                boolean is64 = ValueLayout.ADDRESS.byteSize() == 8;
                overlapped = arena.allocate(is64 ? 32 : 20, 8);
                bytesReturned = arena.allocate(ValueLayout.JAVA_INT);

                MemorySegment verBuf = arena.allocate(8, 4);
                verBuf.set(ValueLayout.JAVA_INT, 0, 8);
                verBuf.set(ValueLayout.JAVA_INT, 4, VIGEM_COMMON_VERSION);
                if (!sendIoctl(IOCTL_VIGEM_CHECK_VERSION, verBuf, 8)) {
                    throw new IllegalStateException(Language.text("ViGEmBus sürüm doğrulaması başarısız", "ViGEmBus version check failed"));
                }

                MemorySegment pluginBuf = arena.allocate(16, 4);
                int pluggedSerial = -1;
                for (int candidate = 1; candidate <= 16; candidate++) {
                    pluginBuf.fill((byte) 0);
                    pluginBuf.set(ValueLayout.JAVA_INT, 0, 16);
                    pluginBuf.set(ValueLayout.JAVA_INT, 4, candidate);
                    pluginBuf.set(ValueLayout.JAVA_INT, 8, VIGEM_TARGET_XBOX360_WIRED);
                    pluginBuf.set(ValueLayout.JAVA_SHORT, 12, (short) 0x045E);
                    pluginBuf.set(ValueLayout.JAVA_SHORT, 14, (short) 0x028E);
                    if (sendIoctl(IOCTL_VIGEM_PLUGIN_TARGET, pluginBuf, 16)) {
                        pluggedSerial = candidate;
                        break;
                    }
                }
                if (pluggedSerial < 0) {
                    throw new IllegalStateException(Language.text("Sanal Xbox 360 hedefi eklenemedi", "Cannot add virtual Xbox 360 target"));
                }
                serialNo = pluggedSerial;
                reportBuf = arena.allocate(20, 4);
                submitReport();
            } catch (Throwable t) {
                close();
                if (t instanceof Exception ex) {
                    throw ex;
                }
                throw new IllegalStateException(t);
            }
        }

        private boolean sendIoctl(int ioctlCode, MemorySegment inBuf, int inSize) {
            if (deviceIoControlFn == null || isInvalidHandle(busHandle) || overlapped == null) {
                return false;
            }
            try {
                boolean is64 = ValueLayout.ADDRESS.byteSize() == 8;
                overlapped.fill((byte) 0);
                overlapped.set(ValueLayout.ADDRESS, is64 ? 24 : 16, ioEvent);
                bytesReturned.set(ValueLayout.JAVA_INT, 0, 0);

                int ok = (int) deviceIoControlFn.invokeExact(
                        callState,
                        busHandle,
                        ioctlCode,
                        inBuf,
                        inSize,
                        MemorySegment.NULL,
                        0,
                        bytesReturned,
                        overlapped
                );
                if (ok != 0) {
                    return true;
                }
                int lastErr = callState.get(ValueLayout.JAVA_INT, lastErrorOffset);
                if (lastErr == ERROR_IO_PENDING) {
                    int ovOk = (int) getOverlappedResultFn.invokeExact(busHandle, overlapped, bytesReturned, 1);
                    return ovOk != 0;
                }
                return false;
            } catch (Throwable ignored) {
                return false;
            }
        }

        @Override
        public void setButton(String name, boolean pressed) {
            int bit = switch (name) {
                case "A" -> 0x1000;
                case "B" -> 0x2000;
                case "X" -> 0x4000;
                case "Y" -> 0x8000;
                case "LB" -> 0x0100;
                case "RB" -> 0x0200;
                case "START" -> 0x0010;
                case "BACK" -> 0x0020;
                case "L3" -> 0x0040;
                case "R3" -> 0x0080;
                default -> 0;
            };
            if (bit == 0) {
                return;
            }
            if (pressed) {
                buttonsMask |= bit;
            } else {
                buttonsMask &= ~bit;
            }
            submitReport();
        }

        @Override
        public void setAxes(int lx, int ly, int rx, int ry, int lt, int rt) {
            this.curLx = lx;
            this.curLy = -ly;
            this.curRx = rx;
            this.curRy = -ry;
            this.curLt = lt;
            this.curRt = rt;
            submitReport();
        }

        @Override
        public void setHat(int hx, int hy) {
            int mask = 0;
            if (hy < 0) mask |= 0x0001;
            if (hy > 0) mask |= 0x0002;
            if (hx < 0) mask |= 0x0004;
            if (hx > 0) mask |= 0x0008;
            this.dpadMask = mask;
            submitReport();
        }

        private void submitReport() {
            if (reportBuf == null || serialNo < 0) {
                return;
            }
            reportBuf.set(ValueLayout.JAVA_INT, 0, 20);
            reportBuf.set(ValueLayout.JAVA_INT, 4, serialNo);
            reportBuf.set(ValueLayout.JAVA_SHORT, 8, (short) (buttonsMask | dpadMask));
            reportBuf.set(ValueLayout.JAVA_BYTE, 10, (byte) curLt);
            reportBuf.set(ValueLayout.JAVA_BYTE, 11, (byte) curRt);
            reportBuf.set(ValueLayout.JAVA_SHORT, 12, (short) curLx);
            reportBuf.set(ValueLayout.JAVA_SHORT, 14, (short) curLy);
            reportBuf.set(ValueLayout.JAVA_SHORT, 16, (short) curRx);
            reportBuf.set(ValueLayout.JAVA_SHORT, 18, (short) curRy);
            sendIoctl(IOCTL_XUSB_SUBMIT_REPORT, reportBuf, 20);
        }

        @Override
        public void close() {
            if (serialNo >= 0 && arena != null && !isInvalidHandle(busHandle)) {
                try {
                    MemorySegment unplugBuf = arena.allocate(8, 4);
                    unplugBuf.set(ValueLayout.JAVA_INT, 0, 8);
                    unplugBuf.set(ValueLayout.JAVA_INT, 4, serialNo);
                    sendIoctl(IOCTL_VIGEM_UNPLUG_TARGET, unplugBuf, 8);
                } catch (Throwable ignored) {
                }
                serialNo = -1;
            }
            if (closeHandleFn != null) {
                if (!isInvalidHandle(ioEvent)) {
                    try {
                        int ignored = (int) closeHandleFn.invokeExact(ioEvent);
                    } catch (Throwable ignored) {
                    }
                    ioEvent = MemorySegment.NULL;
                }
                if (!isInvalidHandle(busHandle)) {
                    try {
                        int ignored = (int) closeHandleFn.invokeExact(busHandle);
                    } catch (Throwable ignored) {
                    }
                    busHandle = MemorySegment.NULL;
                }
            }
            deviceIoControlFn = null;
            reportBuf = null;
            if (arena != null) {
                arena.close();
                arena = null;
            }
        }

        @Override
        public String backendLabel() {
            return Language.text("Windows Sanal Xbox 360 (ViGEmBus #", "Windows virtual Xbox 360 (ViGEmBus #") + serialNo + ")";
        }
    }

    /**
     * Windows uzerinde ViGEmClient.dll ile sanal Xbox 360 kontrolcusu olusturur.
     */
    private static final class ViGEmGamepadDriver implements GamepadDriver {
        private static final int VIGEM_ERROR_NONE = 0x20000000;
        private static final GroupLayout XUSB_REPORT_LAYOUT = MemoryLayout.structLayout(
                ValueLayout.JAVA_SHORT,
                ValueLayout.JAVA_BYTE,
                ValueLayout.JAVA_BYTE,
                ValueLayout.JAVA_SHORT,
                ValueLayout.JAVA_SHORT,
                ValueLayout.JAVA_SHORT,
                ValueLayout.JAVA_SHORT
        );

        private Arena arena;
        private MemorySegment client = MemorySegment.NULL;
        private MemorySegment target = MemorySegment.NULL;
        private MemorySegment reportBuf;

        private MethodHandle allocFn;
        private MethodHandle freeFn;
        private MethodHandle connectFn;
        private MethodHandle disconnectFn;
        private MethodHandle targetAllocFn;
        private MethodHandle targetFreeFn;
        private MethodHandle targetAddFn;
        private MethodHandle targetRemoveFn;
        private MethodHandle updateFn;

        private int buttonsMask = 0;
        private int dpadMask = 0;
        private int curLx, curLy, curRx, curRy, curLt, curRt;

        @Override
        public void open() throws Exception {
            arena = Arena.ofShared();
            SymbolLookup vigem = loadLibrary(arena, List.of(
                    "ViGEmClient.dll",
                    "libs\\ViGEmClient.dll"
            ));
            if (vigem == null) {
                close();
                throw new IllegalStateException(Language.text("ViGEmClient.dll bulunamadı", "ViGEmClient.dll not found"));
            }
            try {
                Linker linker = Linker.nativeLinker();
                allocFn = linker.downcallHandle(vigem.find("vigem_alloc").orElseThrow(), FunctionDescriptor.of(ValueLayout.ADDRESS));
                freeFn = linker.downcallHandle(vigem.find("vigem_free").orElseThrow(), FunctionDescriptor.ofVoid(ValueLayout.ADDRESS));
                connectFn = linker.downcallHandle(vigem.find("vigem_connect").orElseThrow(), FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS));
                disconnectFn = linker.downcallHandle(vigem.find("vigem_disconnect").orElseThrow(), FunctionDescriptor.ofVoid(ValueLayout.ADDRESS));
                targetAllocFn = linker.downcallHandle(vigem.find("vigem_target_x360_alloc").orElseThrow(), FunctionDescriptor.of(ValueLayout.ADDRESS));
                targetFreeFn = linker.downcallHandle(vigem.find("vigem_target_free").orElseThrow(), FunctionDescriptor.ofVoid(ValueLayout.ADDRESS));
                targetAddFn = linker.downcallHandle(vigem.find("vigem_target_add").orElseThrow(), FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS));
                targetRemoveFn = linker.downcallHandle(vigem.find("vigem_target_remove").orElseThrow(), FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS));
                updateFn = linker.downcallHandle(vigem.find("vigem_target_x360_update").orElseThrow(), FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS, XUSB_REPORT_LAYOUT));

                client = (MemorySegment) allocFn.invokeExact();
                if (client == null || client.address() == 0L) {
                    throw new IllegalStateException(Language.text("vigem_alloc başarısız", "vigem_alloc failed"));
                }
                int connErr = (int) connectFn.invokeExact(client);
                if (connErr != VIGEM_ERROR_NONE) {
                    throw new IllegalStateException(Language.text("ViGEmBus sürücüsüne bağlanılamadı (0x", "Cannot connect to ViGEmBus driver (0x") + Integer.toHexString(connErr) + ")");
                }
                target = (MemorySegment) targetAllocFn.invokeExact();
                if (target == null || target.address() == 0L) {
                    throw new IllegalStateException(Language.text("vigem_target_x360_alloc başarısız", "vigem_target_x360_alloc failed"));
                }
                int addErr = (int) targetAddFn.invokeExact(client, target);
                if (addErr != VIGEM_ERROR_NONE) {
                    throw new IllegalStateException(Language.text("Sanal Xbox 360 eklenemedi (0x", "Cannot add virtual Xbox 360 (0x") + Integer.toHexString(addErr) + ")");
                }
                reportBuf = arena.allocate(XUSB_REPORT_LAYOUT);
                submitReport();
            } catch (Throwable t) {
                close();
                if (t instanceof Exception ex) {
                    throw ex;
                }
                throw new IllegalStateException(t);
            }
        }

        @Override
        public void setButton(String name, boolean pressed) {
            int bit = switch (name) {
                case "A" -> 0x1000;
                case "B" -> 0x2000;
                case "X" -> 0x4000;
                case "Y" -> 0x8000;
                case "LB" -> 0x0100;
                case "RB" -> 0x0200;
                case "START" -> 0x0010;
                case "BACK" -> 0x0020;
                case "L3" -> 0x0040;
                case "R3" -> 0x0080;
                default -> 0;
            };
            if (bit == 0) {
                return;
            }
            if (pressed) {
                buttonsMask |= bit;
            } else {
                buttonsMask &= ~bit;
            }
            submitReport();
        }

        @Override
        public void setAxes(int lx, int ly, int rx, int ry, int lt, int rt) {
            this.curLx = lx;
            this.curLy = -ly;
            this.curRx = rx;
            this.curRy = -ry;
            this.curLt = lt;
            this.curRt = rt;
            submitReport();
        }

        @Override
        public void setHat(int hx, int hy) {
            int mask = 0;
            if (hy < 0) mask |= 0x0001;
            if (hy > 0) mask |= 0x0002;
            if (hx < 0) mask |= 0x0004;
            if (hx > 0) mask |= 0x0008;
            this.dpadMask = mask;
            submitReport();
        }

        private void submitReport() {
            if (updateFn == null || client.address() == 0L || target.address() == 0L || reportBuf == null) {
                return;
            }
            reportBuf.set(ValueLayout.JAVA_SHORT, 0, (short) (buttonsMask | dpadMask));
            reportBuf.set(ValueLayout.JAVA_BYTE, 2, (byte) curLt);
            reportBuf.set(ValueLayout.JAVA_BYTE, 3, (byte) curRt);
            reportBuf.set(ValueLayout.JAVA_SHORT, 4, (short) curLx);
            reportBuf.set(ValueLayout.JAVA_SHORT, 6, (short) curLy);
            reportBuf.set(ValueLayout.JAVA_SHORT, 8, (short) curRx);
            reportBuf.set(ValueLayout.JAVA_SHORT, 10, (short) curRy);
            try {
                int ignored = (int) updateFn.invokeExact(client, target, reportBuf);
            } catch (Throwable ignored) {
            }
        }

        @Override
        public void close() {
            if (client != null && client.address() != 0L) {
                if (target != null && target.address() != 0L) {
                    try {
                        if (targetRemoveFn != null) {
                            int ignored = (int) targetRemoveFn.invokeExact(client, target);
                        }
                    } catch (Throwable ignored) {
                    }
                    try {
                        if (targetFreeFn != null) {
                            targetFreeFn.invokeExact(target);
                        }
                    } catch (Throwable ignored) {
                    }
                    target = MemorySegment.NULL;
                }
                try {
                    if (disconnectFn != null) {
                        disconnectFn.invokeExact(client);
                    }
                } catch (Throwable ignored) {
                }
                try {
                    if (freeFn != null) {
                        freeFn.invokeExact(client);
                    }
                } catch (Throwable ignored) {
                }
                client = MemorySegment.NULL;
            }
            updateFn = null;
            if (arena != null) {
                arena.close();
                arena = null;
            }
        }

        @Override
        public String backendLabel() {
            return Language.text("Windows Sanal Xbox 360 (ViGEmBus)", "Windows virtual Xbox 360 (ViGEmBus)");
        }
    }

    /**
     * Hicbir harici surucu kurulumu gerektirmeden Oyun Kolu girdilerini Klavye (WASD) ve Fareye cevirir.
     */
    private static final class KeyboardMouseGamepadDriver implements GamepadDriver {
        private final Object driverLock = new Object();
        private volatile RemoteMouseService.InputDriver input;
        private ScheduledExecutorService lookTicker;
        private ScheduledFuture<?> lookTask;
        private final Map<String, Boolean> keyStates = new HashMap<>();
        private boolean ltDown = false;
        private boolean rtDown = false;
        private volatile int lookX = 0;
        private volatile int lookY = 0;
        private double remX = 0.0;
        private double remY = 0.0;

        @Override
        public void open() throws Exception {
            synchronized (driverLock) {
                input = RemoteMouseService.openBestInputDriver();
            }
            lookTicker = Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "agabridge-gamepad-km-look");
                t.setDaemon(true);
                return t;
            });
            lookTask = lookTicker.scheduleAtFixedRate(this::tickRightStickLook, 16, 16, TimeUnit.MILLISECONDS);
        }

        @Override
        public void setButton(String name, boolean pressed) {
            String mapped = switch (name) {
                case "A" -> "SPACE";
                case "B" -> "CTRL";
                case "X" -> "E";
                case "Y" -> "R";
                case "LB" -> "Q";
                case "RB" -> "F";
                case "START" -> "ESC";
                case "BACK" -> "TAB";
                case "L3" -> "SHIFT";
                case "R3" -> "V";
                default -> null;
            };
            if (mapped != null) {
                synchronized (driverLock) {
                    updateKeyHold(mapped, pressed);
                }
            }
        }

        @Override
        public void setAxes(int lx, int ly, int rx, int ry, int lt, int rt) {
            int stickThresh = 9500;
            this.lookX = rx;
            this.lookY = ry;

            synchronized (driverLock) {
                updateKeyHold("W", ly < -stickThresh);
                updateKeyHold("S", ly > stickThresh);
                updateKeyHold("A", lx < -stickThresh);
                updateKeyHold("D", lx > stickThresh);

                boolean nextLt = lt >= 64;
                if (nextLt != ltDown) {
                    ltDown = nextLt;
                    if (input != null) {
                        if (nextLt) input.buttonDown("RIGHT");
                        else input.buttonUp("RIGHT");
                    }
                }
                boolean nextRt = rt >= 64;
                if (nextRt != rtDown) {
                    rtDown = nextRt;
                    if (input != null) {
                        if (nextRt) input.buttonDown("LEFT");
                        else input.buttonUp("LEFT");
                    }
                }
            }
        }

        @Override
        public void setHat(int hx, int hy) {
            synchronized (driverLock) {
                updateKeyHold("UP", hy < 0);
                updateKeyHold("DOWN", hy > 0);
                updateKeyHold("LEFT", hx < 0);
                updateKeyHold("RIGHT", hx > 0);
            }
        }

        private void tickRightStickLook() {
            int rx = lookX;
            int ry = lookY;
            if (rx == 0 && ry == 0) {
                remX = 0.0;
                remY = 0.0;
                return;
            }
            double vx = (rx / 32767.0) * 14.0 + remX;
            double vy = (ry / 32767.0) * 14.0 + remY;
            int dx = (int) Math.round(vx);
            int dy = (int) Math.round(vy);
            remX = vx - dx;
            remY = vy - dy;
            if (dx != 0 || dy != 0) {
                synchronized (driverLock) {
                    if (input != null) {
                        input.move(dx, dy);
                    }
                }
            }
        }

        private void updateKeyHold(String keyName, boolean down) {
            boolean prev = keyStates.getOrDefault(keyName, false);
            if (prev == down || input == null) {
                return;
            }
            keyStates.put(keyName, down);
            input.setKeyHold(keyName, down);
        }

        @Override
        public void close() {
            lookX = 0;
            lookY = 0;
            if (lookTask != null) {
                lookTask.cancel(false);
                lookTask = null;
            }
            if (lookTicker != null) {
                lookTicker.shutdownNow();
                try {
                    lookTicker.awaitTermination(500, TimeUnit.MILLISECONDS);
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                }
                lookTicker = null;
            }
            synchronized (driverLock) {
                if (input != null) {
                    for (Map.Entry<String, Boolean> entry : keyStates.entrySet()) {
                        if (Boolean.TRUE.equals(entry.getValue())) {
                            input.setKeyHold(entry.getKey(), false);
                        }
                    }
                    keyStates.clear();
                    if (ltDown) {
                        input.buttonUp("RIGHT");
                        ltDown = false;
                    }
                    if (rtDown) {
                        input.buttonUp("LEFT");
                        rtDown = false;
                    }
                    input.close();
                    input = null;
                }
            }
        }

        @Override
        public String backendLabel() {
            return "Klavye & Fare Modu (Sürücüsüz • WASD + Fare)";
        }
    }
}
