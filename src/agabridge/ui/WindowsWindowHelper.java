package agabridge.ui;

import java.awt.Component;
import java.awt.Window;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import javax.swing.JFrame;

/**
 * Windows 10/11 uzerinde cercevesiz pencerelere dogal koyu tema, yuvarlatilmis koseler,
 * gorev cubugundan kucultme/geri yukleme (WS_MINIMIZEBOX), akici yerel tasima (WM_NCLBUTTONDOWN)
 * ve guvenilir odak alma (SetForegroundWindow) kazandirir.
 * Linux ve diger isletim sistemlerinde sessizce pas gecilir.
 */
final class WindowsWindowHelper {
    private static final int DWMWA_USE_IMMERSIVE_DARK_MODE_LEGACY = 19;
    private static final int DWMWA_USE_IMMERSIVE_DARK_MODE = 20;
    private static final int DWMWA_WINDOW_CORNER_PREFERENCE = 33;
    private static final int DWMWA_BORDER_COLOR = 34;

    private static final int DWMWCP_DONOTROUND = 1;
    private static final int DWMWCP_ROUND = 2;

    private static final int GWL_STYLE = -16;
    private static final long WS_MINIMIZEBOX = 0x00020000L;
    private static final long WS_SYSMENU = 0x00080000L;

    private static final int SWP_NOSIZE = 0x0001;
    private static final int SWP_NOMOVE = 0x0002;
    private static final int SWP_NOZORDER = 0x0004;
    private static final int SWP_NOACTIVATE = 0x0010;
    private static final int SWP_FRAMECHANGED = 0x0020;

    private static final int WM_NCLBUTTONDOWN = 0x00A1;
    private static final long HTCAPTION = 2L;

    // BGR formatinda Theme.BORDER_SUBTLE (RGB 36, 36, 41 -> 0x00292424)
    private static final int DARK_BORDER_COLORREF = 0x00292424;

    private static final boolean WINDOWS;
    private static final boolean IS_64_BIT;
    private static final MethodHandle DWM_SET_WINDOW_ATTRIBUTE;
    private static final MethodHandle GET_WINDOW_LONG;
    private static final MethodHandle SET_WINDOW_LONG;
    private static final MethodHandle SET_WINDOW_POS;
    private static final MethodHandle FIND_WINDOW_W;
    private static final MethodHandle GET_WINDOW_THREAD_PROCESS_ID;
    private static final MethodHandle SET_FOREGROUND_WINDOW;
    private static final MethodHandle RELEASE_CAPTURE;
    private static final MethodHandle POST_MESSAGE_W;

