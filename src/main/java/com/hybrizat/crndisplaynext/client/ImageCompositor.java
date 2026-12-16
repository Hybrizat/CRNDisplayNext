package com.hybrizat.crndisplaynext.client;

import java.awt.AlphaComposite;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;

/**
 * Composites a source image into the fixed-size buffer a texture is copied from,
 * with the display's fit mode and base colour.
 *
 * <p>Kept separate from {@link DynamicTextureHolder} so the pixel composition can be
 * exercised without Minecraft classes.</p>
 */
final class ImageCompositor {

    private ImageCompositor() {}

    /**
     * A same-size, opaque RGB source can be read straight into the pixel buffer: drawing
     * it at 1:1 over the base colour is an identity copy, and skipping the scratch image
     * avoids a full-size blit on every repaint (the VIS repaints at this size).
     */
    static boolean canCopyDirectly(BufferedImage src, int width, int height) {
        return src.getWidth() == width && src.getHeight() == height
            && src.getType() == BufferedImage.TYPE_INT_RGB;
    }

    /**
     * Paints {@code src} onto {@code target}, which is the width×height ARGB scratch
     * image and may have been used by an earlier repaint.
     */
    static void composeInto(BufferedImage src, BufferedImage target, int width, int height,
                            DynamicTextureHolder.Fit fit, int clearColor) {
        int sourceWidth = src.getWidth();
        int sourceHeight = src.getHeight();
        Graphics2D g = target.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION,
                               RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            // Reset to the empty state a fresh image would have before painting the base
            // colour, since the scratch image is reused across repaints.
            g.setComposite(AlphaComposite.Clear);
            g.fillRect(0, 0, width, height);
            g.setComposite(AlphaComposite.SrcOver);
            // Opaque base: the bars (and any transparent pixel of the source) must not show
            // what is behind the display. The renderer then only needs a single quad.
            g.setColor(new Color(clearColor, true));
            g.fillRect(0, 0, width, height);
            if (fit == DynamicTextureHolder.Fit.STRETCH || sourceWidth <= 0 || sourceHeight <= 0) {
                g.drawImage(src, 0, 0, width, height, null);
            } else {
                double sx = (double) width / sourceWidth;
                double sy = (double) height / sourceHeight;
                double s = fit == DynamicTextureHolder.Fit.COVER ? Math.max(sx, sy) : Math.min(sx, sy);
                int dw = Math.max(1, (int) Math.round(sourceWidth * s));
                int dh = Math.max(1, (int) Math.round(sourceHeight * s));
                g.drawImage(src, (width - dw) / 2, (height - dh) / 2, dw, dh, null);
            }
        } finally {
            g.dispose();
        }
    }
}
