package agabridge.ui;

import agabridge.model.ConnectionMode;
import agabridge.model.ConnectionState;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.FontMetrics;
import java.awt.GradientPaint;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import javax.swing.JButton;

/** The same shortcuts fit a four-column desktop or a two-column narrow window. */
final class KaroPanel extends ScrollablePanel {
    private static final Color SURFACE = Theme.BG_CARD;
    private static final Color INK = Theme.PILL_ACTIVE_FG;

    private static final BufferedImage QR = Karo.image("qr");
    private static final BufferedImage ARROW = Karo.image("arrow");
    private static final BufferedImage MUSIC = Karo.image("music");

    private final Tile pair, files, clipboard, screen, mouse, game, notifications, settings, media;
    private boolean connected;
    private String device;
    private int unread, transfer = -1, battery = -1;
    private String network = "", track = "", artist = "";
    private boolean playing;
    private BufferedImage cover;
    private final javax.swing.Timer wave = new javax.swing.Timer(55, e -> repaintMedia());
    private final JButton play = new JButton() {
        @Override protected void paintComponent(Graphics graphics) {
            Graphics2D g = (Graphics2D) graphics.create();
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            int d = getWidth(), c = d / 2;
            g.setColor(getModel().isRollover() || hasFocus() ? Theme.ACCENT_HOVER : Theme.ACCENT);
            g.fillOval(0, 0, d, d);
            g.setColor(INK);
            if (playing) {
                g.fillRoundRect(c-6, c-7, 4, 14, 2, 2);
                g.fillRoundRect(c+2, c-7, 4, 14, 2, 2);
            } else g.fillPolygon(new int[]{c-4,c+8,c-4}, new int[]{c-7,c,c+7},3);
            g.dispose();
        }
    };

    private void repaintMedia() { media.repaint(); }

    private void syncWave() {
        if (playing && isShowing()) wave.start(); else wave.stop();
    }

    void updateTrack(String name, String performer, boolean active, BufferedImage artwork) {
        track = name;
        artist = performer;
        playing = active;
        cover = artwork;
        play.setVisible(!track.isEmpty());
        play.getAccessibleContext().setAccessibleName(playing ? Lang.text("Duraklat", "Pause") : Lang.text("Oynat", "Play"));
        media.setToolTipText(track.isEmpty() ? Lang.text("Medya denetimleri", "Media controls") : name + " · " + performer);
        syncWave();
        media.repaint();
    }

    void setUnread(int count) { unread = count; notifications.repaint(); }
    void setTransfer(int percent) { transfer = percent; files.repaint(); }
    void setBattery(int percent) { battery = percent; pair.repaint(); }


    KaroPanel(Runnable details, Runnable openFiles, Runnable openClipboard, Runnable openScreen,
              Runnable openMouse, Runnable openGame, Runnable openNotifications, Runnable openSettings, Runnable togglePlay) {
        super(null);
        pair = tile(Lang.text("Telefonunu bağla", "Connect your phone"), "pair", details);
        files = tile(Lang.text("Dosyalar", "Files"), "files", openFiles);
        clipboard = tile(Lang.text("Pano", "Clipboard"), "clip", openClipboard);
        screen = tile(Lang.text("Ekran yansıtma", "Screen mirroring"), "screen", openScreen);
        mouse = tile(Lang.text("Uzak fare", "Remote mouse"), "mouse", openMouse);
        game = tile(Lang.text("Oyun kolu", "Gamepad"), "game", openGame);
        notifications = tile(Lang.text("Bildirimler", "Notifications"), "alerts", openNotifications);
        settings = tile(Lang.text("Ayarlar", "Settings"), "tune", openSettings);
        media = tile(Lang.text("Medya", "Media"), "media", details);
        media.setLayout(null);
        play.setOpaque(false);
        play.setBorderPainted(false);
        play.setContentAreaFilled(false);
        play.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        play.setToolTipText(Lang.text("Oynat / duraklat", "Play / pause"));
        play.setVisible(false);
        play.addActionListener(e -> togglePlay.run());
        media.add(play);
        addHierarchyListener(e -> {
            if ((e.getChangeFlags() & java.awt.event.HierarchyEvent.SHOWING_CHANGED) != 0) syncWave();
        });
    }

    private Tile tile(String label, String art, Runnable action) {
        Tile tile = new Tile(label, Karo.image(art));
        tile.addActionListener(e -> action.run());
        add(tile);
        return tile;
    }

