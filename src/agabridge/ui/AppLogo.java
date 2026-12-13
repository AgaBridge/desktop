package agabridge.ui;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.Image;
import java.awt.RenderingHints;
import java.awt.geom.RoundRectangle2D;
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
    private static final Color BADGE_BG = new Color(20, 20, 24);
    private static final Color BADGE_BORDER = new Color(56, 56, 66);
    private static final Color LINK_BLUE = new Color(59, 130, 246);
    private static final Color LINK_WHITE = new Color(244, 244, 245);

    private AppLogo() {
    }

    public static Image createTrayIconImage(int targetWidth, int targetHeight) {
        int w = Math.max(24, targetWidth);
        int h = Math.max(24, targetHeight);
        BufferedImage custom = tryLoadCustomLogo();
        if (custom != null) {
            return scaleImage(custom, w, h);
        }
        return renderVectorLogo(Math.max(w, h));
    }

    public static void writeTrayIconPng(Path target) throws IOException {
        Path parent = target.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        BufferedImage base = tryLoadCustomLogo();
        BufferedImage out = (base != null) ? scaleImage(base, 256, 256) : renderVectorLogo(256);
        ImageIO.write(out, "png", target.toFile());
    }

    public static List<Image> createWindowIcons() {
        BufferedImage base = tryLoadCustomLogo();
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

    private static BufferedImage tryLoadCustomLogo() {
        Path[] candidates = {
                Path.of("assets", "logo.png"),
                Path.of(System.getProperty("user.home"), ".agabridge", "logo.png")
        };
        for (Path path : candidates) {
            if (Files.isRegularFile(path)) {
                try {
                    BufferedImage img = ImageIO.read(path.toFile());
                    if (img != null) {
                        return img;
                    }
                } catch (IOException ignored) {
                }
            }
        }
        try (InputStream in = AppLogo.class.getResourceAsStream("/assets/logo.png")) {
            if (in != null) {
                return ImageIO.read(in);
            }
        } catch (IOException ignored) {
        }
        return null;
    }

    private static BufferedImage renderVectorLogo(int size) {
        BufferedImage img = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g2 = img.createGraphics();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g2.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);

        float s = size / 64f;
        float pad = 4f * s;
        float box = size - pad * 2f;
        float arc = 18f * s;

        g2.setColor(BADGE_BG);
        g2.fill(new RoundRectangle2D.Float(pad, pad, box, box, arc, arc));

        g2.setColor(BADGE_BORDER);
        g2.setStroke(new BasicStroke(Math.max(1.2f, 2f * s)));
        g2.draw(new RoundRectangle2D.Float(pad, pad, box, box, arc, arc));

        float strokeW = Math.max(2.0f, 4.4f * s);
        g2.setStroke(new BasicStroke(strokeW, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));

        // Sol ust halka (beyaz)
        g2.setColor(LINK_WHITE);
        g2.draw(new RoundRectangle2D.Float(16f * s, 21f * s, 20f * s, 14f * s, 10f * s, 10f * s));

        // Sag alt halka (mavi)
        g2.setColor(LINK_BLUE);
        g2.draw(new RoundRectangle2D.Float(28f * s, 29f * s, 20f * s, 14f * s, 10f * s, 10f * s));

        g2.dispose();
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
