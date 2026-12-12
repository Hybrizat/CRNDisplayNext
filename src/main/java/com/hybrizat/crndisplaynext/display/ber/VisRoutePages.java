package com.hybrizat.crndisplaynext.display.ber;

import com.hybrizat.crndisplaynext.train.TrainView;
import de.mrjulsen.crn.api.core.StopVisitState;
import de.mrjulsen.crn.api.core.ref.StationRef;

import java.util.List;

/** Slices the service in timetable order and resets rotation when the active call changes. */
final class VisRoutePages {
    static final int STOPS_PER_ROW = 14;
    static final int STOPS_PER_PAGE = 2 * STOPS_PER_ROW;
    private static final int UPCOMING_STOPS = 5;
    private static final int TICKS_PER_SECOND = 20;

    record Page(int from, int to, int active, int number, int count, boolean upcoming, boolean continuesAfter) {}

    private record Route(List<StationRef> stations, int active, boolean dwelling, int interval) {}

    private Route route;
    private int startedAt;

    Page update(List<TrainView.StopView> stops, boolean dwelling, int interval, int tick) {
        int active = activeStop(stops);
        Route next = new Route(stops.stream().map(TrainView.StopView::station).toList(), active, dwelling, interval);
        if (!next.equals(route)) {
            route = next;
            startedAt = tick;
        }
        long step = interval > 0 ? Integer.toUnsignedLong(tick - startedAt) / (interval * (long) TICKS_PER_SECOND) : 0;
        return select(stops.size(), active, dwelling, step);
    }

    void reset() {
        route = null;
    }

    static Page select(int length, int active, boolean dwelling, long step) {
        if (length == 0) return new Page(0, 0, -1, 0, 0, false, false);
        int count = Math.ceilDiv(length, STOPS_PER_PAGE);
        int regularSize = length / count;
        int largerCount = length % count;
        int split = largerCount * (regularSize + 1);
        int anchor = active < 0 ? length - 1 : active;
        int primary = anchor < split ? anchor / (regularSize + 1) : largerCount + (anchor - split) / regularSize;

        // At a stop, keep it as the reference point and include five future calls.
        // While running, the station being approached is one of the five future calls.
        int nextEnd = anchor + Math.min(length - anchor, UPCOMING_STOPS + (dwelling ? 1 : 0));
        boolean showUpcoming = active >= 0 && length > UPCOMING_STOPS
            && (!dwelling || anchor + 1 < length) && (anchor > 0 || nextEnd < length);
        int alternateCount = count - 1 + (showUpcoming ? 1 : 0);
        if (alternateCount > 0 && (step & 1) != 0) {
            int alternate = (int) ((step / 2) % alternateCount);
            if (showUpcoming && alternate == 0) {
                return new Page(anchor, nextEnd, 0, 0, 0, true, nextEnd < length);
            }
            primary = (primary + 1 + alternate - (showUpcoming ? 1 : 0)) % count;
        }

        int from = primary * regularSize + Math.min(largerCount, primary);
        int to = from + regularSize + (primary < largerCount ? 1 : 0);
        int localActive = active >= from && active < to ? active - from : -1;
        return new Page(from, to, localActive, primary + 1, count, false, to < length);
    }

    private static int activeStop(List<TrainView.StopView> stops) {
        int firstUpcoming = -1;
        for (int i = 0; i < stops.size(); i++) {
            StopVisitState state = stops.get(i).visitState();
            if (state == StopVisitState.CURRENT) return i;
            if (state == StopVisitState.UPCOMING && firstUpcoming < 0) firstUpcoming = i;
        }
        return firstUpcoming;
    }
}
