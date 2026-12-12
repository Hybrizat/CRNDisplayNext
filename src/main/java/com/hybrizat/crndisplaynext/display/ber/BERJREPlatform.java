package com.hybrizat.crndisplaynext.display.ber;

import com.hybrizat.crndisplaynext.display.settings.JREPlatformSettings;
import de.mrjulsen.crn.api.core.ref.StationRef;
import de.mrjulsen.crn.api.core.snapshot.BoardEntry;
import de.mrjulsen.crn.util.TrainUtils;

/** Platform-edge departure board, with optional directional arrows. */
public class BERJREPlatform extends AbstractJRERenderer<JREPlatformSettings> {
    @Override protected boolean showPlatform() { return false; }

    @Override
    protected String leftFilter(JREPlatformSettings settings) {
        return settings.showArrow() ? filter(settings.getLeftPlatform()) : "";
    }

    @Override
    protected String rightFilter(JREPlatformSettings settings) {
        return settings.showArrow() ? filter(settings.getRightPlatform()) : "";
    }

    @Override
    protected int arrowSide(BoardEntry raw, String left, String right, String suffix) {
        if (raw == null) return 0;
        if (matchesAny(left, raw, suffix)) return -1;
        return matchesAny(right, raw, suffix) ? 1 : 0;
    }

    private static String filter(String filter) {
        return filter == null ? "" : filter.trim();
    }

    private static boolean matchesAny(String filter, BoardEntry raw, String suffix) {
        return !filter.isBlank() && (matches(filter, raw.station(), suffix)
            || matches(filter, raw.scheduledStation(), suffix));
    }

    private static boolean matches(String filter, StationRef station, String suffix) {
        if (station == null || !station.isKnown()) return false;
        String platform = station.platform();
        return matchesCandidate(station.name(), filter)
            || matchesCandidate(station.tagName(), filter)
            || matchesCandidate(platform, filter)
            || matchesCandidate(platform == null || platform.isBlank() ? "" : platform + suffix, filter);
    }

    private static boolean matchesCandidate(String candidate, String filter) {
        return candidate != null && !candidate.isBlank() && TrainUtils.stationMatches(candidate.trim(), filter);
    }
}