package com.hybrizat.crndisplaynext.display.ber;

import com.hybrizat.crndisplaynext.CRNDisplayNextMod;
import com.hybrizat.crndisplaynext.compat.CrnDisplayAdapter;
import com.hybrizat.crndisplaynext.compat.DisplayEntry;
import com.hybrizat.crndisplaynext.display.settings.AbstractJRESettings;
import com.hybrizat.crndisplaynext.train.ThroughTerminusCache;
import de.mrjulsen.crn.api.core.CallDirection;
import de.mrjulsen.crn.api.core.ref.StationRef;
import de.mrjulsen.crn.api.core.snapshot.BoardEntry;
import de.mrjulsen.crn.block.blockentity.AdvancedDisplayBlockEntity;
import de.mrjulsen.crn.block.blockentity.AdvancedDisplayBlockEntity.EUpdateReason;
import de.mrjulsen.crn.block.properties.ETimeDisplay;
import de.mrjulsen.crn.client.ClientWrapper;
import de.mrjulsen.crn.client.ber.AdvancedDisplayRenderInstance;
import de.mrjulsen.crn.client.ber.variants.AbstractAdvancedDisplayRenderer;
import de.mrjulsen.crn.client.lang.CustomLanguage;
import de.mrjulsen.crn.util.ModUtils;
import de.mrjulsen.mcdragonlib.client.ber.BERGraphics;
import de.mrjulsen.mcdragonlib.util.DLColor;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

