package agabridge.ui;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Arc2D;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Line2D;
import java.awt.geom.Path2D;
import java.awt.geom.RoundRectangle2D;

/**
 * AgaBridge'e ozgu, cift tonlu (duotone) ve marka logosuyla uyumlu vektor ikon cizim kütüphanesi.
 * Tum cizimler (-10..+10) normalize koordinat uzayinda (20x20 mantiksal alan) yapilir.
 */
public final class BrandIcons {
    public enum Kind {
        HOME,
        CLIPBOARD,
        FILES,
        NOTIFICATIONS,
        SCREEN,
        MOUSE,
        GAMEPAD,
        SETTINGS
    }

    private BrandIcons() {
    }

    public static Color accentFor(Kind kind) {
        return switch (kind) {
            case HOME -> new Color(59, 130, 246);          // Elektrik Mavisi (Marka Imzasi)
            case CLIPBOARD -> new Color(56, 189, 248);     // Camgobegi
            case FILES -> new Color(52, 211, 153);         // Zumrut Yesili
            case NOTIFICATIONS -> new Color(251, 113, 133);// Mercan Pembe
            case SCREEN -> new Color(129, 140, 248);       // Indigo
            case MOUSE -> new Color(192, 132, 252);        // Orkide Moru
            case GAMEPAD -> new Color(251, 191, 36);       // Kehribar Altin
            case SETTINGS -> new Color(148, 163, 184);     // Gumus Slate
        };
    }

    /**
     * Ikoni (0, 0) merkezli 20x20 mantiksal uzayda cizer.
     * primary: ana kontur / vurgu rengi, secondary: ic dolgu / ikinci ton rengi, accent: marka vurgusu.
     */
    public static void draw(Graphics2D g, Kind kind, Color primary, Color accent, boolean emphasized) {
        Graphics2D g2 = (Graphics2D) g.create();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g2.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);

        int fillAlpha = emphasized ? 56 : 26;
        Color softFill = withAlpha(accent, fillAlpha);
        Color accentPop = emphasized ? lighten(accent, 0.18f) : withAlpha(accent, 210);

