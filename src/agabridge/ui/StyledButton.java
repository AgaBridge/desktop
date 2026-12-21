package agabridge.ui;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Insets;
import java.awt.RenderingHints;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import javax.swing.JButton;
import javax.swing.Timer;

/**
 * Yumusak gecisli hover animasyonlu ve ince cerceveli modern buton.
 */
public class StyledButton extends JButton {
    private Color baseColor;
    private Color hoverColor;
    private Color borderColor;
    private float hoverProgress = 0f;
    private boolean hovered = false;
    private boolean pressed = false;
    private final int radius;
    private int minHeight = 34;
    private final Timer animTimer;

    public StyledButton(String text, Color baseColor, Color hoverColor, Color textColor) {
        this(text, baseColor, hoverColor, textColor, 12, Theme.FONT_BODY_BOLD, null);
    }

    public StyledButton(String text, Color baseColor, Color hoverColor, Color textColor, int radius, Font font) {
        this(text, baseColor, hoverColor, textColor, radius, font, null);
    }

    public StyledButton(String text, Color baseColor, Color hoverColor, Color textColor, int radius, Font font, Color borderColor) {
        super(text);
        this.baseColor = baseColor;
        this.hoverColor = hoverColor;
        this.borderColor = borderColor;
        this.radius = radius * 3;

        setForeground(textColor);
        setFont(font);
        setFocusPainted(false);
        setRolloverEnabled(true);
        setBorderPainted(false);
        setContentAreaFilled(false);
        setOpaque(false);
        setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        setMargin(new Insets(8, 15, 8, 15));

        animTimer = new Timer(16, e -> stepAnimation());

        addMouseListener(new MouseAdapter() {
            @Override
            public void mouseEntered(MouseEvent e) {
                if (isEnabled()) {
                    hovered = true;
                    animTimer.start();
                }
            }

            @Override
            public void mouseExited(MouseEvent e) {
                hovered = false;
                pressed = false;
                animTimer.start();
            }

            @Override
            public void mousePressed(MouseEvent e) {
                if (isEnabled()) {
                    pressed = true;
                    repaint();
                }
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                pressed = false;
                repaint();
            }
        });
    }

    public void setColors(Color baseColor, Color hoverColor, Color textColor) {
        this.baseColor = baseColor;
        this.hoverColor = hoverColor;
        setForeground(textColor);
        repaint();
    }

    void recolor(Theme.Accent old) {
        if (baseColor == old.color) baseColor = Theme.ACCENT;
        if (hoverColor == old.highlight) hoverColor = Theme.ACCENT_HOVER;
        if (borderColor == old.color) borderColor = Theme.ACCENT;
    }

    private void stepAnimation() {
        float target = hovered ? 1f : 0f;
        float diff = target - hoverProgress;
        if (Math.abs(diff) < 0.08f) {
            hoverProgress = target;
            animTimer.stop();
        } else {
            hoverProgress += diff * 0.35f;
        }
        repaint();
    }

    public int getMinHeight() {
        return minHeight;
    }

    public void setMinHeight(int minHeight) {
        this.minHeight = minHeight;
        revalidate();
    }

    @Override
    public Dimension getPreferredSize() {
        Dimension d = super.getPreferredSize();
        return new Dimension(d.width + 4, Math.max(d.height, minHeight));
    }

    @Override
    protected void paintComponent(Graphics g) {
        Graphics2D g2 = (Graphics2D) g.create();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);

        int w = getWidth();
        int h = getHeight();

        Color fill;
        if (!isEnabled()) {
            fill = Theme.BORDER_SUBTLE;
        } else if (pressed) {
            fill = hoverColor.darker();
        } else {
            fill = interpolateColor(baseColor, hoverColor, hoverProgress);
        }

        g2.setColor(fill);
        g2.fillRoundRect(0, 0, w - 1, h - 1, radius, radius);

        if (hasFocus() || (borderColor != null && !Theme.BORDER_SUBTLE.equals(borderColor))) {
            g2.setColor(hasFocus() ? Theme.TEXT_PRIMARY : borderColor);
            g2.setStroke(new BasicStroke(1f));
            g2.drawRoundRect(0, 0, w - 1, h - 1, radius, radius);
        }

        g2.dispose();
        super.paintComponent(g);
    }

    private static Color interpolateColor(Color c1, Color c2, float t) {
        int r = Math.round(c1.getRed() + (c2.getRed() - c1.getRed()) * t);
        int g = Math.round(c1.getGreen() + (c2.getGreen() - c1.getGreen()) * t);
        int b = Math.round(c1.getBlue() + (c2.getBlue() - c1.getBlue()) * t);
        int a = Math.round(c1.getAlpha() + (c2.getAlpha() - c1.getAlpha()) * t);
        return new Color(r, g, b, a);
    }
}
