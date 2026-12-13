package agabridge.ui;

import java.awt.Component;
import java.awt.Container;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Insets;
import javax.swing.JScrollPane;
import javax.swing.SwingUtilities;

/**
 * Daralan alanlarda bilesenleri otomatik olarak alt satira saran ve gercek yuksekligi hesaplayan FlowLayout.
 */
public class WrapLayout extends FlowLayout {
    public WrapLayout() {
        super();
    }

    public WrapLayout(int align) {
        super(align);
    }

    public WrapLayout(int align, int hgap, int vgap) {
        super(align, hgap, vgap);
    }

    @Override
    public Dimension preferredLayoutSize(Container target) {
        return layoutSize(target, true);
    }

    @Override
    public Dimension minimumLayoutSize(Container target) {
        Dimension minimum = layoutSize(target, false);
        minimum.width -= (getHgap() + 1);
        return minimum;
    }

    private Dimension layoutSize(Container target, boolean preferred) {
        synchronized (target.getTreeLock()) {
            int targetWidth = resolveTargetWidth(target);
            if (targetWidth <= 0) {
                targetWidth = Integer.MAX_VALUE;
            }

            int hgap = getHgap();
            int vgap = getVgap();
            Insets insets = target.getInsets();
            int horizontalInsetsAndGap = insets.left + insets.right + (hgap * 2);
            int maxWidth = Math.max(1, targetWidth - horizontalInsetsAndGap);

            Dimension dim = new Dimension(0, 0);
            int rowWidth = 0;
            int rowHeight = 0;

            int nmembers = target.getComponentCount();
            for (int i = 0; i < nmembers; i++) {
                Component m = target.getComponent(i);
                if (m.isVisible()) {
                    Dimension d = preferred ? m.getPreferredSize() : m.getMinimumSize();
                    if (rowWidth > 0 && rowWidth + hgap + d.width > maxWidth) {
                        addRow(dim, rowWidth, rowHeight);
                        rowWidth = 0;
                        rowHeight = 0;
                    }
                    if (rowWidth != 0) {
                        rowWidth += hgap;
                    }
                    rowWidth += d.width;
                    rowHeight = Math.max(rowHeight, d.height);
                }
            }
            addRow(dim, rowWidth, rowHeight);

            dim.width += horizontalInsetsAndGap;
            dim.height += insets.top + insets.bottom + vgap * 2;

            Container scrollPane = SwingUtilities.getAncestorOfClass(JScrollPane.class, target);
            if (scrollPane != null && target.isValid()) {
                dim.width -= (hgap + 1);
            }
            return dim;
        }
    }

    private static int resolveTargetWidth(Container target) {
        Container parent = target.getParent();
        if (parent != null && parent.getWidth() > 0) {
            Insets pIns = parent.getInsets();
            int pAvail = parent.getWidth() - pIns.left - pIns.right;
            if (parent.getLayout() instanceof java.awt.BorderLayout bl) {
                Object constraint = bl.getConstraints(target);
                if (java.awt.BorderLayout.CENTER.equals(constraint)) {
                    int used = 0;
                    Component east = bl.getLayoutComponent(java.awt.BorderLayout.EAST);
                    Component west = bl.getLayoutComponent(java.awt.BorderLayout.WEST);
                    if (east != null && east != target && east.isVisible()) {
                        used += east.getPreferredSize().width + bl.getHgap();
                    }
                    if (west != null && west != target && west.isVisible()) {
                        used += west.getPreferredSize().width + bl.getHgap();
                    }
                    return Math.max(40, pAvail - used);
                }
                if (java.awt.BorderLayout.NORTH.equals(constraint) || java.awt.BorderLayout.SOUTH.equals(constraint)) {
                    return Math.max(40, pAvail);
                }
            } else if (pAvail > 40) {
                return pAvail;
            }
        }
        int w = target.getSize().width;
        if (w > 0) {
            return w;
        }
        Container container = parent;
        int subtract = 0;
        while (container != null) {
            Insets ins = container.getInsets();
            subtract += ins.left + ins.right;
            if (container.getWidth() > 0) {
                return Math.max(40, container.getWidth() - subtract);
            }
            container = container.getParent();
        }
        return 0;
    }

    private void addRow(Dimension dim, int rowWidth, int rowHeight) {
        dim.width = Math.max(dim.width, rowWidth);
        if (dim.height > 0) {
            dim.height += getVgap();
        }
        dim.height += rowHeight;
    }
}