    void updateConnection(ConnectionState state) {
        connected = state.connected();
        device = state.connectedDeviceName();
        pair.setText(connected ? Lang.text("Bağlı cihaz: ", "Connected device: ") + device : Lang.text("Telefonunu bağla", "Connect your phone"));
        pair.setToolTipText(connected ? device + Lang.text(" · Kontrol merkezi", " · Control center") : Lang.text("QR kodu, eşleştirme kodu veya Bluetooth", "QR code, pairing code or Bluetooth"));
        boolean bt = connected && state.mode() == ConnectionMode.BLUETOOTH;
        network = bt ? "Bluetooth" : "Wi-Fi";
        screen.setEnabled(!bt);
        screen.setToolTipText(bt ? Lang.text("Yansıtma için Wi-Fi bağlantısı gerekli", "Wi-Fi required for mirroring") : null);
        media.setToolTipText(connected ? Lang.text("Telefonun medya denetimlerini aç", "Open phone media controls") : Lang.text("Medya kontrolü için telefonunu bağla", "Connect your phone for media controls"));
        repaint();
    }

    private boolean narrow() {
        return getWidth() < Theme.scaled(650);
    }

    @Override public Dimension getPreferredSize() {
        return new Dimension(0, Theme.scaled(narrow() ? 540 : 370));
    }

    @Override public boolean getScrollableTracksViewportHeight() {
        return getParent() != null && getParent().getHeight() >= getPreferredSize().height;
    }

    @Override public void doLayout() {
        int gap = Theme.scaled(narrow() ? 10 : 13);
        int w = getWidth(), half = (w - gap) / 2;
        if (narrow()) {
            int h = (getHeight() - gap * 4) / 5;
            int top = h * 5 / 4;
            pair.setBounds(0, 0, w, top);
            int y = top + gap;
            for (Tile[] row : new Tile[][]{{files, clipboard}, {screen, mouse}, {game, media}, {notifications, settings}}) {
                int height = row[0] == notifications ? getHeight() - y : h;
                row[0].setBounds(0, y, half, height);
                row[1].setBounds(half + gap, y, w - half - gap, height);
                y += height + gap;
            }
            return;
        }
        int col = (half - gap) / 2, right = half + gap, end = right + col + gap;
        int height = getHeight() - gap * 2;
        int top = height * 42 / 100, mid = height * 33 / 100, bottom = height - top - mid;
        int y = top + gap, last = y + mid + gap;
        pair.setBounds(0, 0, half, top);
        files.setBounds(right, 0, col, top);
        clipboard.setBounds(end, 0, w - end, top);
        screen.setBounds(0, y, half, mid);
        mouse.setBounds(right, y, col, mid);
        game.setBounds(end, y, w - end, mid);
        notifications.setBounds(0, last, col, bottom);
        settings.setBounds(col + gap, last, half - col - gap, bottom);
        media.setBounds(right, last, w - right, bottom);
    }

    private final class Tile extends JButton {
        private final BufferedImage art;
        private float hover;
        private final javax.swing.Timer motion = new javax.swing.Timer(16, e -> animate());

        private void animate() {
            float target = getModel().isRollover() && isEnabled() ? 1 : 0;
            hover += (target - hover) * .22f;
            if (Math.abs(target - hover) < .01f || !isShowing()) {
                hover = target;
                motion.stop();
            }
            repaint();
        }

        @Override public void doLayout() {
            if (this == media) {
                int d = Math.min(Theme.scaled(42), getHeight()/2);
                play.setBounds(getWidth()-d-14, (getHeight()-d)/2, d, d);
            }
        }


        Tile(String title, BufferedImage art) {
            super(title);
            this.art = art;
            setBorderPainted(false);
            setContentAreaFilled(false);
            setOpaque(false);
            setRolloverEnabled(true);
            getModel().addChangeListener(e -> motion.start());
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        }

