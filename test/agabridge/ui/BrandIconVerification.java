package agabridge.ui;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;

public final class BrandIconVerification {
    private BrandIconVerification() {}

    public static void verify() throws Exception {
        var original = AppLogo.variant(Theme.Accent.BLUE);
        var colors = new HashSet<Integer>();
        for (Theme.Accent accent : Theme.Accent.values()) {
            var icon = AppLogo.variant(accent);
            assert icon.getWidth() == 256 && icon.getHeight() == 256;
            assert icon.getRGB(5, 5) >>> 24 == 0;
            assert icon.getRGB(80, 58) == original.getRGB(80, 58) : "Monitör rengi değişti";
            assert icon.getRGB(84, 88) == original.getRGB(84, 88) : "Zemin rengi değişti";
            assert colors.add(icon.getRGB(155, 168)) : "Artı işareti vurgu rengini izlemiyor";
        }
        assert Karo.image("mark") == AppLogo.variant(Theme.accent);
        assert AppLogo.brandMark(34).getWidth(null) == 34;

        Path shortcut = Files.createTempFile("agabridge-", ".desktop");
        try {
            String entry = "[Desktop Entry]\nName=AgaBridge\nExec=/opt/AgaBridge\nIcon=agabridge\nTerminal=false\n";
            Files.writeString(shortcut, entry);
            Path icon = shortcut.resolveSibling("agabridge-mint.png");
            AppLogo.updateShortcut(shortcut, icon);
            assert Files.readString(shortcut).equals(entry.replace("Icon=agabridge", "Icon=" + icon));
            String custom = entry.replace("Icon=agabridge", "Icon=/my/custom.png");
            Files.writeString(shortcut, custom);
            AppLogo.updateShortcut(shortcut, icon);
            assert Files.readString(shortcut).equals(custom);
        } finally {
            Files.deleteIfExists(shortcut);
        }
    }
}
