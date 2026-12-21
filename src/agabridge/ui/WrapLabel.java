package agabridge.ui;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Container;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.Insets;
import javax.swing.BorderFactory;
import javax.swing.JTextArea;
import javax.swing.SwingUtilities;
import javax.swing.text.View;

/**
 * Genislik daraldiginda metni alt satirlara tasmadan ve dikey kesilmeden saran cok satirli etiket.
 * JLabel("<html>") aksine sarilmis gercek yuksekligi BoxLayout ve BorderLayout'a dogru bildirir.
 */
public class WrapLabel extends JTextArea {
    private String sourceText;

    @Override public void setText(String text) {
        sourceText = text;
        super.setText(text);
    }

    void refreshLanguage() {
        String updated = Lang.current(sourceText);
        if (sourceText != updated) setText(updated);
    }

    private int lastMeasuredWidth = -1;

    public WrapLabel(String text, Font font, Color foreground) {
        super(text == null ? "" : text);
        setEditable(false);
        setFocusable(false);
        setOpaque(false);
        setLineWrap(true);
        setWrapStyleWord(true);
        setBorder(BorderFactory.createEmptyBorder());
        setHighlighter(null);
        setFont(font);
        setForeground(foreground);
        setAlignmentX(LEFT_ALIGNMENT);
    }

    @Override
    public Dimension getMinimumSize() {
        Dimension pref = getPreferredSize();
        return new Dimension(0, pref.height);
    }

    @Override
    public Dimension getMaximumSize() {
        Dimension pref = getPreferredSize();
        return new Dimension(Integer.MAX_VALUE, Math.max(pref.height, 16));
    }

    @Override
    public Dimension getPreferredSize() {
        int availW = resolveAvailableWidth();
        if (availW > 20) {
            int h = measureHeightForWidth(availW);
            return new Dimension(availW, h);
        }
        return super.getPreferredSize();
    }

    private int resolveAvailableWidth() {
        int selfW = getWidth();
        Container parent = getParent();
        if (parent != null && parent.getWidth() > 0) {
            Insets pIns = parent.getInsets();
            int pAvail = parent.getWidth() - pIns.left - pIns.right;
            if (parent.getLayout() instanceof BorderLayout bl) {
                int used = 0;
                java.awt.Component east = bl.getLayoutComponent(BorderLayout.EAST);
                java.awt.Component west = bl.getLayoutComponent(BorderLayout.WEST);
                if (east != null && east != this && east.isVisible()) {
                    used += east.getPreferredSize().width + bl.getHgap();
                }
                if (west != null && west != this && west.isVisible()) {
                    used += west.getPreferredSize().width + bl.getHgap();
                }
                int centerAvail = Math.max(40, pAvail - used);
                return selfW > 0 ? Math.min(selfW, centerAvail) : centerAvail;
            }
            if (pAvail > 40) {
                return pAvail;
            }
        }
        if (selfW > 20) {
            return selfW;
        }
        // Ilk layout oncesi ust kaplardan yaklasik genislik cikar
        Container c = parent;
        int subtract = 0;
        while (c != null) {
            Insets ins = c.getInsets();
            subtract += ins.left + ins.right;
            if (c.getWidth() > 0) {
                return Math.max(80, c.getWidth() - subtract);
            }
            c = c.getParent();
        }
        return 0;
    }

    private int measureHeightForWidth(int width) {
        Insets ins = getInsets();
        int innerW = Math.max(20, width - ins.left - ins.right);
        View rootView = getUI() != null ? getUI().getRootView(this) : null;
        if (rootView == null) {
            return super.getPreferredSize().height;
        }
        rootView.setSize((float) innerW, 100_000f);
        int textH = (int) Math.ceil(rootView.getPreferredSpan(View.Y_AXIS));
        return Math.max(getFontMetrics(getFont()).getHeight(), textH) + ins.top + ins.bottom + 2;
    }

    @Override
    public void setBounds(int x, int y, int width, int height) {
        super.setBounds(x, y, width, height);
        if (width > 20 && width != lastMeasuredWidth) {
            lastMeasuredWidth = width;
            int neededH = measureHeightForWidth(width);
            if (Math.abs(neededH - height) > 2) {
                SwingUtilities.invokeLater(() -> {
                    revalidate();
                    Container p = getParent();
                    if (p != null) {
                        p.revalidate();
                    }
                });
            }
        }
    }
}