    static {
        boolean win = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
        boolean is64 = ValueLayout.ADDRESS.byteSize() == 8;
        MethodHandle dwmSet = null;
        MethodHandle getLong = null;
        MethodHandle setLong = null;
        MethodHandle setPos = null;
        MethodHandle findWin = null;
        MethodHandle getWinPid = null;
        MethodHandle setForeground = null;
        MethodHandle releaseCapture = null;
        MethodHandle postMsg = null;

        if (win) {
            try {
                Linker linker = Linker.nativeLinker();
                SymbolLookup user32 = SymbolLookup.libraryLookup("user32.dll", Arena.global());
                SymbolLookup dwmapi = SymbolLookup.libraryLookup("dwmapi.dll", Arena.global());

                dwmSet = linker.downcallHandle(
                        dwmapi.find("DwmSetWindowAttribute").orElseThrow(),
                        FunctionDescriptor.of(
                                ValueLayout.JAVA_INT,
                                ValueLayout.ADDRESS,
                                ValueLayout.JAVA_INT,
                                ValueLayout.ADDRESS,
                                ValueLayout.JAVA_INT
                        )
                );

                String getLongName = is64 ? "GetWindowLongPtrW" : "GetWindowLongW";
                String setLongName = is64 ? "SetWindowLongPtrW" : "SetWindowLongW";
                ValueLayout ptrLayout = is64 ? ValueLayout.JAVA_LONG : ValueLayout.JAVA_INT;

                getLong = linker.downcallHandle(
                        user32.find(getLongName).orElseThrow(),
                        FunctionDescriptor.of(ptrLayout, ValueLayout.ADDRESS, ValueLayout.JAVA_INT)
                );
                setLong = linker.downcallHandle(
                        user32.find(setLongName).orElseThrow(),
                        FunctionDescriptor.of(ptrLayout, ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ptrLayout)
                );
                setPos = linker.downcallHandle(
                        user32.find("SetWindowPos").orElseThrow(),
                        FunctionDescriptor.of(
                                ValueLayout.JAVA_INT,
                                ValueLayout.ADDRESS, ValueLayout.ADDRESS,
                                ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                                ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                                ValueLayout.JAVA_INT
                        )
                );
                findWin = linker.downcallHandle(
                        user32.find("FindWindowW").orElseThrow(),
                        FunctionDescriptor.of(ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS)
                );
                getWinPid = linker.downcallHandle(
                        user32.find("GetWindowThreadProcessId").orElseThrow(),
                        FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS)
                );
                setForeground = linker.downcallHandle(
                        user32.find("SetForegroundWindow").orElseThrow(),
                        FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS)
                );
                releaseCapture = linker.downcallHandle(
                        user32.find("ReleaseCapture").orElseThrow(),
                        FunctionDescriptor.of(ValueLayout.JAVA_INT)
                );
                postMsg = linker.downcallHandle(
                        user32.find("PostMessageW").orElseThrow(),
                        FunctionDescriptor.of(
                                ValueLayout.JAVA_INT,
                                ValueLayout.ADDRESS,
                                ValueLayout.JAVA_INT,
                                ptrLayout,
                                ptrLayout
                        )
                );
            } catch (Throwable ignored) {
                dwmSet = null;
            }
        }

        WINDOWS = win && dwmSet != null;
        IS_64_BIT = is64;
        DWM_SET_WINDOW_ATTRIBUTE = dwmSet;
        GET_WINDOW_LONG = getLong;
        SET_WINDOW_LONG = setLong;
        SET_WINDOW_POS = setPos;
        FIND_WINDOW_W = findWin;
        GET_WINDOW_THREAD_PROCESS_ID = getWinPid;
        SET_FOREGROUND_WINDOW = setForeground;
        RELEASE_CAPTURE = releaseCapture;
        POST_MESSAGE_W = postMsg;
    }

    private WindowsWindowHelper() {
    }

    static boolean isWindows() {
        return WINDOWS;
    }

    static void applyMainWindowChrome(JFrame frame, boolean maximized) {
        if (!WINDOWS || frame == null || !frame.isDisplayable()) {
            return;
        }
        long hwndVal = resolveHwnd(frame, frame.getTitle());
        if (hwndVal == 0L) {
            return;
        }
        MemorySegment hwnd = MemorySegment.ofAddress(hwndVal);
        try (Arena arena = Arena.ofConfined()) {
            setDwmInt(arena, hwnd, DWMWA_USE_IMMERSIVE_DARK_MODE_LEGACY, 1);
            setDwmInt(arena, hwnd, DWMWA_USE_IMMERSIVE_DARK_MODE, 1);
            setDwmInt(arena, hwnd, DWMWA_WINDOW_CORNER_PREFERENCE, maximized ? DWMWCP_DONOTROUND : DWMWCP_ROUND);
            setDwmInt(arena, hwnd, DWMWA_BORDER_COLOR, DARK_BORDER_COLORREF);

            if (GET_WINDOW_LONG != null && SET_WINDOW_LONG != null) {
                long style = getWindowStyle(hwnd);
                long desired = style | WS_MINIMIZEBOX | WS_SYSMENU;
                if (desired != style) {
                    setWindowStyle(hwnd, desired);
                    if (SET_WINDOW_POS != null) {
                        int ignored = (int) SET_WINDOW_POS.invokeExact(
                                hwnd,
                                MemorySegment.NULL,
                                0, 0, 0, 0,
                                SWP_NOMOVE | SWP_NOSIZE | SWP_NOZORDER | SWP_NOACTIVATE | SWP_FRAMECHANGED
                        );
                    }
                }
            }
        } catch (Throwable ignored) {
        }
    }

    static void applyDarkPopupChrome(Window window) {
        if (!WINDOWS || window == null || !window.isDisplayable()) {
            return;
        }
        long hwndVal = resolveHwnd(window, null);
        if (hwndVal == 0L) {
            return;
        }
        MemorySegment hwnd = MemorySegment.ofAddress(hwndVal);
        try (Arena arena = Arena.ofConfined()) {
            setDwmInt(arena, hwnd, DWMWA_USE_IMMERSIVE_DARK_MODE_LEGACY, 1);
            setDwmInt(arena, hwnd, DWMWA_USE_IMMERSIVE_DARK_MODE, 1);
            setDwmInt(arena, hwnd, DWMWA_WINDOW_CORNER_PREFERENCE, DWMWCP_ROUND);
            setDwmInt(arena, hwnd, DWMWA_BORDER_COLOR, DARK_BORDER_COLORREF);
        } catch (Throwable ignored) {
        }
    }

    /**
     * Windows uzerinde pencereyi gercek sistem on plan odagina alir (tepsi menusu ve tek-ornek uyandirma icin).
     */
    static void bringToForeground(Window window) {
        if (!WINDOWS || SET_FOREGROUND_WINDOW == null || window == null || !window.isDisplayable()) {
            return;
        }
        String fallbackTitle = (window instanceof JFrame f) ? f.getTitle() : null;
        long hwndVal = resolveHwnd(window, fallbackTitle);
        if (hwndVal == 0L) {
            return;
        }
        try {
            int ignored = (int) SET_FOREGROUND_WINDOW.invokeExact(MemorySegment.ofAddress(hwndVal));
        } catch (Throwable ignored) {
        }
    }

    /**
     * Cercevesiz pencere tasimasini dogrudan Windows pencere yoneticisine devreder (titremesiz + DPI/coklu monitor uyumlu).
     */
    static boolean startSystemMove(JFrame frame) {
        if (!WINDOWS || RELEASE_CAPTURE == null || POST_MESSAGE_W == null || frame == null || !frame.isDisplayable()) {
            return false;
        }
        long hwndVal = resolveHwnd(frame, frame.getTitle());
        if (hwndVal == 0L) {
            return false;
        }
        try {
            MemorySegment hwnd = MemorySegment.ofAddress(hwndVal);
            int ignoredRel = (int) RELEASE_CAPTURE.invokeExact();
            int ok;
            if (IS_64_BIT) {
                ok = (int) POST_MESSAGE_W.invokeExact(hwnd, WM_NCLBUTTONDOWN, HTCAPTION, 0L);
            } else {
                ok = (int) POST_MESSAGE_W.invokeExact(hwnd, WM_NCLBUTTONDOWN, (int) HTCAPTION, 0);
            }
            return ok != 0;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static void setDwmInt(Arena arena, MemorySegment hwnd, int attr, int value) {
        try {
            MemorySegment buf = arena.allocate(ValueLayout.JAVA_INT);
            buf.set(ValueLayout.JAVA_INT, 0, value);
            int ignored = (int) DWM_SET_WINDOW_ATTRIBUTE.invokeExact(hwnd, attr, buf, 4);
        } catch (Throwable ignored) {
        }
    }

    private static long getWindowStyle(MemorySegment hwnd) throws Throwable {
        if (IS_64_BIT) {
            return (long) GET_WINDOW_LONG.invokeExact(hwnd, GWL_STYLE);
        }
        return Integer.toUnsignedLong((int) GET_WINDOW_LONG.invokeExact(hwnd, GWL_STYLE));
    }

    private static void setWindowStyle(MemorySegment hwnd, long style) throws Throwable {
        if (IS_64_BIT) {
            long ignored = (long) SET_WINDOW_LONG.invokeExact(hwnd, GWL_STYLE, style);
        } else {
            int ignored = (int) SET_WINDOW_LONG.invokeExact(hwnd, GWL_STYLE, (int) style);
        }
    }

    private static long resolveHwnd(Window window, String fallbackTitle) {
        try {
            Class<?> awtAccessorClass = Class.forName("sun.awt.AWTAccessor");
            Class<?> compAccessorClass = Class.forName("sun.awt.AWTAccessor$ComponentAccessor");
            Method getCompAccessor = awtAccessorClass.getMethod("getComponentAccessor");
            Method getPeer = compAccessorClass.getMethod("getPeer", Component.class);
            Object compAccessor = getCompAccessor.invoke(null);
            Object peer = getPeer.invoke(compAccessor, window);
            if (peer != null) {
                Method getHWnd = findMethodInHierarchy(peer.getClass(), "getHWnd");
                if (getHWnd != null) {
                    try {
                        getHWnd.setAccessible(true);
                    } catch (Throwable ignored) {
                    }
                    Object res = getHWnd.invoke(peer);
                    if (res instanceof Long l && l != 0L) {
                        return l;
                    }
                }
            }
        } catch (Throwable ignored) {
        }

        if (fallbackTitle != null && !fallbackTitle.isEmpty() && FIND_WINDOW_W != null) {
            try (Arena arena = Arena.ofConfined()) {
                byte[] utf16 = (fallbackTitle + "\0").getBytes(StandardCharsets.UTF_16LE);
                MemorySegment titleSeg = arena.allocate(utf16.length, 2);
                MemorySegment.copy(utf16, 0, titleSeg, ValueLayout.JAVA_BYTE, 0, utf16.length);
                MemorySegment hwnd = (MemorySegment) FIND_WINDOW_W.invokeExact(MemorySegment.NULL, titleSeg);
                if (hwnd != null && hwnd.address() != 0L && belongsToCurrentProcess(arena, hwnd)) {
                    return hwnd.address();
                }
            } catch (Throwable ignored) {
            }
        }
        return 0L;
    }

    private static Method findMethodInHierarchy(Class<?> cls, String name) {
        Class<?> cur = cls;
        while (cur != null && cur != Object.class) {
            try {
                return cur.getDeclaredMethod(name);
            } catch (NoSuchMethodException ignored) {
                cur = cur.getSuperclass();
            }
        }
        return null;
    }

    private static boolean belongsToCurrentProcess(Arena arena, MemorySegment hwnd) {
        if (GET_WINDOW_THREAD_PROCESS_ID == null) {
            return true;
        }
        try {
            MemorySegment pidBuf = arena.allocate(ValueLayout.JAVA_INT);
            pidBuf.set(ValueLayout.JAVA_INT, 0, 0);
            int ignored = (int) GET_WINDOW_THREAD_PROCESS_ID.invokeExact(hwnd, pidBuf);
            long winPid = Integer.toUnsignedLong(pidBuf.get(ValueLayout.JAVA_INT, 0));
            return winPid == ProcessHandle.current().pid();
        } catch (Throwable ignored) {
            return true;
        }
    }
}
