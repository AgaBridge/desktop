package agabridge.ui;

import java.awt.Component;
import java.awt.Cursor;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.lang.reflect.Method;
import javax.swing.JFrame;

/**
 * Linux X11 / XWayland uzerinde pencere tasima ve yeniden boyutlandirmayi
 * dogrudan pencere yoneticisine (_NET_WM_MOVERESIZE) devreder.
 * Boylece setLocation kaynakli surukleme kuyrugu/titremesi olusmaz.
 */
final class X11WindowMover {
    static final int DIR_TOP_LEFT = 0;
    static final int DIR_TOP = 1;
    static final int DIR_TOP_RIGHT = 2;
    static final int DIR_RIGHT = 3;
    static final int DIR_BOTTOM_RIGHT = 4;
    static final int DIR_BOTTOM = 5;
    static final int DIR_BOTTOM_LEFT = 6;
    static final int DIR_LEFT = 7;
    static final int DIR_MOVE = 8;

    private static final int CLIENT_MESSAGE = 33;
    private static final long SUBSTRUCTURE_NOTIFY_MASK = 1L << 19;
    private static final long SUBSTRUCTURE_REDIRECT_MASK = 1L << 20;

    private static final boolean AVAILABLE;
    private static final MethodHandle X_OPEN_DISPLAY;
    private static final MethodHandle X_CLOSE_DISPLAY;
    private static final MethodHandle X_DEFAULT_ROOT_WINDOW;
    private static final MethodHandle X_INTERN_ATOM;
    private static final MethodHandle X_QUERY_POINTER;
    private static final MethodHandle X_QUERY_TREE;
    private static final MethodHandle X_FETCH_NAME;
    private static final MethodHandle X_FREE;
    private static final MethodHandle X_UNGRAB_POINTER;
    private static final MethodHandle X_SEND_EVENT;
    private static final MethodHandle X_FLUSH;

