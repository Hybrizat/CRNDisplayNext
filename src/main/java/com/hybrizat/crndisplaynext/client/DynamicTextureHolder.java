package com.hybrizat.crndisplaynext.client;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.util.concurrent.CompletableFuture;

/**
 * Manages NativeImage + DynamicTexture for the graphics display.
 *
 * <p>All downloads are server-driven (see FetchImagePayload / ImageDataPayload);
 * this class only receives bytes. Decoding runs on the worker thread
 * {@link ImageExecutors#CLIENT_DECODE}; the GL upload stays on the main thread.</p>
 */
public class DynamicTextureHolder implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(DynamicTextureHolder.class);

    /** How the source image is mapped onto the texture. */
    public enum Fit {
        /** Scale to the target size, distorting the aspect ratio. */
        STRETCH,
        /** Keep the aspect ratio, leaving transparent bars. */
        CONTAIN,
        /** Keep the aspect ratio, cropping the overflow. */
        COVER
    }

    private NativeImage image;
    private DynamicTexture texture;
    private ResourceLocation id;
    private int width, height;
    /** Size of the last decoded source image, before scaling. */
    private int sourceWidth, sourceHeight;
    private Fit fit = Fit.CONTAIN;
    /** ARGB painted behind the image inside the texture, so letterbox bars are opaque. */
    private int clearColor = 0x00000000;
    private boolean ready, closed;

    public DynamicTextureHolder(int w, int h) {
        this.width = w; this.height = h;
        allocate(w, h);
    }

    /**
     * Sets how the image is mapped onto the texture.
     *
     * @return true when the fit actually changed — the already decoded pixels then
     *         match the old fit and the caller has to reload the image.
     */
    public boolean setFit(Fit f) {
        Fit next = f == null ? Fit.CONTAIN : f;
        if (next == fit) return false;
        fit = next;
        return true;
    }
    public Fit getFit() { return fit; }
    /** ARGB colour the image is composited over (bars, transparent pixels). */
    public void setClearColor(int argb) { this.clearColor = argb; }
    /** Marks the texture as not ready so the caller re-requests its image. */
    public void resetReady() { ready = false; }
    public int getSourceWidth() { return sourceWidth; }
    public int getSourceHeight() { return sourceHeight; }

    private void allocate(int w, int h) {
        freeGl();
        width = w; height = h;
        image = new NativeImage(NativeImage.Format.RGBA, w, h, false);
        fillColor(0x00000000);
        texture = new DynamicTexture(image);
        id = Minecraft.getInstance().getTextureManager().register("crndisplaynext/gfx_", texture);
        // DynamicTexture installs GL_NEAREST; a photo scaled down to a few dozen
        // pixels on screen looks blocky with it.
        texture.setFilter(true, false);
    }

    /** Reallocate the texture; the server re-delivers the image on next request. */
    public void resize(int w, int h) {
        if (w == width && h == height) return;
        allocate(w, h);
    }

    private void freeGl() {
        if (texture != null) { Minecraft.getInstance().getTextureManager().release(id); texture.close(); texture = null; }
        if (image != null) { image.close(); image = null; }
        ready = false;
    }

    public void markReady() { if (!closed) ready = true; }

    // NOTE: NativeImage (MC 1.21.1) stores pixels in native memory; getPixelsRGBA()
    // returns a throwaway copy, so bulk array writes are a silent no-op.
    // Per-pixel setPixelRGBA is the correct write path - do not 'optimize' this away.
    public void fillColor(int argb) {
        if (image == null) return;
        int abgr = argbToAbgr(argb);
        for (int y = 0; y < height; y++)
            for (int x = 0; x < width; x++)
                image.setPixelRGBA(x, y, abgr);
    }

    // Same native-memory caveat as fillColor: write per pixel via setPixelRGBA only.
    public void copyFromBuffered(BufferedImage src) {
        if (image == null || src == null) return;
        sourceWidth = src.getWidth();
        sourceHeight = src.getHeight();

        // Always repaint into a fresh buffer so nothing from the previous image (bars,
        // transparent pixels) survives into the new one.
        BufferedImage scaled = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        var g = scaled.createGraphics();
        g.setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION,
                           java.awt.RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        // Opaque base: the bars (and any transparent pixel of the source) must not show
        // what is behind the display. The renderer then only needs a single quad.
        g.setColor(new java.awt.Color(clearColor, true));
        g.fillRect(0, 0, width, height);
        if (fit == Fit.STRETCH || sourceWidth <= 0 || sourceHeight <= 0) {
            g.drawImage(src, 0, 0, width, height, null);
        } else {
            double sx = (double) width / sourceWidth;
            double sy = (double) height / sourceHeight;
            double s = fit == Fit.COVER ? Math.max(sx, sy) : Math.min(sx, sy);
            int dw = Math.max(1, (int) Math.round(sourceWidth * s));
            int dh = Math.max(1, (int) Math.round(sourceHeight * s));
            g.drawImage(src, (width - dw) / 2, (height - dh) / 2, dw, dh, null);
        }
        g.dispose();

        for (int y = 0; y < height; y++)
            for (int x = 0; x < width; x++)
                image.setPixelRGBA(x, y, argbToAbgr(scaled.getRGB(x, y)));
    }

    public void upload() { if (texture != null) texture.upload(); }

    /**
     * Decode server-delivered image bytes on the worker thread, then copy +
     * upload on the main thread.
     *
     * <p>The current image stays visible while the new one decodes (no
     * blanking): the texture is swapped only once the new pixels have been
     * uploaded, so a re-delivery never causes a visible flash.
     *
     * @param onSuccess invoked on the main thread after the new image is uploaded
     * @param onFailure invoked on the main thread if the bytes cannot be decoded
     */
    public void loadBytes(byte[] data, Runnable onSuccess, Runnable onFailure) {
        Runnable ok = onSuccess == null ? () -> {} : onSuccess;
        Runnable fail = onFailure == null ? () -> {} : onFailure;
        if (closed || data == null || data.length == 0) { fail.run(); return; }
        CompletableFuture.runAsync(() -> {
            BufferedImage bi;
            try {
                bi = ImageIO.read(new ByteArrayInputStream(data));
            } catch (Exception e) {
                LOG.error("Failed to decode image bytes", e);
                bi = null;
            }
            if (bi == null) {
                LOG.warn("Cannot decode delivered image bytes");
                Minecraft.getInstance().execute(fail);
                return;
            }
            final BufferedImage img = bi;
            Minecraft.getInstance().execute(() -> {
                if (closed) { fail.run(); return; }
                copyFromBuffered(img);
                upload();
                ready = true;
                ok.run();
            });
        }, ImageExecutors.CLIENT_DECODE);
    }

    /** Compatibility overload without completion callbacks. */
    public void loadBytes(byte[] data) {
        loadBytes(data, null, null);
    }

    public boolean isReady() { return ready && !closed; }
    public ResourceLocation getId() { return id; }
    public int getWidth() { return width; }
    public int getHeight() { return height; }

    public static int argbToAbgr(int argb) {
        int a = (argb>>24)&0xFF, r = (argb>>16)&0xFF, g = (argb>>8)&0xFF, b = argb&0xFF;
        return (a<<24)|(b<<16)|(g<<8)|r;
    }

    @Override public void close() {
        if (closed) return;
        closed = true;
        Minecraft.getInstance().execute(this::freeGl);
    }
}