/** Supplies CRN departures to the same LED layout on station and platform displays. */
public abstract class AbstractJRERenderer<S extends AbstractJRESettings>
    implements AbstractAdvancedDisplayRenderer<S> {

    private static final long TIME_FLIP_MS = 4000;
    private static final String KEY_OOS = "gui.crndisplaynext.jre.out_of_service";
    private final LedSurface<JRELedLayout.Board> surface = new LedSurface<>();
    private List<DisplayEntry> lastDepartures = List.of();
    private volatile JRELedLayout.Board board;
    private Language gameLanguage;
    private CustomLanguage displayLanguage;
    private String languageCode;
    private Component emptyText;
    private long lastCoverageLog;

    public List<DisplayEntry> getLastDepartures() { return lastDepartures; }

    protected abstract boolean showPlatform();
    protected String leftFilter(S settings) { return ""; }
    protected String rightFilter(S settings) { return ""; }
    protected int arrowSide(BoardEntry entry, String left, String right, String suffix) { return 0; }

    @Override
    public void render(BERGraphics<AdvancedDisplayBlockEntity> graphics, float partial,
                       AdvancedDisplayRenderInstance parent, int light, boolean backSide) {
        JRELedLayout.Board data = board;
        if (data == null) return;
        Language game = Language.getInstance();
        CustomLanguage display = ClientWrapper.getCurrentLanguage();
        if (gameLanguage != game || displayLanguage != display) {
            gameLanguage = game;
            displayLanguage = display;
            languageCode = display.isDefault() ? Minecraft.getInstance().getLanguageManager().getSelected() : display.getCode();
            emptyText = CustomLanguage.translate(KEY_OOS);
            surface.invalidate();
        }
        surface.update(data);
        boolean latePage = data.hasDelay() && ((System.currentTimeMillis() / TIME_FLIP_MS) & 1) != 0;
        surface.render(graphics, light, latePage, false, frame -> JRELedLayout.board(
            frame, latePage, frame.rows().isEmpty() ? emptyText.getString() : "", languageCode));
    }

    @Override
    public void update(Level level, BlockPos pos, BlockState state, AdvancedDisplayBlockEntity be,
                       AdvancedDisplayRenderInstance parent, EUpdateReason reason) {
        if (!be.isController()) {
            lastDepartures = List.of();
            board = null;
            return;
        }

        S settings = getDisplaySettings(be);
        int columns = be.getXSizeScaled();
        int blocksHigh = be.getYSizeScaled();
        int width = Math.max(36, (columns * 16 - 4) * 3);
        int height = Math.max(36, (blocksHigh * 16 - 4) * 3);
        String left = leftFilter(settings);
        String right = rightFilter(settings);
        var grid = DepartureBoardGrid.of(width, settings.getTrainTextWidth(), settings.getTimeWidth(), settings.getDestWidth(),
            showPlatform(), !left.isBlank(), !right.isBlank());
        int bands = Math.max(grid.bandsPerDeparture(), blocksHigh * 3 - 1);
        List<DisplayEntry> departures = CrnDisplayAdapter.board(be);
        boolean showStatus = blocksHigh > 1 && departures.stream().limit(grid.capacity(bands, true))
            .anyMatch(entry -> isLate(entry.getStationData().raw()));
        lastDepartures = departures.stream().limit(grid.capacity(bands, showStatus)).toList();

        if (level.isClientSide()) {
            ThroughTerminusCache.request(lastDepartures.stream().map(entry -> entry.getStationData().raw()).toList());
            logTerminusCoverage(be);
        }

        String platformSuffix = loc("platform_suffix");
        List<JRELedLayout.Departure> rows = new ArrayList<>(lastDepartures.size());
        for (DisplayEntry entry : lastDepartures) {
            BoardEntry raw = entry.getStationData().raw();
            rows.add(departure(entry, settings, arrowSide(raw, left, right, platformSuffix)));
        }
        String status = showStatus ? statusText(lastDepartures, rows) : "";
        var next = new JRELedLayout.Board(width, height, bands, grid, List.copyOf(rows), status, platformSuffix, settings.showStopovers(),
            settings.getFontColor().getAsARGB(), settings.getBackColor().getAsARGB());
        // Keep the identity fast path in LedSurface on unchanged CRN updates.
        if (!next.equals(board)) board = next;
    }

    private JRELedLayout.Departure departure(DisplayEntry entry, S settings, int arrow) {
        var train = entry.getTrainData().getTrainData();
        var station = entry.getStationData().getStationData();
        boolean hasCategory = !train.getCategoryName().isBlank();
        String name = switch (settings.getTrainTextMode()) {
            case LINE_NAME -> train.getLineName();
            case CATEGORY_NAME -> hasCategory ? train.getCategoryName() : train.getLineName();
            case TRAIN_NAME -> {
                String entityName = train.crndisplaynext$getTrainEntityName();
                yield entityName.isBlank() ? station.getTrainName() : entityName;
            }
        };
        if (name == null || name.isBlank()) name = "—";
        DLColor color = switch (settings.getTrainTextMode()) {
            case LINE_NAME -> train.getLineColor();
            case CATEGORY_NAME -> hasCategory ? train.getCategoryColor() : train.getLineColor();
            case TRAIN_NAME -> train.getCategoryColor();
        };
        var service = AbstractJRETrainLedRenderer.service(name, settings.showColor() ? color : DLColor.TRANSPARENT,
            settings.getFontColor());

        String time = ModUtils.formatTime(station.getScheduledDepartureTime(), settings.getTimeDisplay() == ETimeDisplay.ETA);
        BoardEntry raw = entry.getStationData().raw();
        String delay = isLate(raw) ? delayLabel(raw.deviation(CallDirection.DEPARTURE)) : "";
        String dest = destination(entry, settings);
        String via = "";
        if (settings.showStopovers()) {
            via = entry.getStopovers().stream().map(StationRef::displayName)
                .filter(stop -> stop != null && !stop.isBlank())
                .collect(Collectors.joining(loc("separator")));
            if (!via.isEmpty()) via += " " + loc("stopovers_suffix");
        }

        String platform = showPlatform() ? station.getRealTimeStation().info().platform() : "";
        if (platform == null) platform = "";
        return new JRELedLayout.Departure(service, time, delay, dest, via, platform, arrow);
    }

    private static String destination(DisplayEntry entry, AbstractJRESettings settings) {
        BoardEntry raw = entry.getStationData().raw();
        if (raw != null) {
            String major = settings.showMajorStation() ? ThroughTerminusCache.majorOf(raw) : null;
            if (major != null) return CustomLanguage.translate("gui.crndisplaynext.jre.direction", major).getString();
            String through = ThroughTerminusCache.terminusOf(raw);
            if (through != null && !through.isBlank()) return through;
        }
        return entry.getStationData().getDestination();
    }

    private static String statusText(List<DisplayEntry> departures, List<JRELedLayout.Departure> rows) {
        List<String> messages = new ArrayList<>();
        for (int i = 0; i < rows.size(); i++) {
            JRELedLayout.Departure row = rows.get(i);
            if (row.delay().isEmpty()) continue;
            BoardEntry raw = departures.get(i).getStationData().raw();
            String cause = delayCause(raw);
            String message = raw.displayName(CallDirection.DEPARTURE) + " " + raw.destination().displayName() + " " + row.delay();
            messages.add(cause.isBlank() ? message : message + "：" + cause);
        }
        return String.join("  +++  ", messages);
    }

    private static boolean isLate(BoardEntry entry) {
        return entry != null && entry.isDelayed(CallDirection.DEPARTURE);
    }

    private static String delayLabel(long deviationTicks) {
        return "遅れ" + Math.max(1, Math.round(deviationTicks / 20.0 / 60.0)) + "分";
    }

    private static String delayCause(BoardEntry raw) {
        try {
            return raw.primaryDelay()
                .map(delay -> CustomLanguage.translate(delay.translationKey(), delay.argValues().toArray()).getString())
                .orElse("");
        } catch (RuntimeException ignored) {
            return "";
        }
    }

    private static String loc(String suffix) {
        return CustomLanguage.translate("gui.crndisplaynext.jre." + suffix).getString();
    }

    private void logTerminusCoverage(AdvancedDisplayBlockEntity be) {
        if (!CRNDisplayNextMod.LOGGER.isDebugEnabled()) return;
        long now = System.currentTimeMillis();
        if (now - lastCoverageLog < 2000L) return;
        lastCoverageLog = now;
        long resolved = lastDepartures.stream().map(entry -> entry.getStationData().raw())
            .filter(raw -> raw != null && ThroughTerminusCache.terminusOf(raw) != null).count();
        CRNDisplayNextMod.LOGGER.debug("[Through] board at {}: {}/{} resolved",
            be.getBlockPos(), resolved, lastDepartures.size());
    }
}
