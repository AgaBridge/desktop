package agabridge.ui;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.LayoutManager;
import java.awt.RenderingHints;
import javax.swing.JPanel;

/**
 * Kenarlari yuvarlatilmis ve istege bagli cerceveli kart paneli.
 */
public class RoundedPanel extends JPanel {
    private final int radius;
    private Color borderColor;

    public RoundedPanel(int radius, Color backgroundColor, Color borderColor) {
        this.radius = radius * 2;
        this.borderColor = borderColor;
        setBackground(backgroundColor);
        setOpaque(false);
    }

    public RoundedPanel(int radius, Color backgroundColor, Color borderColor, LayoutManager layout) {
        this(radius, backgroundColor, borderColor);
        setLayout(layout);
    }

    public void setBorderColor(Color borderColor) {
        this.borderColor = borderColor;
        repaint();
    }

    @Override
    protected void paintComponent(Graphics g) {
        Graphics2D g2 = (Graphics2D) g.create();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);

        int w = getWidth();
        int h = getHeight();

        g2.setColor(getBackground());
        g2.fillRoundRect(0, 0, w - 1, h - 1, radius, radius);

        if (borderColor != null && !borderColor.equals(Theme.BORDER_SUBTLE)
                && !(borderColor.equals(Theme.BORDER) && getBackground().equals(Theme.BG_CARD))) {
            g2.setColor(borderColor);
            g2.setStroke(new BasicStroke(1f));
            g2.drawRoundRect(0, 0, w - 1, h - 1, radius, radius);
        }

        g2.dispose();
        super.paintComponent(g);
    }
}
