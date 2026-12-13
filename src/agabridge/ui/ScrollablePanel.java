package agabridge.ui;

import java.awt.Dimension;
import java.awt.LayoutManager;
import java.awt.Rectangle;
import javax.swing.JPanel;
import javax.swing.Scrollable;
import javax.swing.SwingConstants;

/**
 * JScrollPane icinde yatay genisligi her zaman gorunur alana (viewport) kilitleyen responsive panel.
 * Yatay tasmayi ve sag kenardan kesilmeyi onler, yalnizca dikey kaydirma saglar.
 */
public class ScrollablePanel extends JPanel implements Scrollable {
    private final boolean trackViewportHeight;

    public ScrollablePanel() {
        this(false);
    }

    public ScrollablePanel(boolean trackViewportHeight) {
        this.trackViewportHeight = trackViewportHeight;
        setOpaque(false);
    }

    public ScrollablePanel(LayoutManager layout) {
        this(layout, false);
    }

    public ScrollablePanel(LayoutManager layout, boolean trackViewportHeight) {
        super(layout);
        this.trackViewportHeight = trackViewportHeight;
        setOpaque(false);
    }

    @Override
    public Dimension getPreferredScrollableViewportSize() {
        return getPreferredSize();
    }

    @Override
    public int getScrollableUnitIncrement(Rectangle visibleRect, int orientation, int direction) {
        return orientation == SwingConstants.VERTICAL ? 24 : 16;
    }

    @Override
    public int getScrollableBlockIncrement(Rectangle visibleRect, int orientation, int direction) {
        if (orientation == SwingConstants.VERTICAL) {
            return Math.max(48, visibleRect.height - 32);
        }
        return Math.max(48, visibleRect.width - 32);
    }

    @Override
    public boolean getScrollableTracksViewportWidth() {
        return true;
    }

    @Override
    public boolean getScrollableTracksViewportHeight() {
        return trackViewportHeight;
    }
}
