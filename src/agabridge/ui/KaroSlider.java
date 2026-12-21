package agabridge.ui;

import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.MouseMotionAdapter;
import java.util.function.IntConsumer;
import javax.swing.JComponent;

final class KaroSlider extends JComponent {
    private final int min;
    private final int max;
    private int value;
    private final IntConsumer onChange;

    KaroSlider(int min, int max, int initial, IntConsumer onChange) {
        this.min = min;
        this.max = max;
        this.value = Math.max(min, Math.min(max, initial));
        this.onChange = onChange;

        setPreferredSize(new Dimension(175, 24));
        setMinimumSize(new Dimension(110, 24));
        setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));

        addMouseListener(new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent e) {
                updateFromX(e.getX());
            }
        });
        addMouseMotionListener(new MouseMotionAdapter() {
            @Override
            public void mouseDragged(MouseEvent e) {
                updateFromX(e.getX());
            }
        });
    }

    private void updateFromX(int x) {
        int pad = 9;
        int trackW = Math.max(1, getWidth() - pad * 2);
        double ratio = Math.max(0.0, Math.min(1.0, (x - pad) / (double) trackW));
        int next = min + (int) Math.round(ratio * (max - min));
        if (next != value) {
            value = next;
            repaint();
            if (onChange != null) {
                onChange.accept(value);
            }
        }
    }

    @Override
    protected void paintComponent(Graphics g) {
        Graphics2D g2 = (Graphics2D) g.create();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);

        int pad = 9;
        int w = getWidth();
        int cy = getHeight() / 2;
        int trackW = Math.max(1, w - pad * 2);
        double ratio = (value - min) / (double) (max - min);
        int thumbX = pad + (int) Math.round(ratio * trackW);

        g2.setColor(Theme.BG_CARD_ALT);
        g2.fillRoundRect(pad, cy - 3, trackW, 6, 6, 6);

        g2.setColor(Theme.ACCENT);
        g2.fillRoundRect(pad, cy - 3, Math.max(6, thumbX - pad), 6, 6, 6);

        g2.setColor(Theme.TEXT_PRIMARY);
        g2.fillOval(thumbX - 7, cy - 7, 14, 14);

        g2.dispose();
    }
}
