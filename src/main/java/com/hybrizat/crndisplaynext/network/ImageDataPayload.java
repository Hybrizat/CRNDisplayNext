package com.hybrizat.crndisplaynext.network;

import com.hybrizat.crndisplaynext.CRNDisplayNextMod;
import com.hybrizat.crndisplaynext.client.ImageReassembler;
import io.netty.buffer.ByteBuf;
import net.minecraft.core.BlockPos;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/**
 * Server→Client: one chunk of an image (see FetchImagePayload).
 *
 * The position field carries a client request token echoed by the server.
 * Only views subscribed to that request receive the completed image.
 */
public record ImageDataPayload(BlockPos pos, int seq, int total, byte[] chunk) implements CustomPacketPayload {

    public static final int CHUNK_SIZE = 64 * 1024;
    public static final int MAX_CHUNKS = 256;

    public static final Type<ImageDataPayload> TYPE =
        new Type<>(ResourceLocation.fromNamespaceAndPath(CRNDisplayNextMod.MOD_ID, "img_data"));

    public static final StreamCodec<ByteBuf, ImageDataPayload> CODEC =
        StreamCodec.composite(
            BlockPos.STREAM_CODEC,        ImageDataPayload::pos,
            ByteBufCodecs.VAR_INT,        ImageDataPayload::seq,
            ByteBufCodecs.VAR_INT,        ImageDataPayload::total,
            ByteBufCodecs.byteArray(CHUNK_SIZE), ImageDataPayload::chunk,
            ImageDataPayload::new);

    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }

    public static void handle(ImageDataPayload p, IPayloadContext ctx) {
        ctx.enqueueWork(() -> ImageReassembler.CLIENT.onChunk(p));
    }
}