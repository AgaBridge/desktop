package agabridge.ui;

import agabridge.model.AppSettings;
import agabridge.protocol.SyncMessage;
import java.awt.Component;
import java.awt.Container;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import javax.swing.*;

public final class LanguageVerification {
    public static void main(String[] args) throws Exception {
        // This suite has its own JVM. Never change the user's language preference.
        Path home = Files.createTempDirectory("agabridge-lang-");
        System.setProperty("user.home", home.toString());
        try {
            SwingUtilities.invokeAndWait(LanguageVerification::checkLiveSelection);
            assert "en".equals(Files.readString(home.resolve(".agabridge/language")));
        } finally {
            // Swing also creates a font cache in this temporary home.
            try (var paths = Files.walk(home)) {
                for (Path path : paths.sorted(java.util.Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
            }
        }
    }

    private static void checkLiveSelection() {
        assert Lang.english();
        SettingsView view = new SettingsView(AppSettings.defaults(), settings -> {});
        List<Component> controls = new ArrayList<>();
        collect(view, controls);
        SegmentedControl languages = controls.stream().filter(SegmentedControl.class::isInstance)
                .map(SegmentedControl.class::cast).filter(c -> "language".equals(c.getName())).findFirst().orElseThrow();
        JTextField draft = controls.stream().filter(JTextField.class::isInstance)
                .map(JTextField.class::cast).findFirst().orElseThrow();
        draft.setText("Settings");
        JLabel data = new JLabel("Settings");
        view.add(data, java.awt.BorderLayout.SOUTH);
        for (boolean english : new boolean[]{false, true}) {
            languages.setSelectedIndex(english ? 1 : 0, true);
            assert Lang.english() == english;
            assert data.getText().equals("Settings") && draft.getText().equals("Settings");
            assert controls.stream().anyMatch(c -> c instanceof WrapLabel label
                    && (english ? "Settings" : "Ayarlar").equals(label.getText()));
            assert controls.stream().anyMatch(c -> c instanceof JButton button
                    && (english ? "Save settings" : "Ayarları kaydet").equals(button.getText()));
            try {
                SyncMessage.fromJson("");
                throw new AssertionError("Expected invalid input");
            } catch (IllegalArgumentException ex) {
                assert ex.getMessage().equals(english ? "Empty JSON message." : "Bos JSON mesaji.");
            }
        }
    }

    private static void collect(Component component, List<Component> list) {
        list.add(component);
        if (component instanceof Container parent) {
            for (Component child : parent.getComponents()) collect(child, list);
        }
    }
}
