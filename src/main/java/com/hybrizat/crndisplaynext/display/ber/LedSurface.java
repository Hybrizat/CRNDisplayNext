package com.hybrizat.crndisplaynext.display.ber;

import com.hybrizat.crndisplaynext.client.DynamicTextureHolder;
import com.hybrizat.crndisplaynext.client.TextureHolderSweeper;
import de.mrjulsen.crn.block.blockentity.AdvancedDisplayBlockEntity;
import de.mrjulsen.mcdragonlib.client.ber.BERGraphics;
import de.mrjulsen.mcdragonlib.client.util.RenderUtils;
import de.mrjulsen.mcdragonlib.util.DLColor;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import org.joml.Vector3f;

import java.awt.image.BufferedImage;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

/** Owns the textures of one CRN renderer, including separate timetable and delay frames. */
public final class LedSurface<T> {
    private static final Set<LedSurface<?>> ACTIVE = new HashSet<>();
    private static final int STALE_AFTER_TICKS = 200;
    private static final float INSET = 2f;
    private static final float DEPTH = 0.02f;

    private final Frame[] frames = {new Frame(), new Frame()};
    private final Vector3f position = new Vector3f();
    private volatile T content;
    private int lastActive;

    void update(T next) {
        if (next == content || next.equals(content)) return;
        content = next;
    }

    void invalidate() {
        for (Frame frame : frames) frame.paintedContent = null;
    }

    void render(BERGraphics<AdvancedDisplayBlockEntity> graphics, int light, boolean alternate,
                boolean preserveAspect, Function<T, LedCanvas> paint) {
        T current = content;
        if (current == null || !graphics.blockEntity().isController()) return;
        float w = graphics.blockEntity().getXSizeScaled() * 16 - 2 * INSET;
        float h = graphics.blockEntity().getYSizeScaled() * 16 - 2 * INSET;
        if (w <= 0 || h <= 0) return;

        lastActive = TextureHolderSweeper.clientTicks;
        ACTIVE.add(this);
        Frame frame = frames[alternate ? 1 : 0];
        if (frame.paintedContent != current) frame.upload(paint.apply(current), current);

        float x = INSET;
        float y = INSET;
        if (preserveAspect) {
            float scale = Math.min(w / frame.width, h / frame.height);
            x += (w - frame.width * scale) / 2;
            y += (h - frame.height * scale) / 2;
            w = frame.width * scale;
            h = frame.height * scale;
        }
        quad(graphics, light, frame.panel, x, y, DEPTH, w, h, 0, 1);

        float sx = w / frame.width;
        float sy = h / frame.height;
        long advance = System.currentTimeMillis() / 85;
        for (Strip strip : frame.strips) {
            int period = strip.length + 12;
            int start = (int) (advance % period);
            int offset = Math.max(0, start - 12);
            int first = Math.min(strip.width, strip.length - offset);
            float left = x + strip.x * sx;
            float top = y + strip.y * sy;
            quad(graphics, light, strip.texture, left, top, DEPTH + 0.002f, first * sx, strip.height * sy,
                (float) offset / strip.length, (float) first / strip.length);
            if (first < strip.width) {
                quad(graphics, light, strip.texture, left + first * sx, top, DEPTH + 0.002f,
                    (strip.width - first) * sx, strip.height * sy, 0, (float) (strip.width - first) / strip.length);
            }
        }
    }

    private void quad(BERGraphics<AdvancedDisplayBlockEntity> graphics, int light,
                      DynamicTextureHolder texture, float x, float y, float z, float w, float h,
                      float uStart, float uWidth) {
        position.set(x, y, z);
        RenderUtils.renderTexture(texture.getId(), graphics, position, w, h, uStart, 0, uWidth, 1,
            graphics.blockEntity().getBlockState().getValue(HorizontalDirectionalBlock.FACING),
            DLColor.WHITE, light, false);
    }

    private static DynamicTextureHolder upload(DynamicTextureHolder holder, BufferedImage dots) {
        BufferedImage emitters = LedCanvas.emitterTexture(dots);
        int width = emitters.getWidth();
        int height = emitters.getHeight();
        if (holder == null) holder = new DynamicTextureHolder(width, height);
        else holder.resize(width, height);
        holder.copyFromBuffered(emitters);
        holder.upload();
        return holder;
    }

    public static void cleanup(boolean worldChanged, int currentTick) {
        ACTIVE.removeIf(surface -> {
            if (!worldChanged && currentTick - surface.lastActive < STALE_AFTER_TICKS) return false;
            for (Frame frame : surface.frames) frame.close();
            return true;
        });
    }

    private record Strip(DynamicTextureHolder texture, int x, int y, int width, int height, int length) {}

    private static final class Frame {
        private DynamicTextureHolder panel;
        private List<Strip> strips = List.of();
        private int width;
        private int height;
        private Object paintedContent;

        void upload(LedCanvas canvas, Object content) {
            width = canvas.dots.getWidth();
            height = canvas.dots.getHeight();
            panel = LedSurface.upload(panel, canvas.dots);
            for (Strip strip : strips) strip.texture.close();
            strips = canvas.scrolls.stream().map(scroll -> new Strip(LedSurface.upload(null, scroll.dots()),
                scroll.x(), scroll.y(), scroll.width(), scroll.dots().getHeight(), scroll.dots().getWidth())).toList();
            paintedContent = content;
        }

        void close() {
            if (panel != null) panel.close();
            panel = null;
            for (Strip strip : strips) strip.texture.close();
            strips = List.of();
            paintedContent = null;
        }
    }
}
