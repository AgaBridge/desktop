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
 * Karo paleti ve ölçeklenebilir tipografi.
 */
public final class Theme {
    public static final Color BG_SHELL = new Color(0x151412);
    public static final Color BG_WORKSPACE = new Color(0x151412);
    public static final Color BG_CARD = new Color(0x242220);
    public static final Color BG_CARD_ALT = new Color(0x35312d);
    public static final Color BG_INPUT = new Color(0x191816);

    public static final Color BORDER = new Color(0x48413a);
    public static final Color BORDER_SUBTLE = new Color(0x342f2b);
    enum Accent {
        PEACH(Lang.text("Turuncu", "Orange"), 0xffab77, 0xffc69f), VIOLET(Lang.text("Mor", "Purple"), 0xb59aff, 0xdbc6ff),
        MINT("Mint", 0x77debd, 0xbeefda), BLUE(Lang.text("Mavi", "Blue"), 0x80baff, 0xb5ddff);

        final String title;
        final Color color, highlight;
        Accent(String title, int color, int highlight) {
            this.title = title;
            this.color = new Color(color);
            this.highlight = new Color(highlight);
        }
    }

    private static final java.nio.file.Path COLOR_FILE = java.nio.file.Path.of(
            System.getProperty("user.home"), ".agabridge", "accent");
    private static Accent loadAccent() {
        try {
            return Accent.valueOf(java.nio.file.Files.readString(COLOR_FILE).trim());
        } catch (java.io.IOException | IllegalArgumentException e) {
            return Accent.PEACH;
        }
    }
    static Accent accent = loadAccent();
    public static Color ACCENT = accent.color;
    public static Color ACCENT_HOVER = accent.highlight;
    public static Color BORDER_FOCUS = ACCENT;

    static void changeAccent(java.awt.Component root, Accent next) throws java.io.IOException {
        java.nio.file.Files.createDirectories(COLOR_FILE.getParent());
        java.nio.file.Files.writeString(COLOR_FILE, next.name());
        Accent old = accent;
        accent = next;
        ACCENT = PILL_ACTIVE_BG = BORDER_FOCUS = next.color;
        ACCENT_HOVER = next.highlight;
        applyGlobalUIDefaults();
        recolor(root, old);
        root.repaint();
    }

    private static void recolor(java.awt.Component c, Accent old) {
        if (c.getForeground() == old.color) c.setForeground(ACCENT);
        if (c.getBackground() == old.color) c.setBackground(ACCENT);
        if (c instanceof StyledButton button) button.recolor(old);
        if (c instanceof javax.swing.text.JTextComponent text) text.setSelectionColor(ACCENT);
        if (c instanceof java.awt.Container parent) {
            for (var child : parent.getComponents()) recolor(child, old);
        }
    }

    public static final Color TEXT_PRIMARY = new Color(0xfff9f3);
    public static final Color TEXT_SECONDARY = new Color(0xd0c5bb);
    public static final Color TEXT_MUTED = new Color(0xb1a79f);

    public static Color PILL_ACTIVE_BG = ACCENT;
    public static final Color PILL_ACTIVE_FG = new Color(0x291a11);
    public static final Color CONTROL_HOVER = new Color(0x38322c);


    public static final Color SUCCESS = new Color(0x79dbab);
    public static final Color SUCCESS_BG = new Color(34, 197, 94, 30);
    public static final Color WARNING = new Color(0xffb47c);
    public static final Color WARNING_BG = new Color(245, 158, 11, 30);
    public static final Color DANGER = new Color(0xff9087);
    public static final Color DANGER_BG = new Color(239, 68, 68, 30);
    public static final Color DANGER_HOVER = new Color(0xb73836);

    public static final Color PHONE_BADGE_BG = new Color(0x294139);
    public static final Color PHONE_BADGE_FG = new Color(0xa1e6c9);
    public static final Color DESKTOP_BADGE_BG = new Color(0x503526);
    public static final Color DESKTOP_BADGE_FG = new Color(0xffc599);

    public static final Color SCROLL_THUMB = new Color(0x645a52);
    public static final Color SCROLL_THUMB_HOVER = new Color(0x84756a);
    public static final Color SCROLL_THUMB_ACTIVE = new Color(0xbd9680);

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

    private static final float BASE_TITLE_SIZE = 22f;
    private static final float BASE_SECTION_SIZE = 17f;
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
        UIManager.put("TextField.selectionForeground", PILL_ACTIVE_FG);
        UIManager.put("TextArea.selectionBackground", ACCENT);
        UIManager.put("TextArea.selectionForeground", PILL_ACTIVE_FG);
        UIManager.put("Button.disabledText", TEXT_MUTED);
        UIManager.put("ProgressBar.selectionForeground", PILL_ACTIVE_FG);
        UIManager.put("ProgressBar.selectionBackground", TEXT_PRIMARY);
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
