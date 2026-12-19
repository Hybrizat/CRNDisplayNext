package com.hybrizat.crndisplaynext.display.ber;

import com.hybrizat.crndisplaynext.CRNDisplayNextMod;
import com.hybrizat.crndisplaynext.client.DynamicTextureHolder;
import com.hybrizat.crndisplaynext.client.TextureHolderSweeper;
import com.hybrizat.crndisplaynext.client.ImageReassembler;
import com.hybrizat.crndisplaynext.display.settings.GraphicsDisplaySettings;
import com.hybrizat.crndisplaynext.network.FetchImagePayload;
import com.hybrizat.crndisplaynext.util.ImageUrlPolicy;
import de.mrjulsen.crn.block.blockentity.AdvancedDisplayBlockEntity;
import de.mrjulsen.crn.block.blockentity.AdvancedDisplayBlockEntity.EUpdateReason;
import de.mrjulsen.crn.client.ber.AdvancedDisplayRenderInstance;
import de.mrjulsen.crn.client.ber.variants.AbstractAdvancedDisplayRenderer;
import de.mrjulsen.mcdragonlib.client.ber.BERGraphics;
import de.mrjulsen.mcdragonlib.client.util.RenderUtils;
import de.mrjulsen.mcdragonlib.util.DLColor;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.joml.Vector3f;

import java.util.HashMap;
import java.util.Map;

/**
 * Renderer for the jre_graphics display type.
 *
 * <p>The client never downloads images itself: it requests from the server
 * (FetchImagePayload) and receives chunked image data (ImageDataPayload).
 * If the server does not deliver within the timeout window, the URL is marked
 * failed instead of falling back to a client-side download, so the server
 * stays the single download authority (cache + URL policy).</p>
 */
public class BERJREGraphics implements AbstractAdvancedDisplayRenderer<GraphicsDisplaySettings> {

    private static final DLColor BG = DLColor.fromInt(0xFF1A1A2E);
    /** Same colour as {@link #BG}, used to bake the base layer into the texture. */
    private static final int BG_ARGB = 0xFF1A1A2E;
    // Carriage-local positions repeat across trains. Share only identical output
    // textures, and match network replies by request, independent of position.
    private record Key(String url, int width, int height, GraphicsDisplaySettings.ImageFit fit) {}
    private static final Map<Key, Entry> holders = new HashMap<>();
    private static final Map<Long, Entry> pending = new HashMap<>();
    private static final int STALE_AFTER_TICKS = 200;
    private static final long FETCH_TIMEOUT_MS = 5000L;

    private static final class Entry {
        final Key key;
        DynamicTextureHolder holder;
        int lastActive;
        long requestedAt;
        BlockPos request;

        Entry(Key key) {
            this.key = key;
            request = ImageReassembler.nextRequest();
            pending.put(request.asLong(), this);
            requestedAt = System.currentTimeMillis();
            FetchImagePayload.request(request, key.url);
        }

        void receive(byte[] data) {
            request = null;
            holder = new DynamicTextureHolder(key.width, key.height);
            holder.setClearColor(BG_ARGB);
            holder.setFit(switch (key.fit) {
                case COVER -> DynamicTextureHolder.Fit.COVER;
                case STRETCH -> DynamicTextureHolder.Fit.STRETCH;
                default -> DynamicTextureHolder.Fit.CONTAIN;
            });
            holder.loadBytes(data);
        }

        void cancelRequest() {
            if (request == null) return;
            pending.remove(request.asLong());
            ImageReassembler.drop(request.asLong());
            request = null;
        }
    }

    private static final float M = 2f;
    /** Texture pixels per block-local pixel; 16 keeps the old 256 px/block density. */
    private static final int TEX_DENSITY = 16;

    @Override public void tick(Level level, BlockPos pos, BlockState state,
                                AdvancedDisplayBlockEntity be, AdvancedDisplayRenderInstance parent) {}

    @Override public void render(BERGraphics<AdvancedDisplayBlockEntity> graphics,
                                  float partial, AdvancedDisplayRenderInstance parent,
                                  int light, boolean backSide) {
        var be = graphics.blockEntity();
        if (!be.isController()) return;
        var facing = be.getBlockState().getValue(HorizontalDirectionalBlock.FACING);
        var cfg = getDisplaySettings(be);
        String url = cfg.getImageUrl();

        // The quad and the texture must share an aspect ratio. Sizing the texture as
        // xSize*256 while drawing it as (xSize*16-4) stretched wide boards by up to
        // ~25% horizontally, on top of the source image being stretched to fit.
        int quadW = Math.max(1, be.getXSizeScaled() * 16 - 2 * (int) M);
        int quadH = Math.max(1, be.getYSizeScaled() * 16 - 2 * (int) M);
        int texW = quadW * TEX_DENSITY;
        int texH = quadH * TEX_DENSITY;

        Entry entry = null;
        if (!url.isBlank()) {
            Key key = new Key(url, texW, texH, cfg.getFit());
            entry = holders.get(key);
            if (entry == null && ImageUrlPolicy.isPlausibleImageUrl(url)) {
                entry = new Entry(key);
                holders.put(key, entry);
            }
        }
        if (entry != null) {
            entry.lastActive = TextureHolderSweeper.clientTicks;
            if (entry.request != null && System.currentTimeMillis() - entry.requestedAt > FETCH_TIMEOUT_MS) {
                entry.cancelRequest();
                CRNDisplayNextMod.LOGGER.warn("[Gfx] Image request timed out at {}", be.getBlockPos());
            }
        }
        if (entry == null || entry.holder == null || !entry.holder.isReady()) {
            RenderUtils.fillColor(graphics, new Vector3f(M, M, 0.01f), quadW, quadH, BG, facing);
            return;
        }
        RenderUtils.renderTexture(entry.holder.getId(), graphics,
            new Vector3f(M, M, 0.02f), quadW, quadH, 0, 0, 1, 1, facing, DLColor.WHITE, false);
    }

    @Override public void update(Level level, BlockPos pos, BlockState state,
                                AdvancedDisplayBlockEntity be, AdvancedDisplayRenderInstance parent, EUpdateReason reason) {
        // Geometry is read straight from the block entity in render(); nothing to cache.
    }

    public static void onImageData(BlockPos request, byte[] data) {
        Entry entry = pending.remove(request.asLong());
        if (entry == null) return;
        entry.receive(data);
    }

    public static void cleanup(boolean worldChanged) {
        int now = TextureHolderSweeper.clientTicks;
        holders.values().removeIf(entry -> {
            if (!worldChanged && now - entry.lastActive < STALE_AFTER_TICKS) return false;
            entry.cancelRequest();
            if (entry.holder != null) entry.holder.close();
            return true;
        });
    }
}
