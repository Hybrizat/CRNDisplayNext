package com.hybrizat.crndisplaynext.network;

import com.hybrizat.crndisplaynext.CRNDisplayNextMod;
import com.hybrizat.crndisplaynext.server.ImageTransferQueue;
import com.hybrizat.crndisplaynext.server.ServerImageCache;
import com.hybrizat.crndisplaynext.util.ImageUrlPolicy;
import io.netty.buffer.ByteBuf;
import net.minecraft.core.BlockPos;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/**
 * Client→Server: request image for a URL (from cache or fresh download).
 * The packed position is an opaque client token, echoed for wire compatibility.
 * The server answers with one or more chunked ImageDataPayload packets,
 * sent on the server main thread (the download itself is async).
 */
@EventBusSubscriber(modid = CRNDisplayNextMod.MOD_ID)
public record FetchImagePayload(BlockPos pos, String url) implements CustomPacketPayload {

    public static final Type<FetchImagePayload> TYPE =
        new Type<>(ResourceLocation.fromNamespaceAndPath(CRNDisplayNextMod.MOD_ID, "fetch_img"));

    public static final StreamCodec<ByteBuf, FetchImagePayload> CODEC =
        StreamCodec.composite(
            BlockPos.STREAM_CODEC, FetchImagePayload::pos,
            ByteBufCodecs.STRING_UTF8, FetchImagePayload::url,
            FetchImagePayload::new);

    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }

    private static ImageTransferQueue<ServerGamePacketListenerImpl> transfers;

    public static void handle(FetchImagePayload p, IPayloadContext ctx) {
        ctx.enqueueWork(() -> {
            if (!(ctx.player() instanceof ServerPlayer player) || player.getServer() == null
                    || !ImageUrlPolicy.isPlausibleImageUrl(p.url())) return;
            if (transfers == null) transfers = new ImageTransferQueue<>(ServerImageCache.get(player.getServer()));
            transfers.enqueue(player.connection, p);
        });
    }

    @SubscribeEvent
    public static void onTick(ServerTickEvent.Post event) {
        if (transfers != null) transfers.tick(ServerGamePacketListenerImpl::isAcceptingMessages,
            connection -> connection.getConnection().channel().isWritable(),
            (connection, packet) -> connection.send(packet));
    }

    @SubscribeEvent
    public static void onStop(ServerStoppedEvent event) {
        transfers = null;
    }

    public static void request(BlockPos pos, String url) {
        PacketDistributor.sendToServer(new FetchImagePayload(pos, url));
    }
}
