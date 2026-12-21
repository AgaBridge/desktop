package agabridge.ui;

import java.awt.Graphics2D;
import java.awt.Image;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import javax.imageio.ImageIO;

/** The original monitor and controller artwork is shared by the window, tray and launchers. */
public final class AppLogo {
    private static final BufferedImage ORIGINAL = loadOriginal();
    private static final BufferedImage LOCAL_OVERRIDE = localOverride();
    private static final Map<Theme.Accent, BufferedImage> variants = new EnumMap<>(Theme.Accent.class);

    private AppLogo() {}

    private static BufferedImage loadOriginal() {
        try (InputStream in = AppLogo.class.getResourceAsStream("/assets/logo.png")) {
            if (in != null) return ImageIO.read(in);
            return ImageIO.read(Path.of("assets", "logo.png").toFile());
        } catch (IOException e) {
            throw new IllegalStateException(Lang.text("AgaBridge simgesi yüklenemedi", "Unable to load AgaBridge icon"), e);
        }
    }

    private static BufferedImage localOverride() {
        Path file = Path.of("assets", "logo.png");
        if (!Files.isRegularFile(file)) return null;
        try (InputStream in = AppLogo.class.getResourceAsStream("/assets/logo.png")) {
            if (in != null && !java.util.Arrays.equals(in.readAllBytes(), Files.readAllBytes(file))) {
                return ImageIO.read(file.toFile());
            }
        } catch (IOException ignored) {
            // Fall back to the packaged artwork.
        }
        return null;
    }

    static synchronized BufferedImage variant(Theme.Accent accent) {
        return variants.computeIfAbsent(accent, AppLogo::render);
    }

    private static BufferedImage render(Theme.Accent accent) {
        int w = ORIGINAL.getWidth(), h = ORIGINAL.getHeight();
        int[] pixels = ORIGINAL.getRGB(0, 0, w, h, null, 0, w);
        for (int i = 0; accent != Theme.Accent.BLUE && i < pixels.length; i++) {
            int p = pixels[i];
            int r = (p >> 16) & 255, g = (p >> 8) & 255, b = p & 255;
            // Only the controller has a strong blue channel. Preserve the navy shell,
            // white interlocking monitor, shadows and antialiased edge coverage.
            int chroma = b - r;
            if (chroma <= 48 || (p >>> 24) == 0) continue;
            double coverage = Math.min(1, (chroma - 48) / 123.0);
            double shade = Math.max(-.22, Math.min(.10, (g - 148) / 170.0));
            var target = accent.color;
            pixels[i] = (p & 0xff000000)
                    | mix(r, target.getRed(), coverage, shade) << 16
                    | mix(g, target.getGreen(), coverage, shade) << 8
                    | mix(b, target.getBlue(), coverage, shade);
        }
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        out.setRGB(0, 0, w, h, pixels, 0, w);
        return scale(out, 256, 256);
    }

    private static int mix(int original, int target, double coverage, double shade) {
        double value = shade < 0 ? target * (1 + shade) : target + (255 - target) * shade;
        return (int) Math.round(original + (value - original) * coverage);
    }

    static Image brandMark(int size) {
        return scale(variant(Theme.accent), size, size);
    }

    private static BufferedImage current() {
        Path custom = Path.of(System.getProperty("user.home"), ".agabridge", "logo.png");
        if (Files.isRegularFile(custom)) {
            try {
                BufferedImage image = ImageIO.read(custom.toFile());
                if (image != null) return image;
            } catch (IOException ignored) {
                // A missing or damaged override must not hide the application.
            }
        }
        return LOCAL_OVERRIDE != null ? LOCAL_OVERRIDE : variant(Theme.accent);
    }

    public static Image createTrayIconImage(int width, int height) {
        return scale(current(), Math.max(24, width), Math.max(24, height));
    }

    public static List<Image> createWindowIcons() {
        BufferedImage image = current();
        List<Image> icons = new ArrayList<>();
        for (int size : new int[]{16, 24, 32, 48, 64, 128, 256}) {
            icons.add(scale(image, size, size));
        }
        return icons;
    }

    /** Installers must not depend on the build machine's settings or custom logo. */
    public static void writeBrandIconPng(Path target) throws IOException {
        write(target, variant(Theme.Accent.BLUE));
    }

    public static void writeTrayIconPng(Path target) throws IOException {
        write(target, scale(current(), 256, 256));
    }

    private static Path iconPath() {
        return Path.of(System.getProperty("user.home"), ".agabridge",
                "agabridge-" + Theme.accent.name().toLowerCase(Locale.ROOT) + ".png");
    }

    public static Path currentIconPath() throws IOException {
        Path path = iconPath();
        if (!Files.isRegularFile(path)) writeTrayIconPng(path);
        return path;
    }

    /** Only follow AgaBridge's own Linux shortcuts. Leave user-selected icons alone. */
    static void refreshLauncher() {
        if (!System.getProperty("os.name", "").startsWith("Linux")) return;
        String home = System.getProperty("user.home");
        try {
            Path icon = iconPath();
            writeTrayIconPng(icon);
            String data = System.getenv().getOrDefault("XDG_DATA_HOME", home + "/.local/share");
            String config = System.getenv().getOrDefault("XDG_CONFIG_HOME", home + "/.config");
            updateShortcut(Path.of(data, "applications", "agabridge.desktop"), icon);
            updateShortcut(Path.of(config, "autostart", "agabridge.desktop"), icon);
        } catch (IOException ex) {
            System.err.println(Lang.text("AgaBridge başlatıcı simgesi güncellenemedi: ", "Unable to update launcher icon: ") + ex.getMessage());
        }
    }

    static void updateShortcut(Path file, Path icon) throws IOException {
        if (!Files.isRegularFile(file, java.nio.file.LinkOption.NOFOLLOW_LINKS)) return;
        String original = Files.readString(file);
        if (!original.startsWith("[Desktop Entry]") || !original.contains("\nName=AgaBridge\n")) return;
        int start = original.indexOf("\nIcon=");
        if (start < 0) return;
        start += 6;
        int end = original.indexOf('\n', start);
        if (end < 0) end = original.length();
        String old = original.substring(start, end);
        if (old.equals(icon.toString())) return;
        if (!old.equals("agabridge") && !old.endsWith("/.icons/agabridge")
                && !old.endsWith("/assets/logo.png")
                && !old.startsWith(icon.getParent() + "/agabridge-")) return;
        Path temporary = Files.createTempFile(file.getParent(), ".agabridge-", ".tmp");
        try {
            Files.writeString(temporary, original.substring(0, start) + icon + original.substring(end));
            if (Files.getFileStore(file).supportsFileAttributeView("posix")) {
                Files.setPosixFilePermissions(temporary, Files.getPosixFilePermissions(file));
            }
            Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    private static void write(Path target, BufferedImage image) throws IOException {
        if (target.getParent() != null) Files.createDirectories(target.getParent());
        ImageIO.write(image, "png", target.toFile());
    }

    private static BufferedImage scale(BufferedImage src, int w, int h) {
        if (src.getWidth() == w && src.getHeight() == h) return src;
        // Downsample in steps so the thin controller buttons survive the 16px tray.
        while (src.getWidth() >= w * 2 && src.getHeight() >= h * 2) {
            src = resize(src, src.getWidth() / 2, src.getHeight() / 2);
        }
        return src.getWidth() == w && src.getHeight() == h ? src : resize(src, w, h);
    }

    private static BufferedImage resize(BufferedImage src, int w, int h) {
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = out.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g.drawImage(src, 0, 0, w, h, null);
        g.dispose();
        return out;
    }
}