    static {
        boolean ok = false;
        MethodHandle openDisplay = null;
        MethodHandle closeDisplay = null;
        MethodHandle defaultRoot = null;
        MethodHandle internAtom = null;
        MethodHandle queryPointer = null;
        MethodHandle queryTree = null;
        MethodHandle fetchName = null;
        MethodHandle xFree = null;
        MethodHandle ungrabPointer = null;
        MethodHandle sendEvent = null;
        MethodHandle flush = null;

        try {
            String os = System.getProperty("os.name", "").toLowerCase();
            if (os.contains("linux")) {
                Linker linker = Linker.nativeLinker();
                SymbolLookup x11 = SymbolLookup.libraryLookup("libX11.so.6", Arena.global());

                openDisplay = linker.downcallHandle(
                        x11.find("XOpenDisplay").orElseThrow(),
                        FunctionDescriptor.of(ValueLayout.ADDRESS, ValueLayout.ADDRESS)
                );
                closeDisplay = linker.downcallHandle(
                        x11.find("XCloseDisplay").orElseThrow(),
                        FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS)
                );
                defaultRoot = linker.downcallHandle(
                        x11.find("XDefaultRootWindow").orElseThrow(),
                        FunctionDescriptor.of(ValueLayout.JAVA_LONG, ValueLayout.ADDRESS)
                );
                internAtom = linker.downcallHandle(
                        x11.find("XInternAtom").orElseThrow(),
                        FunctionDescriptor.of(ValueLayout.JAVA_LONG, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.JAVA_INT)
                );
                queryPointer = linker.downcallHandle(
                        x11.find("XQueryPointer").orElseThrow(),
                        FunctionDescriptor.of(
                                ValueLayout.JAVA_INT,
                                ValueLayout.ADDRESS,
                                ValueLayout.JAVA_LONG,
                                ValueLayout.ADDRESS,
                                ValueLayout.ADDRESS,
                                ValueLayout.ADDRESS,
                                ValueLayout.ADDRESS,
                                ValueLayout.ADDRESS,
                                ValueLayout.ADDRESS,
                                ValueLayout.ADDRESS
                        )
                );
                queryTree = linker.downcallHandle(
                        x11.find("XQueryTree").orElseThrow(),
                        FunctionDescriptor.of(
                                ValueLayout.JAVA_INT,
                                ValueLayout.ADDRESS,
                                ValueLayout.JAVA_LONG,
                                ValueLayout.ADDRESS,
                                ValueLayout.ADDRESS,
                                ValueLayout.ADDRESS,
                                ValueLayout.ADDRESS
                        )
                );
                fetchName = linker.downcallHandle(
                        x11.find("XFetchName").orElseThrow(),
                        FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_LONG, ValueLayout.ADDRESS)
                );
                xFree = linker.downcallHandle(
                        x11.find("XFree").orElseThrow(),
                        FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS)
                );
                ungrabPointer = linker.downcallHandle(
                        x11.find("XUngrabPointer").orElseThrow(),
                        FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_LONG)
                );
                sendEvent = linker.downcallHandle(
                        x11.find("XSendEvent").orElseThrow(),
                        FunctionDescriptor.of(
                                ValueLayout.JAVA_INT,
                                ValueLayout.ADDRESS,
                                ValueLayout.JAVA_LONG,
                                ValueLayout.JAVA_INT,
                                ValueLayout.JAVA_LONG,
                                ValueLayout.ADDRESS
                        )
                );
                flush = linker.downcallHandle(
                        x11.find("XFlush").orElseThrow(),
                        FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS)
                );
                ok = true;
            }
        } catch (Throwable ignored) {
            ok = false;
        }

        AVAILABLE = ok;
        X_OPEN_DISPLAY = openDisplay;
        X_CLOSE_DISPLAY = closeDisplay;
        X_DEFAULT_ROOT_WINDOW = defaultRoot;
        X_INTERN_ATOM = internAtom;
        X_QUERY_POINTER = queryPointer;
        X_QUERY_TREE = queryTree;
        X_FETCH_NAME = fetchName;
        X_FREE = xFree;
        X_UNGRAB_POINTER = ungrabPointer;
        X_SEND_EVENT = sendEvent;
        X_FLUSH = flush;
    }

    private X11WindowMover() {
    }

    static int directionForCursor(int cursorType) {
        return switch (cursorType) {
            case Cursor.NW_RESIZE_CURSOR -> DIR_TOP_LEFT;
            case Cursor.N_RESIZE_CURSOR -> DIR_TOP;
            case Cursor.NE_RESIZE_CURSOR -> DIR_TOP_RIGHT;
            case Cursor.E_RESIZE_CURSOR -> DIR_RIGHT;
            case Cursor.SE_RESIZE_CURSOR -> DIR_BOTTOM_RIGHT;
            case Cursor.S_RESIZE_CURSOR -> DIR_BOTTOM;
            case Cursor.SW_RESIZE_CURSOR -> DIR_BOTTOM_LEFT;
            case Cursor.W_RESIZE_CURSOR -> DIR_LEFT;
            default -> -1;
        };
    }

    static boolean startSystemMoveResize(JFrame frame, int direction) {
        if (!AVAILABLE || direction < 0 || frame == null) {
            return false;
        }
        if (tryWithAwtDisplay(frame, direction)) {
            return true;
        }
        return tryWithFreshDisplay(frame.getTitle(), direction);
    }

    private static boolean tryWithAwtDisplay(JFrame frame, int direction) {
        try {
            Class<?> xToolkitClass = Class.forName("sun.awt.X11.XToolkit");
            Class<?> sunToolkitClass = Class.forName("sun.awt.SunToolkit");
            Class<?> awtAccessorClass = Class.forName("sun.awt.AWTAccessor");
            Class<?> compAccessorClass = Class.forName("sun.awt.AWTAccessor$ComponentAccessor");
            Class<?> xBaseWindowClass = Class.forName("sun.awt.X11.XBaseWindow");

            Method getDisplay = xToolkitClass.getMethod("getDisplay");
            Method awtLock = sunToolkitClass.getMethod("awtLock");
            Method awtUnlock = sunToolkitClass.getMethod("awtUnlock");
            Method getCompAccessor = awtAccessorClass.getMethod("getComponentAccessor");
            Method getPeer = compAccessorClass.getMethod("getPeer", Component.class);
            Method getWindow = xBaseWindowClass.getMethod("getWindow");

            long dpyAddr = (long) getDisplay.invoke(null);
            if (dpyAddr == 0L) {
                return false;
            }
            Object compAccessor = getCompAccessor.invoke(null);
            Object peer = getPeer.invoke(compAccessor, frame);
            if (peer == null || !xBaseWindowClass.isInstance(peer)) {
                return false;
            }
            long windowId = (long) getWindow.invoke(peer);
            if (windowId == 0L) {
                return false;
            }

            MemorySegment awtDisplay = MemorySegment.ofAddress(dpyAddr);
            awtLock.invoke(null);
            try (Arena arena = Arena.ofConfined()) {
                return sendNetWmMoveResize(arena, awtDisplay, windowId, direction);
            } finally {
                awtUnlock.invoke(null);
            }
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean tryWithFreshDisplay(String windowTitle, int direction) {
        MemorySegment display = MemorySegment.NULL;
        try (Arena arena = Arena.ofConfined()) {
            display = (MemorySegment) X_OPEN_DISPLAY.invokeExact(MemorySegment.NULL);
            if (display == null || display.address() == 0L) {
                return false;
            }
            long root = (long) X_DEFAULT_ROOT_WINDOW.invokeExact(display);
            MemorySegment rootRet = arena.allocate(ValueLayout.JAVA_LONG);
            MemorySegment childRet = arena.allocate(ValueLayout.JAVA_LONG);
            MemorySegment rootX = arena.allocate(ValueLayout.JAVA_INT);
            MemorySegment rootY = arena.allocate(ValueLayout.JAVA_INT);
            MemorySegment winX = arena.allocate(ValueLayout.JAVA_INT);
            MemorySegment winY = arena.allocate(ValueLayout.JAVA_INT);
            MemorySegment maskRet = arena.allocate(ValueLayout.JAVA_INT);

            int ptrOk = (int) X_QUERY_POINTER.invokeExact(
                    display, root, rootRet, childRet, rootX, rootY, winX, winY, maskRet
            );
            if (ptrOk == 0) {
                return false;
            }
            long pointerChild = childRet.get(ValueLayout.JAVA_LONG, 0);
            long targetWindow = resolveTargetWindow(arena, display, root, pointerChild, windowTitle);
            if (targetWindow == 0L) {
                return false;
            }
            return sendNetWmMoveResize(arena, display, targetWindow, direction);
        } catch (Throwable ignored) {
            return false;
        } finally {
            if (display != null && display.address() != 0L) {
                try {
                    int ignoredClose = (int) X_CLOSE_DISPLAY.invokeExact(display);
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private static boolean sendNetWmMoveResize(
            Arena arena,
            MemorySegment display,
            long targetWindow,
            int direction
    ) throws Throwable {
        long root = (long) X_DEFAULT_ROOT_WINDOW.invokeExact(display);
        MemorySegment atomName = arena.allocateFrom("_NET_WM_MOVERESIZE");
        long moveResizeAtom = (long) X_INTERN_ATOM.invokeExact(display, atomName, 0);
        if (moveResizeAtom == 0L) {
            return false;
        }

        MemorySegment rootRet = arena.allocate(ValueLayout.JAVA_LONG);
        MemorySegment childRet = arena.allocate(ValueLayout.JAVA_LONG);
        MemorySegment rootX = arena.allocate(ValueLayout.JAVA_INT);
        MemorySegment rootY = arena.allocate(ValueLayout.JAVA_INT);
        MemorySegment winX = arena.allocate(ValueLayout.JAVA_INT);
        MemorySegment winY = arena.allocate(ValueLayout.JAVA_INT);
        MemorySegment maskRet = arena.allocate(ValueLayout.JAVA_INT);

        int ptrOk = (int) X_QUERY_POINTER.invokeExact(
                display, root, rootRet, childRet, rootX, rootY, winX, winY, maskRet
        );
        if (ptrOk == 0) {
            return false;
        }

        long xRootPx = rootX.get(ValueLayout.JAVA_INT, 0);
        long yRootPx = rootY.get(ValueLayout.JAVA_INT, 0);

        int ignoredUngrab = (int) X_UNGRAB_POINTER.invokeExact(display, 0L);

        MemorySegment xev = arena.allocate(192);
        xev.set(ValueLayout.JAVA_INT, 0, CLIENT_MESSAGE);
        xev.set(ValueLayout.JAVA_LONG, 8, 0L);
        xev.set(ValueLayout.JAVA_INT, 16, 1);
        xev.set(ValueLayout.ADDRESS, 24, display);
        xev.set(ValueLayout.JAVA_LONG, 32, targetWindow);
        xev.set(ValueLayout.JAVA_LONG, 40, moveResizeAtom);
        xev.set(ValueLayout.JAVA_INT, 48, 32);
        xev.set(ValueLayout.JAVA_LONG, 56, xRootPx);
        xev.set(ValueLayout.JAVA_LONG, 64, yRootPx);
        xev.set(ValueLayout.JAVA_LONG, 72, (long) direction);
        xev.set(ValueLayout.JAVA_LONG, 80, 1L);
        xev.set(ValueLayout.JAVA_LONG, 88, 1L);

        int sent = (int) X_SEND_EVENT.invokeExact(
                display,
                root,
                0,
                SUBSTRUCTURE_REDIRECT_MASK | SUBSTRUCTURE_NOTIFY_MASK,
                xev
        );
        int ignoredFlush = (int) X_FLUSH.invokeExact(display);
        return sent != 0;
    }

    private static long resolveTargetWindow(
            Arena arena,
            MemorySegment display,
            long root,
            long pointerChild,
            String expectedTitle
    ) throws Throwable {
        if (pointerChild != 0L) {
            if (matchesTitle(arena, display, pointerChild, expectedTitle)) {
                return pointerChild;
            }
            long nested = findTitledChild(arena, display, pointerChild, expectedTitle);
            if (nested != 0L) {
                return nested;
            }
        }
        long foundOnRoot = findTitledChild(arena, display, root, expectedTitle);
        if (foundOnRoot != 0L) {
            return foundOnRoot;
        }
        return pointerChild;
    }

    private static long findTitledChild(
            Arena arena,
            MemorySegment display,
            long parentWindow,
            String expectedTitle
    ) throws Throwable {
        MemorySegment rootRet = arena.allocate(ValueLayout.JAVA_LONG);
        MemorySegment parentRet = arena.allocate(ValueLayout.JAVA_LONG);
        MemorySegment childrenPtrRet = arena.allocate(ValueLayout.ADDRESS);
        MemorySegment nChildrenRet = arena.allocate(ValueLayout.JAVA_INT);

        int ok = (int) X_QUERY_TREE.invokeExact(display, parentWindow, rootRet, parentRet, childrenPtrRet, nChildrenRet);
        if (ok == 0) {
            return 0L;
        }
        MemorySegment childrenPtr = childrenPtrRet.get(ValueLayout.ADDRESS, 0);
        int count = nChildrenRet.get(ValueLayout.JAVA_INT, 0);
        if (childrenPtr == null || childrenPtr.address() == 0L || count <= 0) {
            return 0L;
        }
        try {
            MemorySegment children = childrenPtr.reinterpret((long) count * ValueLayout.JAVA_LONG.byteSize());
            for (int i = count - 1; i >= 0; i--) {
                long child = children.getAtIndex(ValueLayout.JAVA_LONG, i);
                if (matchesTitle(arena, display, child, expectedTitle)) {
                    return child;
                }
            }
            return 0L;
        } finally {
            int ignoredFree = (int) X_FREE.invokeExact(childrenPtr);
        }
    }

    private static boolean matchesTitle(
            Arena arena,
            MemorySegment display,
            long window,
            String expectedTitle
    ) throws Throwable {
        if (expectedTitle == null || expectedTitle.isEmpty()) {
            return false;
        }
        MemorySegment namePtrRet = arena.allocate(ValueLayout.ADDRESS);
        int status = (int) X_FETCH_NAME.invokeExact(display, window, namePtrRet);
        if (status == 0) {
            return false;
        }
        MemorySegment namePtr = namePtrRet.get(ValueLayout.ADDRESS, 0);
        if (namePtr == null || namePtr.address() == 0L) {
            return false;
        }
        try {
            String title = namePtr.reinterpret(256).getString(0);
            return expectedTitle.equals(title);
        } finally {
            int ignoredFree = (int) X_FREE.invokeExact(namePtr);
        }
    }
}
