package agabridge.ui;

import agabridge.model.ClipboardItem;
import java.awt.Component;
import java.awt.Container;
import java.awt.Rectangle;
import java.awt.event.MouseEvent;
import java.awt.event.MouseListener;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;

public final class WindowsTrayVerification {
    public static void main(String[] args) throws Exception {
        AtomicReference<Throwable> failure = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            JDialog popup = null;
            try {
                AtomicReference<String> copied = new AtomicReference<>();
                AtomicReference<String> opened = new AtomicReference<>();
                TrayBridge tray = new TrayBridge(opened::set, i -> {
                    throw new AssertionError("Windows should copy the item it showed, not a mutable index");
                }, copied::set, () -> {});
                Class<?> type = Class.forName("agabridge.ui.TrayBridge$DarkTrayPopup");
                var ctor = type.getDeclaredConstructor(TrayBridge.class);
                ctor.setAccessible(true);
                popup = (JDialog) ctor.newInstance(tray);
                Method rebuild = type.getDeclaredMethod("rebuild", boolean.class, String.class, List.class);
                rebuild.setAccessible(true);
                List<ClipboardItem> entries = new ArrayList<>();
                for (int i = 0; i < 8; i++) {
                    entries.add(ClipboardItem.now("EXAMPLE-" + i, ClipboardItem.Source.DESKTOP, false));
                }
                rebuild.invoke(popup, false, "TEST", entries);
                JPanel main = panel(type, popup, "card");
                JPanel side = panel(type, popup, "clipboardCard");
                check(main.getComponentCount() == 8, "Only five actions plus header and separators");
                check(side.getComponentCount() == 8, "Five history actions plus heading, divider, and open");
                check(!labels(main).contains("EXAMPLE"), "History must not be in the main menu");
                check(labels(side).contains("EXAMPLE-0") && labels(side).contains("EXAMPLE-4")
                        && !labels(side).contains("EXAMPLE-5"), "Recent five shown");
                check(main.getComponent(1).getMaximumSize().height == 9, "Main divider cannot grow");
                check(side.getComponent(6).getMaximumSize().height == 9, "Clipboard divider cannot grow");
                click(side.getComponent(1));
                check("EXAMPLE-0".equals(copied.get()), "Copy selects the exact preview item");
                click(side.getComponent(7));
                check("CLIPBOARD".equals(opened.get()), "Full clipboard page opens");
                click(main.getComponent(2));
                check("HOME".equals(opened.get()), "Home link works");
                rebuild.invoke(popup, false, "TEST", List.of());
                check(side.getComponentCount() == 4, "Empty state still has open-page action");
                Method align = type.getDeclaredMethod("opensLeft", Rectangle.class, Rectangle.class, int.class);
                align.setAccessible(true);
                Rectangle screen = new Rectangle(0, 0, 1920, 1040);
                check((boolean) align.invoke(null, new Rectangle(1650, 800, 222, 200), screen, 312),
                        "Near right edge submenu opens on left");
                check(!(boolean) align.invoke(null, new Rectangle(50, 800, 222, 200), screen, 312),
                        "With room submenu opens on right");
            } catch (Throwable e) {
                failure.set(e);
            } finally {
                if (popup != null) popup.dispose();
            }
        });
        if (failure.get() != null) throw new AssertionError(failure.get());
        System.out.println("PASS Windows tray menu and clipboard actions");
    }
    private static JPanel panel(Class<?> type, Object owner, String name) throws Exception {
        Field f = type.getDeclaredField(name);
        f.setAccessible(true);
        return (JPanel) f.get(owner);
    }
    private static void click(Component component) {
        var event = new MouseEvent(component, MouseEvent.MOUSE_PRESSED, 0L,
                MouseEvent.BUTTON1_DOWN_MASK, 4, 4, 1, false, MouseEvent.BUTTON1);
        for (MouseListener listener : component.getMouseListeners()) listener.mousePressed(event);
    }
    private static String labels(Component c) {
        if (c instanceof JLabel label) return label.getText();
        if (c instanceof Container children) {
            StringBuilder s = new StringBuilder();
            for (Component child : children.getComponents()) s.append(labels(child)).append(' ');
            return s.toString();
        }
        return "";
    }
    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}