        private void draw(Graphics2D g, BufferedImage img, int x, int y, int w, int h) {
            if (img == null || w <= 0 || h <= 0) return;
            double scale = Math.min((double) w / img.getWidth(), (double) h / img.getHeight());
            int iw = (int) (img.getWidth() * scale), ih = (int) (img.getHeight() * scale);
            Graphics2D icon = (Graphics2D) g.create();
            if (img == art && hover > 0) {
                icon.translate(x+w/2., y+h/2.-hover*3);
                icon.rotate(-hover*.07);
                icon.scale(1+hover*.065, 1+hover*.065);
                icon.translate(-x-w/2., -y-h/2.);
            }
            icon.drawImage(img, x + (w - iw) / 2, y + (h - ih) / 2, iw, ih, null);
            if (this == pair && connected && img == art) {
                icon.translate(x+(w-iw)/2., y+(h-ih)/2.);
                icon.scale(iw/400., ih/332.);
                icon.rotate(.265, 212, 146);
                icon.setColor(INK);
                icon.fillRoundRect(155, 88, 114, 116, 44, 44);
                icon.setColor(Theme.ACCENT);
                icon.setStroke(new BasicStroke(13, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                icon.drawLine(184,146,204,165);
                icon.drawLine(204,165,240,125);
            }
            icon.dispose();
        }

        private void drawWave(Graphics2D g, int x, int cy, int width, int height) {
            double phase = playing ? System.nanoTime()/180_000_000.0 : 0;
            int n = Math.max(8,width/7), bar = Math.max(2,width/n-3);
            for (int i=0;i<n;i++) {
                double a = Math.abs(Math.sin(i*.52 + phase)*Math.cos(i*.21-phase*.42));
                int h = (int)(height*(.13+.86*a));
                g.setColor(i<n*.6 ? Theme.ACCENT : Theme.ACCENT.darker());
                g.fillRoundRect(x+i*width/n,cy-h/2,bar,h,bar,bar);
            }
        }

        private void label(Graphics2D g, String text, int x, int baseline, int width, int size) {
            g.setFont(Theme.FONT_BODY_BOLD.deriveFont((float) size));
            FontMetrics fm = g.getFontMetrics();
            if (fm.stringWidth(text) > width) {
                int end = text.length();
                while (end > 0 && fm.stringWidth(text.substring(0, end) + "…") > width)
                    end = text.offsetByCodePoints(end, -1);
                text = text.substring(0, end) + "…";
            }
            g.drawString(text, x, baseline);
        }

        @Override protected void paintComponent(Graphics graphics) {
            Graphics2D g = (Graphics2D) graphics.create();
            try {
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
                g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
                int w = getWidth(), h = getHeight(), arc = Math.min(Theme.scaled(48), h / 2);
                int p = Math.min(Theme.scaled(20), Math.min(h / 7, w / 10));
                int size = Math.min(Theme.scaled(18), Math.max(13, w / 10));
                if (this == pair) g.setPaint(new GradientPaint(0, 0, Theme.ACCENT_HOVER, w, h, Theme.ACCENT));
                else g.setColor(SURFACE);
                g.fillRoundRect(0, 0, w, h, arc, arc);
                if (this != pair) {
                    Color tint = this == screen ? new Color(0x75a7ff) : this == mouse ? new Color(0x7fe9bd)
                            : this == clipboard || this == notifications ? new Color(0xbd9aff) : Theme.ACCENT;
                    g.setPaint(new java.awt.RadialGradientPaint(w*.76f, 0f, Math.max(1,w*.84f),
                            new float[]{0,1}, new Color[]{new Color(tint.getRed(),tint.getGreen(),tint.getBlue(),(int)(28+hover*28)), new Color(0,true)}));
                    g.fillRoundRect(0,0,w,h,arc,arc);
                }
                g.setColor(new Color(255,255,255, (int)(18+hover*48)));
                g.drawRoundRect(0,0,w-1,h-1,arc,arc);
                if (getModel().isPressed()) {
                    g.setColor(new Color(0x24000000,true));
                    g.fillRoundRect(0,0,w,h,arc,arc);
                }
                if (hasFocus()) {
                    g.setStroke(new BasicStroke(2));
                    g.setColor(this == pair ? INK : Theme.ACCENT);
                    g.drawRoundRect(2, 2, w - 5, h - 5, arc, arc);
                }
                if (!isEnabled()) g.setComposite(java.awt.AlphaComposite.SrcOver.derive(.48f));
                g.setColor(Theme.TEXT_PRIMARY);
                if (this == pair) {
                    int title = Math.min(Theme.scaled(34), Math.min(h / 5, w / 12));
                    int room = w * 55 / 100 - p;
                    draw(g, art, w * 55 / 100, h / 16, w * 44 / 100, h * 7 / 8);
                    g.setColor(INK);
                    label(g, connected ? Lang.text("Bağlı cihaz", "Connected device") : Lang.text("Telefonunu", "Connect"), p, p + title, room, title);
                    label(g, connected ? device : Lang.text("bağla", "your phone"), p, p + title * 2, room, title);
                    int chipH = Math.min(Theme.scaled(35), h / 4), cy = h - p - chipH;
                    int chipSize = Math.min(Theme.scaled(13), Math.min(chipH * 2 / 5, room / 12));
                    String action = connected ? network + (battery >= 0 ? (Lang.english() ? "  ·  Battery " + battery + "%" : "  ·  Pil %" + battery) : Lang.text("  ·  Bağlı", "  ·  Connected")) : Lang.text("QR kodu göster", "Show QR code");
                    if (connected && cy - (p + title*2) > Theme.scaled(36)) {
                        label(g, Lang.text("Kontrol merkezini aç  ↗", "Open control center  ↗"), p, p+title*2+Theme.scaled(27), room, Theme.scaled(13));
                    }
                    int icon = connected ? 0 : chipH * 2 / 3;
                    int chipW = Math.min(room, g.getFontMetrics(Theme.FONT_BODY_BOLD.deriveFont((float) chipSize))
                            .stringWidth(action) + icon + 24);
                    g.fillRoundRect(p, cy, chipW, chipH, chipH, chipH);
                    if (!connected) draw(g, QR, p + 10, cy + chipH / 4, chipH / 2, chipH / 2);
                    g.setColor(Color.WHITE);
                    label(g, action, p + 12 + icon, cy + chipH / 2 + chipSize / 3, chipW - 20 - icon, chipSize);
                } else if (this == media && !track.isEmpty()) {
                    int side = Math.min(h-2*p, Math.min(w/4,Theme.scaled(80)));
                    draw(g, cover == null ? MUSIC : cover, p,(h-side)/2,side,side);
                    int start = p+side+10;
                    int end = play.getX()-8;
                    if (end-start > 200) {
                        end -= 68;
                        drawWave(g,end+6,h/2,54,Math.min(42,h/2));
                    }
                    g.setColor(Theme.TEXT_PRIMARY);
                    label(g,track,start,h/2-2,end-start,Math.min(size,Theme.scaled(17)));
                    g.setColor(Theme.TEXT_SECONDARY);
                    label(g,artist,start,h/2+Theme.scaled(16),end-start,Theme.scaled(12));
                } else if (this == notifications || this == settings || (this == media && !narrow())) {
                    int icon = this == media ? Theme.scaled(24) : Math.min(Theme.scaled(68), Math.min(w/3,h-14));
                    draw(g, this == media ? MUSIC : art, p, (h - icon) / 2, icon, icon);
                    int start = p + icon + 8;
                    int font = Math.min(size, Math.max(12, (w - start - p) / 6));
                    label(g, getText(), start, h / 2 + font / 3, w - start - p, font);
                    if (this == media) drawWave(g,w/2,h/2,w/2-p,h*3/5);
                    if (this == notifications && unread > 0) {
                        int d = Math.min(Theme.scaled(26),h/3);
                        int x = p + icon - d/2, y = Math.max(3,(h-icon)/2-3);
                        g.setColor(Theme.ACCENT);
                        g.fillOval(x,y,d,d);
                        g.setColor(INK);
                        String count = String.valueOf(unread);
                        int fs = Math.min(Theme.scaled(12),d/2);
                        g.setFont(Theme.FONT_BODY_BOLD.deriveFont((float)fs));
                        g.drawString(count,x+(d-g.getFontMetrics().stringWidth(count))/2,y+d/2+fs/3);
                    }
                } else if (this == screen && !narrow()) {
                    label(g, getText(), p, h / 2, w / 2 - p, Math.min(size, w / 20));
                    g.setColor(new Color(0xb9b5b0));
                    label(g, Lang.text("Telefon ekranını paylaş", "Share phone screen"), p, h / 2 + Theme.scaled(21), w / 2 - p, Theme.scaled(12));
                    draw(g, art, w / 2, h / 12, w / 2 - p, h * 5 / 6);
                } else {
                    int font = Math.min(size, Math.max(12, (w - 2 * p) / 8));
                    draw(g, art, p, h / 16, w - 2 * p, h - p - font - h / 6);
                    label(g, getText(), p, h - p, w - 2 * p - (this == files && transfer >= 0 ? Theme.scaled(45) : 0), font);
                    if (this == files && transfer >= 0) {
                        g.setColor(Theme.ACCENT);
                        int bar = Math.max(4,p/3);
                        g.fillRoundRect(p,h-bar-3,(w-2*p)*transfer/100,bar,bar,bar);
                        String pct = "%" + transfer;
                        label(g,pct,w-p-Theme.scaled(42),h-p,Theme.scaled(46),Theme.scaled(13));
                    } else if (!narrow()) draw(g, ARROW, w - p - 14, p, 14, 14);
                }
            } finally {
                g.dispose();
            }
        }
    }
}
