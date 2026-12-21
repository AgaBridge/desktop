package agabridge.ui;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import javax.imageio.ImageIO;

/** Build the standalone Android resources using the same renderer as Swing. */
public final class ExportBrandIcons {
    public static void main(String[] args) throws Exception {
        Path dir = Files.createDirectories(Path.of(args[0]));
        for (Theme.Accent accent : Theme.Accent.values()) {
            Path target = dir.resolve("brand_" + accent.name().toLowerCase(Locale.ROOT) + ".png");
            ImageIO.write(AppLogo.variant(accent), "png", target.toFile());
        }
    }
}
