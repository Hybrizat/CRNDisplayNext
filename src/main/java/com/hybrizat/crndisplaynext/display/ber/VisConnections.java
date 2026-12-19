package com.hybrizat.crndisplaynext.display.ber;

import com.hybrizat.crndisplaynext.client.TextureHolderSweeper;
import com.hybrizat.crndisplaynext.network.VisConnectionsPayload;
import de.mrjulsen.crn.api.core.ref.LineRef;
import de.mrjulsen.crn.block.blockentity.AdvancedDisplayBlockEntity;
import de.mrjulsen.crn.network.packets.GetNextConnectionsDisplayDataPacketData;
import de.mrjulsen.crn.registry.ModNetworkManager;
import de.mrjulsen.crn.registry.data.NextConnectionsRequestData;
import de.mrjulsen.mcdragonlib.network.NetworkDirection;
import net.minecraft.client.Minecraft;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** One CRN lookup and one rotation clock per visit, shared by all visible carriages. */
public final class VisConnections {
    private static int nextToken;
    private static final int PAGE_TICKS = 80;
    private static final int PAGE_SIZE = 6;
    private static final int TIMEOUT = 120;
    private static final Map<Visit, VisConnections> CACHE = new HashMap<>();
    private record Visit(UUID train, UUID session, String station, int entry, int visits, UUID line) {}
    record Page(List<LineRef> lines, int number, int count) {}

    private List<LineRef> lines = List.of();
    private int lastSeen, started, requested, generation, token;
    private boolean pending;

    static Page sample(AdvancedDisplayBlockEntity be, boolean waiting, boolean nearStop, int now) {
        var train = be.getTrain().orElse(null);
        var stop = (waiting ? be.getCurrentStop() : be.getNextStop()).orElse(null);
        if (train == null || stop == null || !stop.station().isKnown()) return null;
        var line = be.getOperatingSection().map(section -> section.line())
            .filter(LineRef::isKnown).orElse(train.line());
        // The packet expects the physical station name, even for grouped platforms.
        var key = new Visit(train.trainId(), train.sessionId(), stop.station().name(),
            stop.entryIndex(), stop.completedVisits(), line.id());
        // CRN's arrival estimate can reach zero slightly before it reports a stop.
        // Bridge only this same visit, never a different station after departure.
        if (!nearStop) {
            var previous = CACHE.get(key);
            return previous != null && now - previous.lastSeen <= 40
                ? select(previous.lines, now - previous.started) : null;
        }
        var data = CACHE.computeIfAbsent(key, ignored -> new VisConnections());
        data.lastSeen = now;
        // Retry early once while CRN initialises the timetable.
        boolean retry = data.generation == 1 && data.lines.isEmpty();
        // Refresh a populated page once per map/transfer cycle. Keep the early empty-board retry.
        int interval = data.lines.isEmpty() ? (retry ? 40 : 100) : PAGE_TICKS * 2;
        if (data.pending) interval = TIMEOUT;
        if (data.generation == 0 || now - data.requested >= interval) data.request(key, now);
        return select(data.lines, now - data.started);
    }

    static Page select(List<LineRef> lines, int elapsed) {
        int phase = elapsed / PAGE_TICKS;
        if (lines.isEmpty() || (phase & 1) != 0) return null; // Route map
        int pages = Math.ceilDiv(lines.size(), PAGE_SIZE);
        int index = (phase / 2) % pages;
        int from = index * PAGE_SIZE;
        return new Page(lines.subList(from, Math.min(from + PAGE_SIZE, lines.size())), index + 1, pages);
    }

    private void request(Visit key, int now) {
        if (pending) lines = List.of(); // Previous request timed out.
        pending = true;
        requested = now;
        generation++;
        int id = token = ++nextToken;
        var connection = Minecraft.getInstance().getConnection();
        if (connection != null && key.station.length() <= VisConnectionsPayload.MAX_NAME
                && connection.hasChannel(VisConnectionsPayload.Request.TYPE)
                && connection.hasChannel(VisConnectionsPayload.TYPE)) {
            PacketDistributor.sendToServer(new VisConnectionsPayload.Request(id, key.train, key.station));
            return;
        }
        requestLegacy(key, id);
    }

    private static void requestLegacy(Visit key, int id) {
        var request = new NextConnectionsRequestData(key.station, key.train, false);
        ModNetworkManager.GET_NEXT_CONNECTIONS_DISPLAY_DATA.send(NetworkDirection.toServer(),
            new GetNextConnectionsDisplayDataPacketData.Request(request),
            reply -> Minecraft.getInstance().execute(() ->
                accept(new VisConnectionsPayload(id, VisConnectionsPayload.selectLines(key.train, reply.getData())))),
            () -> Minecraft.getInstance().execute(() -> accept(new VisConnectionsPayload(id, List.of()))));
    }

    public static void accept(VisConnectionsPayload response) {
        // Tokens never reset on world change. A late reply cannot populate a new visit.
        for (var entry : CACHE.entrySet()) {
            var data = entry.getValue();
            if (!data.pending || data.token != response.token()) continue;
            if (response.useLegacy()) {
                requestLegacy(entry.getKey(), data.token);
                return;
            }
            data.pending = false;
            if (data.lines.isEmpty()) data.started = TextureHolderSweeper.clientTicks;
            UUID ownLine = entry.getKey().line;
            data.lines = response.lines().stream().filter(line -> !line.id().equals(ownLine)).toList();
            return;
        }
    }

    static void cleanup(int now) {
        CACHE.values().removeIf(value -> now - value.lastSeen >= TIMEOUT);
    }

    static void clear() {
        CACHE.clear();
    }
}
