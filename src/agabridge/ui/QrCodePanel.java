package agabridge.ui;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.WriterException;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.util.EnumMap;
import java.util.Map;
import javax.swing.JPanel;

/**
 * ZXing kullanarak telefon kamerasiyla hizli ve keskin okunabilen gercek QR kod cizer.
 */
public class QrCodePanel extends JPanel {
    private BitMatrix matrix;
    private String lastContent;

    public QrCodePanel(String content) {
        this(content, 224);
    }

    public QrCodePanel(String content, int sizePx) {
        setPreferredSize(new Dimension(sizePx, sizePx));
        setMinimumSize(new Dimension(sizePx, sizePx));
        setMaximumSize(new Dimension(sizePx, sizePx));
        setOpaque(false);
        setSeed(content);
    }

    public void setSeed(String content) {
        String safeContent = (content == null || content.isBlank()) ? "agabridge://pair" : content;
        if (safeContent.equals(lastContent)) {
            return;
        }
        lastContent = safeContent;
        try {
            Map<EncodeHintType, Object> hints = new EnumMap<>(EncodeHintType.class);
            hints.put(EncodeHintType.CHARACTER_SET, "UTF-8");
            // Ekrandan kamera ile hizli okuma icin daha iri moduller (Level L) ve genis quiet zone
            hints.put(EncodeHintType.ERROR_CORRECTION, ErrorCorrectionLevel.L);
            hints.put(EncodeHintType.MARGIN, 2);
            this.matrix = new QRCodeWriter().encode(safeContent, BarcodeFormat.QR_CODE, 0, 0, hints);
        } catch (WriterException ex) {
            this.matrix = null;
        }
        repaint();
    }

    @Override
    protected void paintComponent(Graphics g) {
        super.paintComponent(g);
        Graphics2D g2 = (Graphics2D) g.create();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);

        int size = Math.min(getWidth(), getHeight());
        int xOffset = (getWidth() - size) / 2;
        int yOffset = (getHeight() - size) / 2;

        g2.setColor(Color.WHITE);
        g2.fillRoundRect(xOffset, yOffset, size, size, 20, 20);

        if (matrix != null) {
            // QR modullerini bulaniklastirmamak icin keskin piksel cizimi kullan
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_OFF);
            int gridW = matrix.getWidth();
            int gridH = matrix.getHeight();
            int padding = 10;
            int drawArea = size - (padding * 2);
            int cellSize = Math.max(1, Math.min(drawArea / gridW, drawArea / gridH));
            int originX = xOffset + (size - cellSize * gridW) / 2;
            int originY = yOffset + (size - cellSize * gridH) / 2;

            g2.setColor(Color.BLACK);
            for (int y = 0; y < gridH; y++) {
                for (int x = 0; x < gridW; x++) {
                    if (matrix.get(x, y)) {
                        g2.fillRect(
                                originX + x * cellSize,
                                originY + y * cellSize,
                                cellSize,
                                cellSize
                        );
                    }
                }
            }
        }

        g2.dispose();
    }
}
