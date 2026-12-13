package agabridge.ui;

import java.awt.Adjustable;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.JScrollBar;
import javax.swing.JScrollPane;
import javax.swing.ScrollPaneConstants;
import javax.swing.plaf.basic.BasicScrollBarUI;

/**
 * Ince, seffaf kanalli ve uzerine gelindiginde hafifce genisleyen modern kaydirma cubugu.
 */
public class ModernScrollBarUI extends BasicScrollBarUI {
    private static final int BAR_THICKNESS = 9;

    public static void styleScrollPane(JScrollPane scroll, boolean allowHorizontal) {
        if (scroll == null) {
            return;
        }
        scroll.setBorder(BorderFactory.createEmptyBorder());
        scroll.setViewportBorder(null);
        scroll.setHorizontalScrollBarPolicy(
                allowHorizontal
                        ? ScrollPaneConstants.HORIZONTAL_SCROLLBAR_AS_NEEDED
                        : ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER
        );
        scroll.setVerticalScrollBarPolicy(ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED);

        JScrollBar vBar = scroll.getVerticalScrollBar();
        if (vBar != null) {
            vBar.setUI(new ModernScrollBarUI());
            vBar.setOpaque(false);
            vBar.setPreferredSize(new Dimension(BAR_THICKNESS, 0));
            vBar.setUnitIncrement(18);
        }

        JScrollBar hBar = scroll.getHorizontalScrollBar();
        if (hBar != null) {
            hBar.setUI(new ModernScrollBarUI());
            hBar.setOpaque(false);
            hBar.setPreferredSize(new Dimension(0, BAR_THICKNESS));
            hBar.setUnitIncrement(18);
        }

        JPanel corner = new JPanel();
        corner.setOpaque(false);
        scroll.setCorner(ScrollPaneConstants.LOWER_RIGHT_CORNER, corner);
    }

    @Override
    public void installUI(JComponent c) {
        super.installUI(c);
        c.setOpaque(false);
    }

    @Override
    protected void configureScrollBarColors() {
        thumbColor = Theme.SCROLL_THUMB;
        thumbDarkShadowColor = Theme.SCROLL_THUMB;
        thumbHighlightColor = Theme.SCROLL_THUMB;
        thumbLightShadowColor = Theme.SCROLL_THUMB;
        trackColor = new Color(0, 0, 0, 0);
    }

    @Override
    protected JButton createDecreaseButton(int orientation) {
        return zeroButton();
    }

    @Override
    protected JButton createIncreaseButton(int orientation) {
        return zeroButton();
    }

    private JButton zeroButton() {
        JButton btn = new JButton();
        btn.setPreferredSize(new Dimension(0, 0));
        btn.setMinimumSize(new Dimension(0, 0));
        btn.setMaximumSize(new Dimension(0, 0));
        btn.setFocusable(false);
        btn.setOpaque(false);
        btn.setBorderPainted(false);
        return btn;
    }

    @Override
    protected Dimension getMinimumThumbSize() {
        if (scrollbar != null && scrollbar.getOrientation() == Adjustable.HORIZONTAL) {
            return new Dimension(28, BAR_THICKNESS);
        }
        return new Dimension(BAR_THICKNESS, 28);
    }

    @Override
    protected void paintTrack(Graphics g, JComponent c, Rectangle trackBounds) {
        // Seffaf track: arka planla butunlesir, gri/beyaz kutu cizilmez.
    }

    @Override
    protected void paintThumb(Graphics g, JComponent c, Rectangle thumbBounds) {
        if (thumbBounds.isEmpty() || !scrollbar.isEnabled()) {
            return;
        }
        Graphics2D g2 = (Graphics2D) g.create();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);

        boolean active = isDragging;
        boolean hover = isThumbRollover();
        g2.setColor(active ? Theme.SCROLL_THUMB_ACTIVE : (hover ? Theme.SCROLL_THUMB_HOVER : Theme.SCROLL_THUMB));

        if (scrollbar.getOrientation() == Adjustable.VERTICAL) {
            int thickness = (hover || active) ? 6 : 4;
            int x = thumbBounds.x + (thumbBounds.width - thickness) / 2;
            int y = thumbBounds.y + 3;
            int h = Math.max(16, thumbBounds.height - 6);
            g2.fillRoundRect(x, y, thickness, h, thickness, thickness);
        } else {
            int thickness = (hover || active) ? 6 : 4;
            int y = thumbBounds.y + (thumbBounds.height - thickness) / 2;
            int x = thumbBounds.x + 3;
            int w = Math.max(16, thumbBounds.width - 6);
            g2.fillRoundRect(x, y, w, thickness, thickness, thickness);
        }

        g2.dispose();
    }
}
