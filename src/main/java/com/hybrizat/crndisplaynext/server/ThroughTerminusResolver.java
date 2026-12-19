package com.hybrizat.crndisplaynext.server;

import com.hybrizat.crndisplaynext.CRNDisplayNextMod;
import com.hybrizat.crndisplaynext.network.RequestThroughTerminusPayload.TrainCall;
import com.hybrizat.crndisplaynext.network.ThroughTerminusPayload.Result;
import com.hybrizat.crndisplaynext.train.RouteResolver;
import de.mrjulsen.crn.api.core.RailwayBackendApi;
import de.mrjulsen.crn.api.core.snapshot.JourneySnapshot;
import de.mrjulsen.crn.data.settings.GlobalSettings;
import de.mrjulsen.crn.data.settings.StationTag;
import net.minecraft.server.MinecraftServer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.server.ServerLifecycleHooks;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Main-thread cache shared by players querying the same departure boards. */
@EventBusSubscriber(modid = CRNDisplayNextMod.MOD_ID)
public final class ThroughTerminusResolver {
    private static ThroughTerminusResolver active;
    private final MinecraftServer server;
    private final Map<UUID, Optional<JourneySnapshot>> journeys = new HashMap<>();
    private final Map<TrainCall, Result> results = new HashMap<>();
    private int tick;
    private GlobalSettings settings;
    private long tagVersion;
    private Map<String, Integer> importance;
    private List<String> blacklist = List.of();

    private ThroughTerminusResolver(MinecraftServer server) {
        this.server = server;
    }

    @SubscribeEvent
    public static void onStop(ServerStoppedEvent event) {
        if (active != null && active.server == event.getServer()) active = null;
    }

    public static List<Result> resolve(List<TrainCall> calls) {
        if (calls.isEmpty()) return List.of();
        MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
        if (server == null || !server.isSameThread()) {
            throw new IllegalStateException("Departure queries require the server thread");
        }
        if (active == null || active.server != server) active = new ThroughTerminusResolver(server);
        return active.resolveBatch(calls);
    }

    private List<Result> resolveBatch(List<TrainCall> calls) {
        int now = server.getTickCount();
        GlobalSettings current = GlobalSettings.hasInstance() ? GlobalSettings.getInstance() : null;
        long version = StationTag.getModificationCount();
        boolean tagsChanged = settings != current || tagVersion != version;
        if (tagsChanged) {
            importance = null;
            settings = current;
            tagVersion = version;
        }
        // Blacklist edits don't increment CRN's tag counter. Check once per packet
        // so edits between two players' queries in the same tick take effect too.
        List<String> currentBlacklist = current == null ? List.of() : current.getAllBlacklistedStations();
        if (now != tick || tagsChanged || !blacklist.equals(currentBlacklist)) {
            // An empty index can also mean CRN was not ready. Retry on the next tick.
            if (importance != null && importance.isEmpty()) importance = null;
            journeys.clear();
            results.clear();
            tick = now;
            blacklist = currentBlacklist;
        }
        List<Result> answer = new ArrayList<>(calls.size());
        for (TrainCall call : calls) {
            if (call == null || call.trainId() == null) continue;
            // TrainCall includes session, section, entry and arrival state. Two
            // visits of one train can have different passenger destinations.
            Result result = results.computeIfAbsent(call, this::resolveCall);
            if (result != null) answer.add(result);
        }
        return answer;
    }

    private Map<String, Integer> importance() {
        if (importance == null) importance = RouteResolver.stationImportance();
        return importance;
    }

    private Result resolveCall(TrainCall call) {
        var journey = journeys.computeIfAbsent(call.trainId(), RailwayBackendApi::getJourney).orElse(null);
        if (journey == null || journey.isEmpty()) return null;
        var terminus = RouteResolver.terminusOfSection(journey, call.sectionIndex());
        if (terminus == null || !terminus.isKnown()) {
            terminus = RouteResolver.terminus(journey, RouteResolver.resolve(journey, call.arrived()));
        }
        if (terminus == null || !terminus.isKnown()) return null;
        var major = RouteResolver.majorStationAhead(journey, call.entryIndex(), this::importance);
        return new Result(call.trainId(), call.sessionId(), call.entryIndex(),
            terminus.displayName(), major == null ? "" : major.displayName());
    }
}
