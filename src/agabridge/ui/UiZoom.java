package agabridge.ui;

import java.awt.Component;
import java.awt.Container;
import java.awt.Font;
import java.awt.Insets;
import javax.swing.JComponent;

/**
 * Tum Swing bilesen agacini canli olarak olceklendirir (Zoom In / Out: %85 - %140).
 */
public final class UiZoom {
    public static final int MIN_PERCENT = 85;
    public static final int MAX_PERCENT = 140;
    public static final int STEP_PERCENT = 10;

    private static final String PROP_BASE_FONT = "agabridge.baseFontSize";
    private static final String PROP_BASE_MIN_H = "agabridge.baseMinHeight";
    private static final String PROP_BASE_INSETS = "agabridge.baseInsets";
    public static final String PROP_SKIP_ZOOM = "agabridge.skipZoom";

    private static float appliedScale = 1.0f;

    private UiZoom() {
    }

    public static int clampPercent(int zoomPercent) {
        return Math.max(MIN_PERCENT, Math.min(MAX_PERCENT, zoomPercent));
    }

    public static void apply(Component root, int zoomPercent) {
        int clamped = clampPercent(zoomPercent);
        float newScale = clamped / 100f;
        Theme.setScale(newScale);
        if (root != null) {
            walkAndScale(root, newScale);
            root.revalidate();
            root.repaint();
        }
        appliedScale = newScale;
    }

    private static void walkAndScale(Component comp, float newScale) {
        if (comp instanceof JComponent jc) {
            if (Boolean.TRUE.equals(jc.getClientProperty(PROP_SKIP_ZOOM))) {
                return;
            }
            Font font = jc.getFont();
            if (font != null) {
                Object stored = jc.getClientProperty(PROP_BASE_FONT);
                float baseSize;
                if (stored instanceof Number n) {
                    baseSize = n.floatValue();
                } else {
                    baseSize = font.getSize2D() / Math.max(0.5f, appliedScale);
                    jc.putClientProperty(PROP_BASE_FONT, baseSize);
                }
                float targetSize = Math.max(9f, Math.round(baseSize * newScale * 2f) / 2f);
                if (Math.abs(font.getSize2D() - targetSize) > 0.05f) {
                    jc.setFont(font.deriveFont(targetSize));
                }
            }
            if (jc instanceof StyledButton sb) {
                Object storedH = sb.getClientProperty(PROP_BASE_MIN_H);
                int baseH;
                if (storedH instanceof Number n) {
                    baseH = n.intValue();
                } else {
                    baseH = Math.max(16, Math.round(sb.getMinHeight() / Math.max(0.5f, appliedScale)));
                    sb.putClientProperty(PROP_BASE_MIN_H, baseH);
                }
                sb.setMinHeight(Math.max(18, Math.round(baseH * newScale)));

                Object storedInsets = sb.getClientProperty(PROP_BASE_INSETS);
                Insets baseInsets;
                if (storedInsets instanceof Insets ins) {
                    baseInsets = ins;
                } else {
                    Insets cur = sb.getMargin();
                    float div = Math.max(0.5f, appliedScale);
                    baseInsets = cur == null
                            ? new Insets(6, 12, 6, 12)
                            : new Insets(
                                    Math.round(cur.top / div),
                                    Math.round(cur.left / div),
                                    Math.round(cur.bottom / div),
                                    Math.round(cur.right / div)
                            );
                    sb.putClientProperty(PROP_BASE_INSETS, baseInsets);
                }
                sb.setMargin(new Insets(
                        Math.max(2, Math.round(baseInsets.top * newScale)),
                        Math.max(4, Math.round(baseInsets.left * newScale)),
                        Math.max(2, Math.round(baseInsets.bottom * newScale)),
                        Math.max(4, Math.round(baseInsets.right * newScale))
                ));
            } else if (jc instanceof RailIconButton rib) {
                rib.setUiScale(newScale);
            }
        }
        if (comp instanceof Container container) {
            for (Component child : container.getComponents()) {
                walkAndScale(child, newScale);
            }
        }
    }
}