        switch (kind) {
            case HOME -> drawBridgeHubIcon(g2, primary, softFill, accentPop);
            case CLIPBOARD -> drawSyncClipboardIcon(g2, primary, softFill, accentPop);
            case FILES -> drawTransferFilesIcon(g2, primary, softFill, accentPop);
            case NOTIFICATIONS -> drawPulseBellIcon(g2, primary, softFill, accentPop);
            case SCREEN -> drawMirrorCastIcon(g2, primary, softFill, accentPop);
            case MOUSE -> drawTouchpadCursorIcon(g2, primary, softFill, accentPop);
            case GAMEPAD -> drawErgonomicGamepadIcon(g2, primary, softFill, accentPop);
            case SETTINGS -> drawSlidersIcon(g2, primary, softFill, accentPop);
        }
        g2.dispose();
    }

    /**
     * Ana Merkez: AgaBridge logosunun imzasi — birbirine kenetli masaustu ekrani + telefon koprusu.
     */
    private static void drawBridgeHubIcon(Graphics2D g2, Color primary, Color softFill, Color accentPop) {
        // Arka masaustu monitoru (sol ust)
        RoundRectangle2D.Float monitor = new RoundRectangle2D.Float(-8.2f, -6.8f, 11.4f, 8.2f, 2.8f, 2.8f);
        g2.setColor(softFill);
        g2.fill(monitor);
        g2.setColor(primary);
        g2.setStroke(new BasicStroke(1.55f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g2.draw(monitor);
        // Monitor ayagi
        g2.draw(new Line2D.Float(-4.6f, 3.6f, -0.4f, 3.6f));
        g2.draw(new Line2D.Float(-2.5f, 1.5f, -2.5f, 3.6f));

        // On katman: telefon / kopru karti (sag alt, hafif koyu zeminli kesim hissiyle)
        RoundRectangle2D.Float phone = new RoundRectangle2D.Float(0.2f, -2.2f, 7.6f, 9.6f, 2.8f, 2.8f);
        g2.setColor(Theme.BG_SHELL);
        g2.fill(phone);
        g2.setColor(softFill);
        g2.fill(phone);
        g2.setColor(accentPop);
        g2.setStroke(new BasicStroke(1.65f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g2.draw(phone);

        // Telefon icinde mini kopru noktasi (logo imzasi)
        g2.fill(new Ellipse2D.Float(2.9f, 1.5f, 2.2f, 2.2f));
    }

    /**
     * Panolar: Cift katmanli senkronize pano karti ve akici metin satirlari.
     */
    private static void drawSyncClipboardIcon(Graphics2D g2, Color primary, Color softFill, Color accentPop) {
        // Arka golge kart (senkronize ikinci cihaz panosu)
        RoundRectangle2D.Float backCard = new RoundRectangle2D.Float(-3.4f, -6.2f, 10.2f, 12.2f, 3.0f, 3.0f);
        g2.setColor(softFill);
        g2.fill(backCard);
        g2.setColor(withAlpha(primary, 130));
        g2.setStroke(new BasicStroke(1.35f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g2.draw(backCard);

        // On ana pano karti
        RoundRectangle2D.Float frontCard = new RoundRectangle2D.Float(-6.8f, -4.4f, 10.4f, 12.0f, 3.0f, 3.0f);
        g2.setColor(Theme.BG_SHELL);
        g2.fill(frontCard);
        g2.setColor(softFill);
        g2.fill(frontCard);
        g2.setColor(primary);
        g2.setStroke(new BasicStroke(1.55f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g2.draw(frontCard);

        // Ust klips
        RoundRectangle2D.Float clip = new RoundRectangle2D.Float(-4.0f, -6.2f, 4.8f, 2.8f, 1.6f, 1.6f);
        g2.setColor(accentPop);
        g2.fill(clip);

        // Metin satirlari
        g2.setStroke(new BasicStroke(1.45f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g2.setColor(accentPop);
        g2.draw(new Line2D.Float(-4.0f, 0.2f, 1.0f, 0.2f));
        g2.setColor(primary);
        g2.draw(new Line2D.Float(-4.0f, 3.4f, -0.4f, 3.4f));
    }

    /**
     * Dosya Aktarimi: Yumusak dolgulu klasor + cift yonlu dinamik transfer ok ucu.
     */
    private static void drawTransferFilesIcon(Graphics2D g2, Color primary, Color softFill, Color accentPop) {
        Path2D.Float folder = new Path2D.Float();
        folder.moveTo(-7.8f, -4.2f);
        folder.quadTo(-7.8f, -6.2f, -5.8f, -6.2f);
        folder.lineTo(-1.8f, -6.2f);
        folder.lineTo(0.2f, -4.0f);
        folder.lineTo(5.8f, -4.0f);
        folder.quadTo(7.8f, -4.0f, 7.8f, -2.0f);
        folder.lineTo(7.8f, 4.6f);
        folder.quadTo(7.8f, 6.6f, 5.8f, 6.6f);
        folder.lineTo(-5.8f, 6.6f);
        folder.quadTo(-7.8f, 6.6f, -7.8f, 4.6f);
        folder.closePath();

        g2.setColor(softFill);
        g2.fill(folder);
        g2.setColor(primary);
        g2.setStroke(new BasicStroke(1.55f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g2.draw(folder);

        // Iceride iki yonlu hizli transfer oklari
        g2.setColor(accentPop);
        g2.setStroke(new BasicStroke(1.55f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        // Yukari gonder oku (sol)
        g2.draw(new Line2D.Float(-2.2f, 3.6f, -2.2f, -1.0f));
        g2.draw(new Line2D.Float(-4.1f, 0.8f, -2.2f, -1.0f));
        g2.draw(new Line2D.Float(-0.3f, 0.8f, -2.2f, -1.0f));
        // Asagi al oku (sag)
        g2.draw(new Line2D.Float(2.6f, -1.0f, 2.6f, 3.6f));
        g2.draw(new Line2D.Float(0.7f, 1.8f, 2.6f, 3.6f));
        g2.draw(new Line2D.Float(4.5f, 1.8f, 2.6f, 3.6f));
    }

    /**
     * Bildirimler: Zarif kavisli zil + sag ustte canli bildirim noktasi.
     */
    private static void drawPulseBellIcon(Graphics2D g2, Color primary, Color softFill, Color accentPop) {
        Path2D.Float bell = new Path2D.Float();
        bell.moveTo(-5.4f, 3.0f);
        bell.lineTo(-5.4f, -1.4f);
        bell.curveTo(-5.4f, -5.2f, -3.0f, -7.2f, 0f, -7.2f);
        bell.curveTo(3.0f, -7.2f, 5.4f, -5.2f, 5.4f, -1.4f);
        bell.lineTo(5.4f, 3.0f);
        bell.quadTo(6.8f, 4.2f, 7.0f, 4.8f);
        bell.lineTo(-7.0f, 4.8f);
        bell.quadTo(-6.8f, 4.2f, -5.4f, 3.0f);
        bell.closePath();

        g2.setColor(softFill);
        g2.fill(bell);
        g2.setColor(primary);
        g2.setStroke(new BasicStroke(1.55f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g2.draw(bell);

        // Alt zil tokagi
        g2.draw(new Arc2D.Float(-2.1f, 4.4f, 4.2f, 3.2f, 190, 160, Arc2D.OPEN));

        // Sag ustte canli bildirim rozeti (koyu hale + parlak mercan nokta)
        g2.setColor(Theme.BG_SHELL);
        g2.fill(new Ellipse2D.Float(2.4f, -8.0f, 6.0f, 6.0f));
        g2.setColor(accentPop);
        g2.fill(new Ellipse2D.Float(3.4f, -7.0f, 4.0f, 4.0f));
    }

    /**
     * Ekran Yansitma: Genis ekran cercevesi + koseden yansiyan canli yayin dalgalari.
     */
    private static void drawMirrorCastIcon(Graphics2D g2, Color primary, Color softFill, Color accentPop) {
        // Ana ekran cercevesi (sol alt acik — cast dalgalari oradan cikiyor)
        RoundRectangle2D.Float screen = new RoundRectangle2D.Float(-7.8f, -6.4f, 15.6f, 11.4f, 3.2f, 3.2f);
        g2.setColor(softFill);
        g2.fill(screen);

        Path2D.Float frame = new Path2D.Float();
        frame.moveTo(-7.8f, -1.4f);
        frame.lineTo(-7.8f, -3.6f);
        frame.quadTo(-7.8f, -6.4f, -5.0f, -6.4f);
        frame.lineTo(5.0f, -6.4f);
        frame.quadTo(7.8f, -6.4f, 7.8f, -3.6f);
        frame.lineTo(7.8f, 2.2f);
        frame.quadTo(7.8f, 5.0f, 5.0f, 5.0f);
        frame.lineTo(1.2f, 5.0f);

        g2.setColor(primary);
        g2.setStroke(new BasicStroke(1.55f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g2.draw(frame);

        // Sag ustte minik telefon penceresi vurgusu
        g2.setColor(withAlpha(accentPop, 180));
        g2.setStroke(new BasicStroke(1.25f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g2.draw(new RoundRectangle2D.Float(1.4f, -3.8f, 3.8f, 6.2f, 1.4f, 1.4f));

        // Sol alt koseden yayilan 2 yay + kaynak noktasi
        g2.setColor(accentPop);
        g2.setStroke(new BasicStroke(1.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g2.fill(new Ellipse2D.Float(-8.0f, 3.8f, 2.5f, 2.5f));
        g2.draw(new Arc2D.Float(-11.0f, 1.0f, 8.2f, 8.2f, 0, 90, Arc2D.OPEN));
        g2.draw(new Arc2D.Float(-13.8f, -1.8f, 13.8f, 13.8f, 0, 90, Arc2D.OPEN));
    }

    /**
     * Uzak Fare: Dokunmatik touchpad yuzeyi + kosede dinamik imlec oku.
     */
    private static void drawTouchpadCursorIcon(Graphics2D g2, Color primary, Color softFill, Color accentPop) {
        // Touchpad yuzeyi
        RoundRectangle2D.Float pad = new RoundRectangle2D.Float(-8.0f, -6.6f, 14.2f, 12.0f, 3.2f, 3.2f);
        g2.setColor(softFill);
        g2.fill(pad);
        g2.setColor(primary);
        g2.setStroke(new BasicStroke(1.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g2.draw(pad);

        // Sol ustte ince dokunma halkasi + merkez dokunma noktasi
        g2.setColor(withAlpha(accentPop, 165));
        g2.setStroke(new BasicStroke(1.15f));
        g2.draw(new Ellipse2D.Float(-5.1f, -3.9f, 3.6f, 3.6f));
        g2.fill(new Ellipse2D.Float(-3.9f, -2.7f, 1.2f, 1.2f));

        // Alt tus ayirici cizgisi (sol kismi)
        g2.setColor(withAlpha(primary, 130));
        g2.draw(new Line2D.Float(-7.6f, 2.2f, -1.2f, 2.2f));

        // Sag altta keskin modern imlec oku
        Path2D.Float cursor = new Path2D.Float();
        cursor.moveTo(0.8f, -1.6f);
        cursor.lineTo(0.8f, 6.8f);
        cursor.lineTo(3.4f, 4.4f);
        cursor.lineTo(5.6f, 7.6f);
        cursor.lineTo(7.2f, 6.6f);
        cursor.lineTo(5.0f, 3.4f);
        cursor.lineTo(8.0f, 3.0f);
        cursor.closePath();

        g2.setColor(new Color(22, 22, 27));
        g2.setStroke(new BasicStroke(2.0f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g2.draw(cursor);
        g2.setColor(accentPop);
        g2.fill(cursor);
    }

    /**
     * Oyun Kolu: Ergonomik kivrimli konsol kumandasi + D-pad + aksiyon tuslari.
     */
    private static void drawErgonomicGamepadIcon(Graphics2D g2, Color primary, Color softFill, Color accentPop) {
        Path2D.Float body = new Path2D.Float();
        body.moveTo(-4.8f, -5.0f);
        body.lineTo(4.8f, -5.0f);
        body.curveTo(7.2f, -5.0f, 8.6f, -3.0f, 8.8f, 1.4f);
        body.curveTo(9.0f, 4.6f, 7.6f, 6.4f, 5.8f, 6.2f);
        body.curveTo(4.6f, 6.0f, 3.6f, 4.4f, 2.8f, 3.0f);
        body.lineTo(-2.8f, 3.0f);
        body.curveTo(-3.6f, 4.4f, -4.6f, 6.0f, -5.8f, 6.2f);
        body.curveTo(-7.6f, 6.4f, -9.0f, 4.6f, -8.8f, 1.4f);
        body.curveTo(-8.6f, -3.0f, -7.2f, -5.0f, -4.8f, -5.0f);
        body.closePath();

        g2.setColor(softFill);
        g2.fill(body);
        g2.setColor(primary);
        g2.setStroke(new BasicStroke(1.55f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g2.draw(body);

        // Sol D-Pad
        g2.setStroke(new BasicStroke(1.55f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g2.draw(new Line2D.Float(-4.5f, -2.5f, -4.5f, 0.7f));
        g2.draw(new Line2D.Float(-6.1f, -0.9f, -2.9f, -0.9f));

        // Sag parlak aksiyon tuslari
        g2.setColor(accentPop);
        g2.fill(new Ellipse2D.Float(2.4f, -2.6f, 2.2f, 2.2f));
        g2.fill(new Ellipse2D.Float(4.8f, -0.4f, 2.2f, 2.2f));
    }

    /**
     * Ayarlar: Modern 3 yatay hassas kontrol kaydiricisi (sliders).
     */
    private static void drawSlidersIcon(Graphics2D g2, Color primary, Color softFill, Color accentPop) {
        g2.setStroke(new BasicStroke(1.55f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g2.setColor(withAlpha(primary, 175));
        g2.draw(new Line2D.Float(-7.4f, -4.8f, 7.4f, -4.8f));
        g2.draw(new Line2D.Float(-7.4f, 0.0f, 7.4f, 0.0f));
        g2.draw(new Line2D.Float(-7.4f, 4.8f, 7.4f, 4.8f));

        drawSliderKnob(g2, -2.8f, -4.8f, accentPop, primary);
        drawSliderKnob(g2, 3.0f, 0.0f, accentPop, primary);
        drawSliderKnob(g2, -1.2f, 4.8f, primary, primary);
    }

    private static void drawSliderKnob(Graphics2D g2, float cx, float cy, Color fill, Color stroke) {
        Ellipse2D.Float knob = new Ellipse2D.Float(cx - 2.3f, cy - 2.3f, 4.6f, 4.6f);
        g2.setColor(Theme.BG_SHELL);
        g2.fill(knob);
        g2.setColor(fill);
        g2.fill(new Ellipse2D.Float(cx - 1.9f, cy - 1.9f, 3.8f, 3.8f));
        g2.setColor(stroke);
        g2.setStroke(new BasicStroke(1.2f));
        g2.draw(knob);
    }

    public static Color withAlpha(Color c, int alpha) {
        return new Color(c.getRed(), c.getGreen(), c.getBlue(), Math.max(0, Math.min(255, alpha)));
    }

    private static Color lighten(Color c, float amount) {
        int r = Math.min(255, Math.round(c.getRed() + (255 - c.getRed()) * amount));
        int g = Math.min(255, Math.round(c.getGreen() + (255 - c.getGreen()) * amount));
        int b = Math.min(255, Math.round(c.getBlue() + (255 - c.getBlue()) * amount));
        return new Color(r, g, b, c.getAlpha());
    }
}
