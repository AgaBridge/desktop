package agabridge.ui;

import java.awt.BasicStroke;
import java.awt.Graphics2D;
import java.awt.Image;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import javax.imageio.ImageIO;

/**
 * Pencere ve sistem tepsisi icin uygulama logosunu yukler veya vektor olarak cizer.
 * Kullanici kendi logosunu "assets/logo.png" veya "~/.agabridge/logo.png" konumuna koyarak degistirebilir.
 */
public final class AppLogo {
    static Image brandMark(int size) {
        return drawMark(size, false);
    }

    private AppLogo() {
    }

    public static Image createTrayIconImage(int targetWidth, int targetHeight) {
        int w = Math.max(24, targetWidth);
        int h = Math.max(24, targetHeight);
        BufferedImage custom = tryLoadLogo(Path.of(System.getProperty("user.home"), ".agabridge", "logo.png"));
        if (custom != null) {
            return scaleImage(custom, w, h);
        }
        return renderVectorLogo(Math.max(w, h));
    }

    static void writeThemedTrayIconPng(Path target) throws IOException {
        Files.createDirectories(target.getParent());
        ImageIO.write((BufferedImage) createTrayIconImage(256, 256), "png", target.toFile());
    }

    /** Packaging always uses the bundled brand, never a developer's private override. */
    public static void writeBrandIconPng(Path target) throws IOException {
        if (target.getParent() != null) Files.createDirectories(target.getParent());
        BufferedImage base = tryLoadCustomLogo(false);
        ImageIO.write(base != null ? scaleImage(base, 256, 256) : renderVectorLogo(256), "png", target.toFile());
    }

    public static void writeTrayIconPng(Path target) throws IOException {
        Path parent = target.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        BufferedImage base = tryLoadCustomLogo(true);
        BufferedImage out = (base != null) ? scaleImage(base, 256, 256) : renderVectorLogo(256);
        ImageIO.write(out, "png", target.toFile());
    }

    public static List<Image> createWindowIcons() {
        BufferedImage base = tryLoadCustomLogo(true);
        if (base == null) {
            base = renderVectorLogo(256);
        }
        int[] sizes = {16, 24, 32, 48, 64, 128, 256};
        List<Image> icons = new ArrayList<>(sizes.length);
        for (int size : sizes) {
            icons.add(scaleImage(base, size, size));
        }
        return icons;
    }

    private static BufferedImage tryLoadCustomLogo(boolean allowUserOverride) {
        if (allowUserOverride) {
            BufferedImage user = tryLoadLogo(Path.of(System.getProperty("user.home"), ".agabridge", "logo.png"));
            if (user != null) return user;
        }
        BufferedImage local = tryLoadLogo(Path.of("assets", "logo.png"));
        if (local != null) return local;
        try (InputStream in = AppLogo.class.getResourceAsStream("/assets/logo.png")) {
            if (in != null) {
                return ImageIO.read(in);
            }
        } catch (IOException ignored) {
        }
        return null;
    }

    private static BufferedImage tryLoadLogo(Path path) {
        if (Files.isRegularFile(path)) {
            try {
                return ImageIO.read(path.toFile());
            } catch (IOException ignored) {
            }
        }
        return null;
    }

    private static BufferedImage renderVectorLogo(int size) {
        BufferedImage img = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g2 = img.createGraphics();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g2.setColor(Theme.BG_CARD);
        g2.fillRoundRect(0, 0, size, size, size / 2, size / 2);
        int inset = Math.round(size * 0.12f);
        g2.drawImage(drawMark(size - inset * 2, true), inset, inset, null);
        g2.dispose();
        return img;
    }

    private static BufferedImage drawMark(int size, boolean badge) {
        BufferedImage img = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        g.scale(size / 34.0, size / 34.0);
        g.setStroke(new BasicStroke(2.7f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.setColor(Theme.TEXT_PRIMARY);
        g.drawRoundRect(2, 3, 25, 19, 9, 9);
        g.drawLine(7, 27, 13, 27);
        g.drawLine(10, 23, 10, 26);
        g.setColor(badge ? Theme.BG_CARD : Theme.BG_SHELL);
        g.fillRoundRect(15, 9, 19, 25, 9, 9);
        g.setColor(Theme.ACCENT);
        g.fillRoundRect(17, 11, 16, 22, 8, 8);
        g.setColor(Theme.BG_SHELL);
        g.setStroke(new BasicStroke(1.8f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.drawLine(23, 29, 27, 29);
        g.drawLine(23, 15, 27, 15);
        g.dispose();
        return img;
    }

    private static BufferedImage scaleImage(BufferedImage src, int w, int h) {
        if (src.getWidth() == w && src.getHeight() == h) {
            return src;
        }
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g2 = out.createGraphics();
        g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g2.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g2.drawImage(src, 0, 0, w, h, null);
        g2.dispose();
        return out;
    }
}
