package com.hybrizat.crndisplaynext.network;

import com.hybrizat.crndisplaynext.CRNDisplayNextMod;
import com.hybrizat.crndisplaynext.server.ThroughTerminusResolver;
import de.mrjulsen.crn.api.core.RailwayBackendApi;
import de.mrjulsen.crn.api.core.StopVisitState;
import de.mrjulsen.crn.api.core.snapshot.BoardEntry;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.handling.IPayloadContext;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Client → Server: resolve the through-service terminus for a departure board.
 *
 * <p>A station or platform display has no journey snapshot of its own — CRN fills
 * {@code trainSnapshot}/{@code journeySnapshot} in {@code contraptionTick} and skips
 * every source other than TRAIN_INFORMATION — so the client cannot walk the section
 * chain itself. It asks the server, which holds the live backend.</p>
 *
 * <p>Needed because {@link BoardEntry#destination()} is deliberately the section's
 * passenger-facing terminus, which for a 直通区段 is the <em>handover station</em>:
 * CRN's {@code JourneyDisplayNames.sectionDestination} keeps a carrying-onward section
 * as-is and {@code terminusStop} then returns the next section's first stop. A through
 * train calling at A-B-C would therefore be announced as bound for D instead of the end
 * of the chain, which is what the same train's own displays show.</p>
 */
public record RequestThroughTerminusPayload(List<TrainCall> calls) implements CustomPacketPayload {

    /**
     * One board entry to resolve: which train, which tracking session, which section the
     * call belongs to, and whether the train is standing at that call's station.
     *
     * <p>{@code sectionIndex} is what makes the row correct: the destination of a
     * departure board entry describes the section <em>that call</em> belongs to, not the
     * section the train happens to be running at the moment the board is drawn.</p>
     */
    public record TrainCall(UUID trainId, UUID sessionId, int sectionIndex, int entryIndex, boolean arrived) {}

    public static final Type<RequestThroughTerminusPayload> TYPE =
        new Type<>(ResourceLocation.fromNamespaceAndPath(CRNDisplayNextMod.MOD_ID, "request_through_terminus"));

    /** Upper bound on one request, so a huge board cannot produce an oversized packet. */
    public static final int MAX_CALLS = 48;

    public static final StreamCodec<FriendlyByteBuf, RequestThroughTerminusPayload> CODEC = StreamCodec.of(
        (out, payload) -> {
            out.writeVarInt(payload.calls().size());
            for (TrainCall call : payload.calls()) {
                out.writeUUID(call.trainId());
                out.writeUUID(call.sessionId());
                out.writeVarInt(call.sectionIndex());
                out.writeVarInt(call.entryIndex());
                out.writeBoolean(call.arrived());
            }
        },
        in -> {
            int size = Math.min(in.readVarInt(), MAX_CALLS);
            List<TrainCall> calls = new ArrayList<>(size);
            for (int i = 0; i < size; i++) {
                calls.add(new TrainCall(in.readUUID(), in.readUUID(), in.readVarInt(), in.readVarInt(), in.readBoolean()));
            }
            return new RequestThroughTerminusPayload(List.copyOf(calls));
        });

    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }

    public static void handle(RequestThroughTerminusPayload payload, IPayloadContext ctx) {
        // The backend must not be touched from the netty thread — resolve on the main
        // thread together with the reply.
        ctx.enqueueWork(() -> {
            if (!(ctx.player() instanceof ServerPlayer player)) return;
            List<ThroughTerminusPayload.Result> results = resolve(payload.calls());
            if (CRNDisplayNextMod.LOGGER.isDebugEnabled()) {
                CRNDisplayNextMod.LOGGER.debug("[Through] S: resolving {} call(s), backend active={} -> {} resolved{}",
                    payload.calls().size(), RailwayBackendApi.isActive(), results.size(), describe(results));
            }
            if (results.isEmpty()) return;
            player.connection.send(new ThroughTerminusPayload(results));
        });
    }

    private static String describe(List<ThroughTerminusPayload.Result> results) {
        if (results.isEmpty()) return "";
        StringBuilder sb = new StringBuilder(" [");
        for (int i = 0; i < results.size() && i < 8; i++) {
            if (i > 0) sb.append(", ");
            sb.append(results.get(i).name());
        }
        if (results.size() > 8) sb.append(", …");
        return sb.append(']').toString();
    }

    /** Resolve the board rows on the server thread in the order requested. */
    public static List<ThroughTerminusPayload.Result> resolve(List<TrainCall> calls) {
        return ThroughTerminusResolver.resolve(calls);
    }

    /** Convenience for building a call from a board entry. */
    public static TrainCall of(BoardEntry entry) {
        return new TrainCall(entry.trainId(), entry.sessionId(), entry.sectionIndex(),
            entry.entryIndex(), entry.visitState() == StopVisitState.CURRENT);
    }
}
