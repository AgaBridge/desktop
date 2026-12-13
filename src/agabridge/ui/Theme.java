package agabridge.ui;

import java.awt.Color;
import java.awt.Font;
import java.awt.GraphicsEnvironment;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import javax.swing.BorderFactory;
import javax.swing.UIManager;

/**
 * Modern koyu antrasit/obsidyen tema paleti ve olceklenebilir tipografi sabitleri.
 */
public final class Theme {
    public static final Color BG_SHELL = new Color(13, 13, 15);
    public static final Color BG_WORKSPACE = new Color(22, 22, 25);
    public static final Color BG_CARD = new Color(30, 30, 34);
    public static final Color BG_CARD_ALT = new Color(39, 39, 44);
    public static final Color BG_INPUT = new Color(17, 17, 20);

    public static final Color BORDER = new Color(48, 48, 54);
    public static final Color BORDER_SUBTLE = new Color(36, 36, 41);
    public static final Color BORDER_FOCUS = new Color(96, 165, 250);

    public static final Color TEXT_PRIMARY = new Color(244, 244, 245);
    public static final Color TEXT_SECONDARY = new Color(161, 161, 170);
    public static final Color TEXT_MUTED = new Color(113, 113, 122);

    public static final Color PILL_ACTIVE_BG = new Color(244, 244, 245);
    public static final Color PILL_ACTIVE_FG = new Color(17, 17, 20);
    public static final Color RAIL_HOVER_BG = new Color(32, 32, 36);

    public static final Color ACCENT = new Color(59, 130, 246);
    public static final Color ACCENT_HOVER = new Color(37, 99, 235);
    public static final Color SUCCESS = new Color(34, 197, 94);
    public static final Color SUCCESS_BG = new Color(34, 197, 94, 30);
    public static final Color WARNING = new Color(245, 158, 11);
    public static final Color WARNING_BG = new Color(245, 158, 11, 30);
    public static final Color DANGER = new Color(239, 68, 68);
    public static final Color DANGER_BG = new Color(239, 68, 68, 30);
    public static final Color DANGER_HOVER = new Color(220, 38, 38);

    public static final Color PHONE_BADGE_BG = new Color(63, 63, 70);
    public static final Color PHONE_BADGE_FG = new Color(228, 228, 231);
    public static final Color DESKTOP_BADGE_BG = new Color(59, 130, 246, 38);
    public static final Color DESKTOP_BADGE_FG = new Color(147, 197, 253);

    public static final Color SCROLL_THUMB = new Color(72, 72, 82);
    public static final Color SCROLL_THUMB_HOVER = new Color(104, 104, 118);
    public static final Color SCROLL_THUMB_ACTIVE = new Color(132, 132, 148);

    private static final String UI_FAMILY;
    private static final String UI_SEMIBOLD_FAMILY;
    private static final String MONO_FAMILY;

    static {
        Set<String> available = loadAvailableFonts();
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        if (os.contains("win")) {
            UI_FAMILY = pickFirst(available, Font.SANS_SERIF,
                    "Segoe UI", "Inter", "Calibri", "Tahoma");
            UI_SEMIBOLD_FAMILY = pickFirst(available, null,
                    "Segoe UI Semibold");
            MONO_FAMILY = pickFirst(available, Font.MONOSPACED,
                    "Cascadia Mono", "Cascadia Code", "JetBrains Mono", "Consolas");
        } else {
            UI_FAMILY = pickFirst(available, Font.SANS_SERIF,
                    "Inter", "Noto Sans", "Ubuntu", "Cantarell", "DejaVu Sans");
            UI_SEMIBOLD_FAMILY = null;
            MONO_FAMILY = pickFirst(available, Font.MONOSPACED,
                    "JetBrains Mono", "Cascadia Mono", "Fira Code", "Ubuntu Mono", "DejaVu Sans Mono");
        }
    }

    private static final float BASE_TITLE_SIZE = 17f;
    private static final float BASE_SECTION_SIZE = 15f;
    private static final float BASE_BODY_SIZE = 13f;
    private static final float BASE_SMALL_SIZE = 12f;
    private static final float BASE_MONO_SIZE = 14f;

