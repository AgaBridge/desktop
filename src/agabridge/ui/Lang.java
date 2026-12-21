package agabridge.ui;

import agabridge.Language;
import java.awt.Component;
import java.awt.Container;
import java.util.IdentityHashMap;
import javax.swing.AbstractButton;
import javax.swing.JComponent;
import javax.swing.JLabel;

/** Only application labels participate. Never match clipboard text or device names by value. */
final class Lang {
    private record Label(String tr, String en) {}
    private static final java.util.Map<Label, Label> translations = new java.util.HashMap<>();
    private static final IdentityHashMap<String, Label> labels = new IdentityHashMap<>();

    private Lang() {}

    static boolean english() { return Language.english(); }

    // Arguments are fixed UI strings. Dynamic data is appended by the caller.
    static synchronized String text(String tr, String en) {
        Label label = translations.computeIfAbsent(new Label(tr, en), key -> {
            // Distinct identities also disambiguate two translations with the same spelling.
            Label pair = new Label(new String(key.tr()), new String(key.en()));
            labels.put(pair.tr(), pair);
            labels.put(pair.en(), pair);
            return pair;
        });
        return Language.text(label.tr(), label.en());
    }

    static synchronized String current(String value) {
        Label label = labels.get(value);
        return label == null ? value : Language.text(label.tr(), label.en());
    }

    static void refresh(Component component) {
        if (component instanceof JLabel label) {
            label.setText(current(label.getText()));
        } else if (component instanceof AbstractButton button) {
            button.setText(current(button.getText()));
        } else if (component instanceof WrapLabel label) {
            label.refreshLanguage();
        }
        if (component instanceof JComponent widget) {
            String tip = widget.getToolTipText();
            if (tip != null) widget.setToolTipText(current(tip));
            var accessible = widget.getAccessibleContext();
            if (accessible != null) {
                String name = accessible.getAccessibleName();
                if (name != current(name)) accessible.setAccessibleName(current(name));
            }
        }
        if (component instanceof Container container) {
            for (Component child : container.getComponents()) refresh(child);
        }
    }
}
