package agabridge.ui;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.GradientPaint;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.geom.RoundRectangle2D;
import javax.swing.JButton;

/**
 * Sol dikey gezinme cubugundaki AgaBridge'e ozgu cift tonlu marka ikonlu ve genisletilebilir buton.
 */
public class RailIconButton extends JButton {
    public enum IconType {
        HOME,
        CLIPBOARD,
        FILES,
        NOTIFICATIONS,
        SCREEN,
        MOUSE,
        GAMEPAD,
        SETTINGS
    }

    private final IconType iconType;
    private final BrandIcons.Kind brandKind;
    private final Color categoryAccent;
    private final String label;
    private boolean active = false;
    private boolean hovered = false;
    private boolean expanded = false;
    private float uiScale = 1.0f;

    public RailIconButton(IconType iconType, String tooltip) {
        this.iconType = iconType;
        this.brandKind = toBrandKind(iconType);
        this.categoryAccent = BrandIcons.accentFor(this.brandKind);
        this.label = tooltip == null ? "" : tooltip;
        setToolTipText(tooltip);
        setFocusPainted(false);
        setBorderPainted(false);
        setContentAreaFilled(false);
        setOpaque(false);
        setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        updateButtonBounds();

        addMouseListener(new MouseAdapter() {
            @Override
            public void mouseEntered(MouseEvent e) {
                hovered = true;
                repaint();
            }

            @Override
            public void mouseExited(MouseEvent e) {
                hovered = false;
                repaint();
            }
        });
    }

    private static BrandIcons.Kind toBrandKind(IconType type) {
        return switch (type) {
            case HOME -> BrandIcons.Kind.HOME;
            case CLIPBOARD -> BrandIcons.Kind.CLIPBOARD;
            case FILES -> BrandIcons.Kind.FILES;
            case NOTIFICATIONS -> BrandIcons.Kind.NOTIFICATIONS;
            case SCREEN -> BrandIcons.Kind.SCREEN;
            case MOUSE -> BrandIcons.Kind.MOUSE;
            case GAMEPAD -> BrandIcons.Kind.GAMEPAD;
            case SETTINGS -> BrandIcons.Kind.SETTINGS;
        };
    }

    public void setActive(boolean active) {
        this.active = active;
        repaint();
    }

    public void setExpanded(boolean expanded) {
        if (this.expanded != expanded) {
            this.expanded = expanded;
            setToolTipText(expanded ? null : label);
            updateButtonBounds();
            revalidate();
            repaint();
        }
    }

    public void setUiScale(float uiScale) {
        float clamped = Math.max(0.85f, Math.min(1.40f, uiScale));
        if (Math.abs(this.uiScale - clamped) > 0.01f) {
            this.uiScale = clamped;
            updateButtonBounds();
            revalidate();
            repaint();
        }
    }

    private void updateButtonBounds() {
        int baseW = expanded ? 172 : 40;
        int baseH = 40;
        Dimension d = new Dimension(
                Math.round(baseW * uiScale),
                Math.round(baseH * uiScale)
        );
        setPreferredSize(d);
        setMinimumSize(d);
        setMaximumSize(d);
    }

    @Override
    protected void paintComponent(Graphics g) {
        Graphics2D g2 = (Graphics2D) g.create();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g2.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);

        int w = getWidth();
        int h = getHeight();
        float arc = 12f * uiScale;
        Color activeAccent = categoryAccent;

        RoundRectangle2D.Float outer = new RoundRectangle2D.Float(1f, 1f, w - 2f, h - 2f, arc, arc);
        if (active) {
            g2.setColor(Theme.BG_CARD);
            g2.fill(outer);
            g2.setPaint(new GradientPaint(
                    0f, 0f, BrandIcons.withAlpha(activeAccent, 46),
                    w * 0.85f, h, BrandIcons.withAlpha(activeAccent, 8)
            ));
            g2.fill(outer);
            g2.setColor(BrandIcons.withAlpha(activeAccent, 95));
            g2.setStroke(new BasicStroke(1f));
            g2.draw(outer);

            // Sol kenarda aktif kategori renginde parlayan dikey vurgu seridi
            g2.setColor(activeAccent);
            float barW = Math.max(3f, 3f * uiScale);
            float barH = Math.max(14f, h * 0.48f);
            g2.fill(new RoundRectangle2D.Float(1.5f, (h - barH) / 2f, barW, barH, barW, barW));
        } else if (hovered) {
            g2.setColor(Theme.RAIL_HOVER_BG);
            g2.fill(outer);
            g2.setColor(BrandIcons.withAlpha(activeAccent, 40));
            g2.setStroke(new BasicStroke(1f));
            g2.draw(outer);
        }

        float iconCx = expanded ? (23f * uiScale) : (w / 2f);
        float iconCy = h / 2f;

        // Ikonun arkasinda yumusak squircle mikro-rozet
        if (expanded) {
            float badgeSize = 26f * uiScale;
            float bx = iconCx - badgeSize / 2f;
            float by = iconCy - badgeSize / 2f;
            float bArc = 8.5f * uiScale;
            RoundRectangle2D.Float badge = new RoundRectangle2D.Float(bx, by, badgeSize, badgeSize, bArc, bArc);
            if (active) {
                g2.setColor(BrandIcons.withAlpha(activeAccent, 44));
                g2.fill(badge);
                g2.setColor(BrandIcons.withAlpha(activeAccent, 115));
                g2.setStroke(new BasicStroke(1f));
                g2.draw(badge);
            } else if (hovered) {
                g2.setColor(BrandIcons.withAlpha(activeAccent, 28));
                g2.fill(badge);
                g2.setColor(BrandIcons.withAlpha(activeAccent, 65));
                g2.setStroke(new BasicStroke(1f));
                g2.draw(badge);
            } else {
                g2.setColor(new Color(24, 24, 29));
                g2.fill(badge);
                g2.setColor(new Color(40, 40, 48));
                g2.setStroke(new BasicStroke(1f));
                g2.draw(badge);
            }
        }

        Color iconPrimary = active
                ? Color.WHITE
                : (hovered ? Theme.TEXT_PRIMARY : new Color(186, 188, 198));
        Color iconAccent = (active || hovered) ? activeAccent : categoryAccent;

        Graphics2D iconG = (Graphics2D) g2.create();
        iconG.translate(iconCx, iconCy);
        float iconScale = uiScale * (expanded ? 0.88f : 0.94f);
        iconG.scale(iconScale, iconScale);
        BrandIcons.draw(iconG, brandKind, iconPrimary, iconAccent, active || hovered);
        iconG.dispose();

        if (expanded && !label.isEmpty()) {
            Font font = active ? Theme.FONT_SMALL_BOLD : Theme.FONT_SMALL;
            g2.setFont(font);
            g2.setColor(active ? Theme.TEXT_PRIMARY : (hovered ? Theme.TEXT_PRIMARY : Theme.TEXT_SECONDARY));
            FontMetrics fm = g2.getFontMetrics();
            int textX = Math.round(44 * uiScale);
            int textY = (h - fm.getHeight()) / 2 + fm.getAscent();
            String display = clipLabel(label, fm, Math.max(24, w - textX - Math.round(10 * uiScale)));
            g2.drawString(display, textX, textY);
        }

        g2.dispose();
    }

    private static String clipLabel(String s, FontMetrics fm, int maxW) {
        if (fm.stringWidth(s) <= maxW) {
            return s;
        }
        StringBuilder sb = new StringBuilder(s);
        while (sb.length() > 1 && fm.stringWidth(sb + "…") > maxW) {
            sb.setLength(sb.length() - 1);
        }
        return sb + "…";
    }
}