    private static volatile float currentScale = 1.0f;

    public static Font FONT_TITLE = uiSemibold(Math.round(BASE_TITLE_SIZE));
    public static Font FONT_SECTION = uiSemibold(Math.round(BASE_SECTION_SIZE));
    public static Font FONT_BODY = uiFont(Font.PLAIN, Math.round(BASE_BODY_SIZE));
    public static Font FONT_BODY_BOLD = uiSemibold(Math.round(BASE_BODY_SIZE));
    public static Font FONT_SMALL = uiFont(Font.PLAIN, Math.round(BASE_SMALL_SIZE));
    public static Font FONT_SMALL_BOLD = uiSemibold(Math.round(BASE_SMALL_SIZE));
    public static Font FONT_MONO = monoFont(Font.BOLD, Math.round(BASE_MONO_SIZE));

    private Theme() {
    }

    public static float getScale() {
        return currentScale;
    }

    public static int scaled(int px) {
        return Math.max(1, Math.round(px * currentScale));
    }

    public static void setScale(float scale) {
        float clamped = Math.max(0.85f, Math.min(1.40f, scale));
        currentScale = clamped;
        FONT_TITLE = FONT_TITLE.deriveFont(BASE_TITLE_SIZE * clamped);
        FONT_SECTION = FONT_SECTION.deriveFont(BASE_SECTION_SIZE * clamped);
        FONT_BODY = FONT_BODY.deriveFont(BASE_BODY_SIZE * clamped);
        FONT_BODY_BOLD = FONT_BODY_BOLD.deriveFont(BASE_BODY_SIZE * clamped);
        FONT_SMALL = FONT_SMALL.deriveFont(BASE_SMALL_SIZE * clamped);
        FONT_SMALL_BOLD = FONT_SMALL_BOLD.deriveFont(BASE_SMALL_SIZE * clamped);
        FONT_MONO = FONT_MONO.deriveFont(BASE_MONO_SIZE * clamped);
        applyGlobalUIDefaults();
    }

    public static Font uiFont(int style, int size) {
        return new Font(UI_FAMILY, style, size);
    }

    public static Font uiSemibold(int size) {
        if (UI_SEMIBOLD_FAMILY != null) {
            return new Font(UI_SEMIBOLD_FAMILY, Font.PLAIN, size);
        }
        return new Font(UI_FAMILY, Font.BOLD, size);
    }

    public static Font monoFont(int style, int size) {
        return new Font(MONO_FAMILY, style, size);
    }

    /**
     * Swing'in varsayilan acik renkli ipucu (ToolTip), metin secimi ve kaydirma cubugu
     * stillerini koyu tema ile uyumlu hale getirir.
     */
    public static void applyGlobalUIDefaults() {
        UIManager.put("ToolTip.background", BG_CARD_ALT);
        UIManager.put("ToolTip.foreground", TEXT_PRIMARY);
        UIManager.put("ToolTip.font", FONT_SMALL);
        UIManager.put("ToolTip.border", BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(BORDER, 1),
                BorderFactory.createEmptyBorder(4, 9, 4, 9)
        ));

        UIManager.put("ScrollBar.width", 9);
        UIManager.put("ScrollPane.border", BorderFactory.createEmptyBorder());
        UIManager.put("Viewport.background", BG_WORKSPACE);

        UIManager.put("TextField.selectionBackground", ACCENT);
        UIManager.put("TextField.selectionForeground", Color.WHITE);
        UIManager.put("TextArea.selectionBackground", ACCENT);
        UIManager.put("TextArea.selectionForeground", Color.WHITE);
        UIManager.put("Label.font", FONT_BODY);
        UIManager.put("Button.font", FONT_BODY_BOLD);
    }

    private static Set<String> loadAvailableFonts() {
        try {
            return new HashSet<>(Arrays.asList(
                    GraphicsEnvironment.getLocalGraphicsEnvironment().getAvailableFontFamilyNames()
            ));
        } catch (Throwable ignored) {
            return Set.of();
        }
    }

    private static String pickFirst(Set<String> available, String fallback, String... candidates) {
        for (String name : candidates) {
            if (available.contains(name)) {
                return name;
            }
        }
        return fallback;
    }
}
