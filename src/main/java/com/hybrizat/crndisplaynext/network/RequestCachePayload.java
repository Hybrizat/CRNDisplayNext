package com.hybrizat.crndisplaynext.network;

import com.hybrizat.crndisplaynext.CRNDisplayNextMod;
import com.hybrizat.crndisplaynext.server.ServerImageCache;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/** Client→Server: request cache list. Server responds with CacheListPayload. */
public record RequestCachePayload() implements CustomPacketPayload {

    public static final Type<RequestCachePayload> TYPE =
        new Type<>(ResourceLocation.fromNamespaceAndPath(CRNDisplayNextMod.MOD_ID, "req_cache"));

    public static final StreamCodec<ByteBuf, RequestCachePayload> CODEC =
        StreamCodec.unit(new RequestCachePayload());

    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }

    public static void handle(RequestCachePayload p, IPayloadContext ctx) {
        ctx.enqueueWork(() -> {
            if (!(ctx.player() instanceof ServerPlayer player)) return;
            var server = player.getServer();
            if (server == null) return;
            var connection = player.connection;
            ServerImageCache.get(server).listing().thenAccept(entries -> server.execute(() -> {
                if (connection.isAcceptingMessages()) connection.send(new CacheListPayload(entries));
            }));
        });
    }

    public static void request() {
        PacketDistributor.sendToServer(new RequestCachePayload());
    }
}
