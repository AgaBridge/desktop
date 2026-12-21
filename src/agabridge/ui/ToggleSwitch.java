package agabridge.ui;

import java.awt.AlphaComposite;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.function.Consumer;
import javax.swing.JComponent;
import javax.swing.Timer;

/**
 * Yumusak gecisli modern anahtar (Toggle Switch) bileseni.
 */
public class ToggleSwitch extends JComponent {
    private boolean selected;
    private float thumbProgress;
    private final Timer animTimer;
    private final Consumer<Boolean> onChange;

    public ToggleSwitch(boolean initialSelected, Consumer<Boolean> onChange) {
        this.selected = initialSelected;
        this.thumbProgress = initialSelected ? 1f : 0f;
        this.onChange = onChange;

        setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));

        animTimer = new Timer(16, e -> step());

        addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (isEnabled()) {
                    setSelected(!selected, true);
                }
            }
        });
    }

    @Override
    public void setEnabled(boolean enabled) {
        super.setEnabled(enabled);
        setCursor(Cursor.getPredefinedCursor(enabled ? Cursor.HAND_CURSOR : Cursor.DEFAULT_CURSOR));
        repaint();
    }

    @Override
    public Dimension getPreferredSize() {
        return new Dimension(Theme.scaled(44), Theme.scaled(24));
    }

    @Override
    public Dimension getMinimumSize() {
        return getPreferredSize();
    }

    @Override
    public Dimension getMaximumSize() {
        return getPreferredSize();
    }

    public boolean isSelected() {
        return selected;
    }

    public void setSelected(boolean selected, boolean notify) {
        this.selected = selected;
        animTimer.start();
        if (notify && onChange != null) {
            onChange.accept(selected);
        }
    }

    private void step() {
        float target = selected ? 1f : 0f;
        float diff = target - thumbProgress;
        if (Math.abs(diff) < 0.06f) {
            thumbProgress = target;
            animTimer.stop();
        } else {
            thumbProgress += diff * 0.35f;
        }
        repaint();
    }

    @Override
    protected void paintComponent(Graphics g) {
        Graphics2D g2 = (Graphics2D) g.create();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        if (!isEnabled()) {
            g2.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, 0.45f));
        }

        int w = getWidth();
        int h = getHeight();

        Color trackColor = blend(Theme.SCROLL_THUMB, Theme.ACCENT, thumbProgress);
        g2.setColor(trackColor);
        g2.fillRoundRect(0, 0, w, h, h, h);

        int inset = Math.max(3, Math.round(h * 0.125f));
        int knobSize = Math.max(10, h - inset * 2);
        int minX = inset;
        int maxX = w - knobSize - inset;
        int knobX = Math.round(minX + (maxX - minX) * thumbProgress);

        g2.setColor(blend(Theme.TEXT_PRIMARY, Theme.PILL_ACTIVE_FG, thumbProgress));
        g2.fillOval(knobX, inset, knobSize, knobSize);

        g2.dispose();
    }

    private static Color blend(Color a, Color b, float t) {
        int r = Math.round(a.getRed() + (b.getRed() - a.getRed()) * t);
        int g = Math.round(a.getGreen() + (b.getGreen() - a.getGreen()) * t);
        int bl = Math.round(a.getBlue() + (b.getBlue() - a.getBlue()) * t);
        return new Color(r, g, bl);
    }
}
