package agabridge.ui;

import java.awt.CardLayout;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.AlphaComposite;
import javax.swing.JPanel;
import javax.swing.Timer;

/** Fade the newly selected page in without retaining old frames or sensitive QR data. */
final class KaroPages extends JPanel {
    private final Timer animation = new Timer(16, e -> repaint());
    private long start;
    private String current;

    KaroPages() {
        super(new CardLayout());
        setOpaque(false);
        addHierarchyListener(e -> { if (!isShowing()) animation.stop(); });
    }

    String currentPage() { return current; }

    void select(String page) {
        if (page.equals(current)) return;
        ((CardLayout) getLayout()).show(this, page);
        if (current != null && isShowing()) {
            start = System.nanoTime();
            animation.start();
        }
        current = page;
    }

    @Override protected void paintChildren(Graphics graphics) {
        if (!animation.isRunning()) {
            super.paintChildren(graphics);
            return;
        }
        float remaining = Math.max(0, 1 - (System.nanoTime() - start) / 170_000_000f);
        if (remaining <= 0) animation.stop();
        Graphics2D g = (Graphics2D) graphics.create();
        g.translate(0, Math.round(remaining*remaining*8));
        super.paintChildren(g);
        g.setComposite(AlphaComposite.SrcOver.derive(.74f*remaining*remaining));
        g.setColor(Theme.BG_SHELL);
        g.fillRect(0,-10,getWidth(),getHeight()+10);
        g.dispose();
    }

    @Override public void removeNotify() {
        animation.stop();
        super.removeNotify();
    }
}
