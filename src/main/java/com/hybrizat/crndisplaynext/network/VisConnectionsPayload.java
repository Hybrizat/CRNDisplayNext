package com.hybrizat.crndisplaynext.network;

import com.hybrizat.crndisplaynext.CRNDisplayNextMod;
import com.hybrizat.crndisplaynext.display.ber.VisConnections;
import de.mrjulsen.crn.api.core.RailwayBackendApi;
import de.mrjulsen.crn.api.core.StopVisitState;
import de.mrjulsen.crn.api.core.query.BoardQuery;
import de.mrjulsen.crn.api.core.ref.LineRef;
import de.mrjulsen.crn.api.core.snapshot.BoardEntry;
import de.mrjulsen.crn.data.settings.GlobalSettings;
import de.mrjulsen.crn.data.settings.StationTag;
import de.mrjulsen.mcdragonlib.util.DLColor;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Only line identity, label and colour are needed for the VIS transfer pages. */
@EventBusSubscriber(modid = CRNDisplayNextMod.MOD_ID)
public record VisConnectionsPayload(int token, List<LineRef> lines, boolean useLegacy) implements CustomPacketPayload {
    public static final int MAX_NAME = 1024;
    private static final int MAX_LINES = 256;

    public VisConnectionsPayload(int token, List<LineRef> lines) {
        this(token, lines, false);
    }

    public record Request(int token, UUID train, String station) implements CustomPacketPayload {
        public static final Type<Request> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(CRNDisplayNextMod.MOD_ID, "request_vis_connections"));
        public static final StreamCodec<FriendlyByteBuf, Request> CODEC = StreamCodec.of(
            (out, p) -> {
                out.writeVarInt(p.token);
                out.writeUUID(p.train);
                out.writeUtf(p.station, MAX_NAME);
            },
            in -> new Request(in.readVarInt(), in.readUUID(), in.readUtf(MAX_NAME)));

        @Override public Type<Request> type() { return TYPE; }

        public static void handle(Request p, IPayloadContext ctx) {
            ctx.enqueueWork(() -> {
                if (ctx.player() instanceof ServerPlayer player && player.connection.hasChannel(VisConnectionsPayload.TYPE))
                    player.connection.send(new VisConnectionsPayload(p.token, resolve(p.train, p.station)));
            });
        }
    }

    public static final Type<VisConnectionsPayload> TYPE =
        new Type<>(ResourceLocation.fromNamespaceAndPath(CRNDisplayNextMod.MOD_ID, "vis_connections"));
    public static final StreamCodec<FriendlyByteBuf, VisConnectionsPayload> CODEC = StreamCodec.of(
        (out, p) -> {
            out.writeVarInt(p.token);
            // Fall back to the original CRN request rather than losing lines or truncating a name.
            if (p.useLegacy || p.lines.size() > MAX_LINES || p.lines.stream().anyMatch(l -> l.name().length() > MAX_NAME)) {
                out.writeVarInt(-1);
                return;
            }
            out.writeVarInt(p.lines.size());
            for (LineRef line : p.lines) {
                out.writeUUID(line.id());
                out.writeUtf(line.name(), MAX_NAME);
                out.writeInt(line.color() == null ? 0 : line.color().getAsARGB());
            }
        },
        in -> {
            int token = in.readVarInt();
            int count = in.readVarInt();
            if (count == -1) return new VisConnectionsPayload(token, List.of(), true);
            if (count < 0 || count > MAX_LINES) throw new IllegalArgumentException("Invalid VIS line count");
            List<LineRef> lines = new ArrayList<>(count);
            for (int i = 0; i < count; i++)
                lines.add(new LineRef(in.readUUID(), in.readUtf(MAX_NAME), DLColor.fromInt(in.readInt())));
            return new VisConnectionsPayload(token, List.copyOf(lines));
        });

    @Override public Type<VisConnectionsPayload> type() { return TYPE; }

    public static void handle(VisConnectionsPayload p, IPayloadContext ctx) {
        ctx.enqueueWork(() -> VisConnections.accept(p));
    }

    // A token is local to one client. Identical visits from other players can reuse the query.
    private record Query(UUID train, String station) {}
    private static final Map<Query, List<LineRef>> tickCache = new HashMap<>();
    private static long tagVersion;

    @SubscribeEvent
    public static void endTick(ServerTickEvent.Post event) {
        tickCache.clear();
    }

    public static List<LineRef> resolve(UUID train, String station) {
        if (!GlobalSettings.hasInstance() || !RailwayBackendApi.isActive()) return List.of();
        long version = StationTag.getModificationCount();
        if (version != tagVersion) {
            tickCache.clear();
            tagVersion = version;
        }
        Query key = new Query(train, station);
        List<LineRef> result = tickCache.get(key);
        if (result != null) return result;
        // Match CRN's NextConnectionsRequestData(station, train, false), including grouped platforms.
        var tag = GlobalSettings.getInstance().getOrCreateStationTagFor(station);
        var query = BoardQuery.defaults().matching(call -> !call.trainId().equals(train));
        result = selectLines(train, RailwayBackendApi.getBoard(tag, query));
        tickCache.put(key, result);
        return result;
    }

    /** Also used by the legacy CRN packet fallback on older servers. */
    public static List<LineRef> selectLines(UUID train, List<BoardEntry> board) {
        Map<UUID, LineRef> unique = new HashMap<>();
        for (var call : board) {
            if (call.isCancelled() || call.terminus() || call.visitState() == StopVisitState.PASSED
                    || call.trainId().equals(train) || !call.hasLine()) continue;
            var line = call.line();
            if (line.isKnown() && line.hasName()) unique.putIfAbsent(line.id(), line);
        }
        return unique.values().stream().sorted(Comparator.comparing(LineRef::name)
            .thenComparing(LineRef::id)).toList();
    }
}
