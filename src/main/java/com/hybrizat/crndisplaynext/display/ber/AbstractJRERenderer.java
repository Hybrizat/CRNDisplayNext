package com.hybrizat.crndisplaynext.display.ber;

import com.hybrizat.crndisplaynext.CRNDisplayNextMod;
import com.hybrizat.crndisplaynext.api.IBasicTrainDisplayDataExt;
import com.hybrizat.crndisplaynext.display.EJRETrainTextMode;
import com.hybrizat.crndisplaynext.display.settings.AbstractJRESettings;
import de.mrjulsen.crn.api.core.ref.StationRef;
import de.mrjulsen.crn.block.blockentity.AdvancedDisplayBlockEntity;
import de.mrjulsen.crn.block.blockentity.AdvancedDisplayBlockEntity.EUpdateReason;
import de.mrjulsen.crn.block.properties.ETimeDisplay;
import de.mrjulsen.crn.client.ber.AdvancedDisplayRenderInstance;
import de.mrjulsen.crn.client.ber.variants.AbstractAdvancedDisplayRenderer;
import de.mrjulsen.crn.client.lang.CustomLanguage;
import com.hybrizat.crndisplaynext.compat.ETrainStopState;
import com.hybrizat.crndisplaynext.compat.BasicTrainDisplayData;
import com.hybrizat.crndisplaynext.compat.DisplayEntry;
import com.hybrizat.crndisplaynext.compat.TrainStopDisplayData;
import com.hybrizat.crndisplaynext.train.ThroughTerminusCache;
import de.mrjulsen.crn.api.core.CallDirection;
import de.mrjulsen.crn.api.core.snapshot.BoardEntry;
import de.mrjulsen.crn.util.ModUtils;
import de.mrjulsen.mcdragonlib.client.ber.BERGraphics;
import de.mrjulsen.mcdragonlib.client.ber.BERLabel;
import de.mrjulsen.mcdragonlib.client.ber.BERLabel.EScrollMode;
import de.mrjulsen.mcdragonlib.client.gui.widgets.richtext.PaddingF;
import de.mrjulsen.mcdragonlib.data.ETextAlignment;
import de.mrjulsen.mcdragonlib.util.DLColor;
import de.mrjulsen.mcdragonlib.util.Pair;
import de.mrjulsen.mcdragonlib.util.TextUtils;
import de.mrjulsen.mcdragonlib.util.math.Point;
import de.mrjulsen.mcdragonlib.util.math.Rectangle;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

/**
 * Shared renderer for all JRE LED display variants.
 *
 * Layout (JR East style):  [Arrow?] [TrainText] [Time] [Destination方面] [Platform番線?] [Arrow?]
 *
 * Column width policy:
 *   FIXED (>= 0): use configured px value; text clips if too wide
 *   AUTO  (= -1): compute max rendered width across ALL rows once per update,
 *                 use that as the column width for ALL rows uniformly.
 *                 This ensures time column aligns across all rows.
 *
 * The two-pass layout:
 *   Pass 1: set text content on all row labels, measure rendered width per label
 *   Pass 2: compute per-column max width, then position all labels
 */
public abstract class AbstractJRERenderer<S extends AbstractJRESettings>
    implements AbstractAdvancedDisplayRenderer<S> {

    protected static final float LINE_HEIGHT     = 5.4f;
    protected static final float BASE_SCALE      = 0.4f;
    protected static final float BASE_H_SCALE_MIN = 0.2f;

    /** How long each half of the timetable-time / delay flip stays on screen. */
    private static final long TIME_FLIP_MS = 4000;
    /** Distance of the delay caption's top edge from the bottom of the display. */
    private static final float STATUS_BOTTOM_INSET = 6f;

    protected static final int COL_TRAIN_TEXT  = 0;
    protected static final int COL_TIME        = 1;
    protected static final int COL_DEST        = 2;
    protected static final int COL_PLATFORM    = 3;
    protected static final int COL_COUNT       = 4;

    protected List<DisplayEntry> lastDepartures = new ArrayList<>();
    public List<DisplayEntry> getLastDepartures() { return lastDepartures; }

    /** Last time the through-terminus coverage diagnostic was written, for throttling. */
    private long lastCoverageLog;

    protected BERLabel[][] rows     = new BERLabel[0][];
    // Out-of-service label shown when no trains available
    private   BERLabel     oosLabel = new BERLabel();
    // Delay caption along the bottom edge (only while something is late)
    private final BERLabel statusLabel = new BERLabel();
    private boolean        statusVisible;

    /**
     * Per row: {timetable time, delay text or null}. JR East flips the time cell
     * between the two while a train is late, so both variants have to be kept and
     * the phase decided at render time, not in update().
     */
    private String[][] rowTimes = new String[0][];
    /** Which half of the flip is on screen; -1 forces the first apply. */
    private long    timePhase = -1;
    private boolean timeDirty = true;

    protected abstract boolean showPlatform();
    // Subclass returns reserved arrow width (left + right) so layout can offset
    protected float arrowReservedLeft(S settings)  { return 0f; }
    protected float arrowReservedRight(S settings) { return 0f; }

    // ── tick ──────────────────────────────────────────────────────────────
    @Override
    public void tick(Level level, BlockPos pos, BlockState state,
                     AdvancedDisplayBlockEntity be, AdvancedDisplayRenderInstance parent) {
        Rectangle clip = Rectangle.withSize(2, 2,
            be.getXSizeScaled() * 16 - 4, be.getYSizeScaled() * 16 - 4);
        boolean glow = be.isGlowing();
        oosLabel.clippingArea.set(clip);
        oosLabel.glowing.set(glow);
        statusLabel.clippingArea.set(clip);
        statusLabel.glowing.set(glow);
        for (BERLabel[] row : rows)
            for (BERLabel lbl : row) { lbl.clippingArea.set(clip); lbl.glowing.set(glow); }
    }

    // ── render ────────────────────────────────────────────────────────────
    @Override
    public void render(BERGraphics<AdvancedDisplayBlockEntity> graphics,
                       float partial, AdvancedDisplayRenderInstance parent,
                       int light, boolean backSide) {
        if (rows.length == 0) {
            oosLabel.render(graphics, light);
            return;
        }

        // The flip is shared by every row so the board does not flicker row by row.
        long phase = (System.currentTimeMillis() / TIME_FLIP_MS) & 1L;
        if (timeDirty || phase != timePhase) {
            applyTimeTexts(phase);
            timePhase = phase;
            timeDirty = false;
        }

        for (BERLabel[] row : rows)
            for (BERLabel lbl : row)
                lbl.render(graphics, light);
        if (statusVisible) statusLabel.render(graphics, light);
    }

    /** Shows the timetable time on phase 0 and the delay on phase 1, where there is one. */
    private void applyTimeTexts(long phase) {
        int n = Math.min(rows.length, rowTimes.length);
        for (int i = 0; i < n; i++) {
            String[] times = rowTimes[i];
            if (times == null || times[0] == null) continue;
            rows[i][COL_TIME].text.set(TextUtils.text(
                phase == 1 && times[1] != null ? times[1] : times[0]));
        }
    }

    // ── update ────────────────────────────────────────────────────────────
    @Override
    public void update(Level level, BlockPos pos, BlockState state,
                       AdvancedDisplayBlockEntity be,
                       AdvancedDisplayRenderInstance parent, EUpdateReason reason) {

        if (!be.isController()) {
            rows = new BERLabel[0][];
            rowTimes = new String[0][];
            statusVisible = false;
            return;
        }

        S settings = getDisplaySettings(be);
        int baselineRows = Math.max(1, be.getYSizeScaled() * 3 - 1);
        DLColor font = settings.getFontColor();

        // Update out-of-service label — full width, scrolls if needed
        int totalWForOos = be.getXSizeScaled() * 16;
        oosLabel.text.set(TextUtils.text(loc("gui.crndisplaynext.jre.out_of_service", "準備中")));
        oosLabel.color.set(font);
        oosLabel.position.set(Point.of(3, 3));
        oosLabel.verticalScale.set(Pair.of(BASE_SCALE, BASE_SCALE));
        oosLabel.horizontalScale.set(Pair.of(BASE_H_SCALE_MIN, BASE_SCALE));
        oosLabel.preferredWidth.set((float)(totalWForOos - 6));
        oosLabel.horizontalScrollMode.set(BERLabel.EScrollMode.WHEN_NEEDED);

        // Filter — mirrors CRN's default informative board (BERPlatformInformative):
        // every train whose timetable includes this station and that will DEPART
        // here (departure board → exclude section-terminus entries), cancelled
        // trains only until scheduledDeparture + LEAD_TIME.
        // Note: deliberately NO "departing soon" time window (BERPlatformSimple
        // behavior) — the board lists all upcoming departures at this station.
        // Cancellation handling is deliberately NOT repeated here.
        //
        // CRN's AdvancedDisplayTarget.prepare already builds the board with
        // BoardQuery.withCancelled(true) and filters it through
        // ITrainStopTypeSetting.accepts, which is exactly the rule that used to be
        // copied below ("keep cancelled trains only until scheduled departure plus
        // DISPLAY_LEAD_TIME"). Keeping a second copy meant the two could disagree, and
        // this copy read isCancelled() off a TrainSnapshot that station and platform
        // displays never have — so it treated every departure as cancelled and threw
        // away the whole board outside the lead-time window.
        List<DisplayEntry> board = com.hybrizat.crndisplaynext.compat.CrnDisplayAdapter.board(be);

        // The delay caption needs a row of its own. Only a board more than one block
        // tall can spare one, and only while a train that remains visible is actually
        // late — so the row count only drops when there is something to report.
        int reducedRows = Math.max(1, baselineRows - 1);
        boolean roomForStatus = be.getYSizeScaled() > 1;
        boolean anyDelay = roomForStatus && board.stream()
            .limit(reducedRows)
            .anyMatch(AbstractJRERenderer::isLate);
        int maxRows = anyDelay ? reducedRows : baselineRows;

        lastDepartures = board.stream()
            .limit(maxRows)
            .collect(Collectors.toList());
        // A platform display holds no journey snapshot, so the through-service terminus
        // has to come from the server; queue a request for the entries still missing one.
        // Client-side only: CRN guards every renderer update with isClientSide, and the
        // cache is keyed on the client tick counter.
        if (level.isClientSide()) {
            ThroughTerminusCache.request(
                lastDepartures.stream().map(e -> e.getStationData().raw()).toList());
            logTerminusCoverage(be);
        }

        int count = lastDepartures.size();
        if (count == 0) {
            rows = new BERLabel[0][];
            rowTimes = new String[0][];
            statusVisible = false;
            return;
        }

        // Rebuild label grid if needed
        if (reason == EUpdateReason.LAYOUT_CHANGED || rows == null || rows.length != count) {
            rows = new BERLabel[count][];
            for (int i = 0; i < count; i++) rows[i] = createRow(be, settings);
        }

        // ── Two-pass layout ───────────────────────────────────────────────
        // Pass 1: populate text content in all labels so getRenderedWidth() is valid
        rowTimes = new String[count][];
        for (int i = 0; i < count; i++) {
            populateText(rows[i], lastDepartures.get(i), settings, font, i);
        }
        // populateText left whichever time variant is wider in place for measuring;
        // the flip itself is applied from render().
        timeDirty = true;

        // Pass 2: compute column widths (max across all rows for AUTO columns)
        float ttW   = computeColWidth(settings.getTrainTextWidth(), settings.isAutoTrainTextWidth(),
                                      COL_TRAIN_TEXT,  count);
        float timeW = computeColWidth(settings.getTimeWidth(),      settings.isAutoTimeWidth(),
                                      COL_TIME,        count);

        // Pass 3: position all labels using uniform column widths
        int totalW = be.getXSizeScaled() * 16;
        float leftOff  = arrowReservedLeft(settings);
        float rightOff = arrowReservedRight(settings);

        // Platform width (right-anchored): compute max across rows if shown
        float platW = 0;
        if (showPlatform()) {
            for (int i = 0; i < count; i++) {
                float w = rows[i][COL_PLATFORM].getRenderedWidth();
                if (w > platW) platW = w;
            }
            if (platW > 0) platW += 2; // padding
        }

        float destX    = leftOff + 3 + ttW + timeW;
        float destMaxW = totalW - 3 - destX - (platW > 0 ? platW + 3 : 0) - rightOff;

        for (int i = 0; i < count; i++) {
            positionRow(rows[i], i, leftOff, ttW, timeW, destMaxW,
                        totalW, platW, settings.getDestWidth(), settings.isAutoDestWidth(), font);
        }

        updateStatus(be, font, anyDelay);
    }

    /**
     * Builds the bottom delay caption: one entry per late train, cause included,
     * scrolling horizontally when the line is wider than the display. Hidden when
     * nothing on the board is late, so an on-time board keeps all its rows.
     */
    private void updateStatus(AdvancedDisplayBlockEntity be, DLColor font, boolean anyDelay) {
        String text = anyDelay ? statusText(lastDepartures) : "";
        statusVisible = !text.isEmpty();
        if (!statusVisible) return;

        int totalW = be.getXSizeScaled() * 16;
        Rectangle clip = Rectangle.withSize(2, 2,
            totalW - 4, be.getYSizeScaled() * 16 - 4);
        statusLabel.text.set(TextUtils.text(text));
        statusLabel.color.set(font);
        statusLabel.clippingArea.set(clip);
        statusLabel.position.set(Point.of(3, be.getYSizeScaled() * 16 - STATUS_BOTTOM_INSET));
        statusLabel.verticalScale.set(Pair.of(BASE_SCALE, BASE_SCALE));
        statusLabel.horizontalScale.set(Pair.of(BASE_H_SCALE_MIN, BASE_SCALE));
        statusLabel.preferredWidth.set((float)(totalW - 6));
        statusLabel.horizontalScrollMode.set(EScrollMode.WHEN_NEEDED);
        statusLabel.horizontalScrollingSpeed.set(SCROLLING_SPEED);
    }

    /** "普通 三鷹 遅れ3分：信号故障" for every late train on the board. */
    private static String statusText(List<DisplayEntry> departures) {
        StringBuilder sb = new StringBuilder();
        for (DisplayEntry entry : departures) {
            BoardEntry raw = entry.getStationData().raw();
            if (raw == null || !raw.isDelayed(CallDirection.DEPARTURE)) continue;
            if (sb.length() > 0) sb.append("  +++  ");
            sb.append(raw.displayName(CallDirection.DEPARTURE));
            String dest = raw.destination().displayName();
            if (!dest.isBlank()) sb.append(' ').append(dest);
            sb.append(' ').append(delayLabel(raw.deviation(CallDirection.DEPARTURE)));
            String cause = causeLabel(raw);
            if (!cause.isEmpty()) sb.append("：").append(cause);
        }
        return sb.toString();
    }

    /** Whether this departure is late by the server's threshold. */
    private static boolean isLate(DisplayEntry entry) {
        BoardEntry raw = entry.getStationData().raw();
        return raw != null && raw.isDelayed(CallDirection.DEPARTURE);
    }

    /** "遅れ3分" — the board's own wording, like its other Japanese chrome. */
    private static String delayLabel(long deviationTicks) {
        long minutes = Math.max(1, Math.round(deviationTicks / 20.0 / 60.0));
        return "遅れ" + minutes + "分";
    }

    /**
     * The most important cause in the game's language. Args are filled in, which
     * CRN's own announcement line does not do, so causes naming another train read
     * properly instead of leaving a placeholder behind.
     */
    private static String causeLabel(BoardEntry raw) {
        return raw.primaryDelay()
            .map(delay -> {
                try {
                    return CustomLanguage.translate(delay.translationKey(), delay.argValues().toArray()).getString();
                } catch (RuntimeException ex) {
                    return "";
                }
            })
            .orElse("");
    }

    // ── Row factory ───────────────────────────────────────────────────────
    private BERLabel[] createRow(AdvancedDisplayBlockEntity be, S settings) {
        BERLabel[] row = new BERLabel[COL_COUNT];
        Rectangle clip = Rectangle.withSize(2, 2,
            be.getXSizeScaled() * 16 - 4, be.getYSizeScaled() * 16 - 4);
        DLColor font = settings.getFontColor();
        Pair<Float,Float> vScale = Pair.of(BASE_SCALE, BASE_SCALE);
        Pair<Float,Float> hScale = Pair.of(BASE_H_SCALE_MIN, BASE_SCALE);

        for (int i = 0; i < COL_COUNT; i++) {
            BERLabel lbl = row[i] = new BERLabel();
            lbl.clippingArea.set(clip);
            lbl.verticalScale.set(vScale);
            lbl.horizontalScale.set(hScale);
            lbl.color.set(font);
        }
        row[COL_TRAIN_TEXT].backgroundPadding.set(new PaddingF(0.5f));
        row[COL_TRAIN_TEXT].horizontalScrollMode.set(EScrollMode.NEVER);
        row[COL_TIME].horizontalScrollMode.set(EScrollMode.NEVER);
        row[COL_DEST].horizontalScrollMode.set(EScrollMode.WHEN_NEEDED);
        row[COL_DEST].horizontalScrollingSpeed.set(SCROLLING_SPEED);
        row[COL_PLATFORM].horizontalAlign.set(ETextAlignment.RIGHT);
        row[COL_PLATFORM].horizontalScrollMode.set(EScrollMode.NEVER);
        row[COL_PLATFORM].backgroundPadding.set(new PaddingF(0.5f));
        return row;
    }

    // ── Pass 1: set text content ──────────────────────────────────────────
    private void populateText(BERLabel[] row, DisplayEntry stop, S settings, DLColor font, int index) {
        BasicTrainDisplayData train   = stop.getTrainData().getTrainData();
        TrainStopDisplayData  station = stop.getStationData().getStationData();
        EJRETrainTextMode     mode    = settings.getTrainTextMode();
        boolean               useETA  = settings.getTimeDisplay() == ETimeDisplay.ETA;
        boolean hasLineColor = train.hasColor(ETrainStopState.DEPARTURE);

        // Train text + background color
        String  trainStr;
        DLColor bgColor;
        switch (mode) {
            case LINE_NAME -> {
                trainStr = train.getName(ETrainStopState.DEPARTURE);
                bgColor  = settings.showColor() && hasLineColor
                    ? train.getColor(ETrainStopState.DEPARTURE) : DLColor.TRANSPARENT;
            }
            case CATEGORY_NAME -> {
                if (train instanceof IBasicTrainDisplayDataExt ext) {
                    trainStr = ext.crndisplaynext$getCategoryName(ETrainStopState.DEPARTURE);
                    bgColor  = settings.showColor() && ext.crndisplaynext$hasCategoryColor(ETrainStopState.DEPARTURE)
                        ? ext.crndisplaynext$getCategoryColor(ETrainStopState.DEPARTURE) : DLColor.TRANSPARENT;
                } else { trainStr = train.getName(ETrainStopState.DEPARTURE); bgColor = DLColor.TRANSPARENT; }
            }
            default -> { // TRAIN_NAME
                if (train instanceof IBasicTrainDisplayDataExt ext) {
                    String en = ext.crndisplaynext$getTrainEntityName();
                    trainStr  = (en != null && !en.isBlank()) ? en : station.getTrainName();
                    bgColor   = settings.showColor() && ext.crndisplaynext$hasCategoryColor(ETrainStopState.DEPARTURE)
                        ? ext.crndisplaynext$getCategoryColor(ETrainStopState.DEPARTURE) : DLColor.TRANSPARENT;
                } else { trainStr = station.getTrainName(); bgColor = DLColor.TRANSPARENT; }
            }
        }
        if (trainStr == null || trainStr.isBlank()) trainStr = "—";

        BERLabel ttLbl = row[COL_TRAIN_TEXT];
        ttLbl.text.set(TextUtils.text(trainStr));
        if (!bgColor.isTransparent()) {
            ttLbl.backgroundColor.set(bgColor);
            ttLbl.color.set(DLColor.pickBasedOnBrightness(bgColor, LIGHT_FONT_COLOR, DARK_FONT_COLOR, 0.5f));
        } else {
            ttLbl.backgroundColor.set(DLColor.TRANSPARENT);
            ttLbl.color.set(font);
        }

        // Time (with padding spaces for visual separation). A late train flips this
        // cell between the timetable time and "遅れN分" at render time; the column is
        // measured against whichever of the two is wider so neither gets clipped.
        String timeText = " " + ModUtils.formatTime(station.getScheduledDepartureTime(), useETA) + " ";
        BoardEntry call = stop.getStationData().raw();
        String delayText = call != null && call.isDelayed(CallDirection.DEPARTURE)
            ? " " + delayLabel(call.deviation(CallDirection.DEPARTURE)) + " "
            : null;
        row[COL_TIME].text.set(TextUtils.text(timeText));
        if (delayText != null) {
            float scheduledW = row[COL_TIME].getRenderedWidth();
            row[COL_TIME].text.set(TextUtils.text(delayText));
            if (row[COL_TIME].getRenderedWidth() < scheduledW) {
                row[COL_TIME].text.set(TextUtils.text(timeText));
            }
        }
        row[COL_TIME].color.set(font);
        rowTimes[index] = new String[] { timeText, delayText };

        // Destination
        // CRN's own destination is the section's passenger-facing terminus, which for a
        // 直通区段 is the HANDOVER station (the next section's first stop) rather than
        // where the train ends up. Prefer the resolved through terminus so this board
        // agrees with the same train's front/side/VIS displays.
        String destination = settings.showMajorStation()
            ? ThroughTerminusCache.majorOf(stop.getStationData().raw())
            : null;
        if (destination == null || destination.isBlank()) {
            destination = ThroughTerminusCache.terminusOf(stop.getStationData().raw());
        }
        if (destination == null || destination.isBlank()) {
            destination = stop.getStationData().getDestination();
        }
        StringBuilder destText = new StringBuilder(destination)
            .append(loc("gui.crndisplaynext.jre.direction_suffix", "方面"));
        // 经由站: the stations this departure goes on to call, which is what makes a
        // 直通 service legible — the 行先 names the end of the whole through group while
        // these are the stations in between.
        if (settings.showStopovers()) {
            String via = stopovers(stop);
            if (!via.isEmpty()) {
                destText.append(' ').append(via)
                    .append(' ').append(loc("gui.crndisplaynext.jre.stopovers_suffix", "経由"));
            }
        }
        row[COL_DEST].text.set(TextUtils.text(destText.toString()));
        row[COL_DEST].color.set(font);

        // Platform
        if (showPlatform()) {
            String raw = station.getRealTimeStation().info().platform();
            String platSfx = loc("gui.crndisplaynext.jre.platform_suffix", "番線");
            row[COL_PLATFORM].text.set((raw != null && !raw.isBlank())
                ? TextUtils.text(raw + platSfx) : TextUtils.empty());
            row[COL_PLATFORM].color.set(font);
        } else {
            row[COL_PLATFORM].text.set(TextUtils.empty());
        }
    }

    // ── Compute column width (max across all rows for AUTO) ───────────────
    private float computeColWidth(byte configWidth, boolean isAuto, int col, int rowCount) {
        if (!isAuto) return Math.max(0, configWidth);
        float max = 0;
        for (BERLabel[] row : rows) {
            float w = row[col].getRenderedWidth();
            if (w > max) max = w;
        }
        return max + 1;
    }

    // ── Pass 3: position labels with uniform column widths ────────────────
    private void positionRow(BERLabel[] row, int index,
                              float leftOff, float ttW, float timeW,
                              float destMaxW, int totalW, float platW,
                              byte destConfig, boolean isAutoDestW, DLColor font) {
        float y = 3 + index * LINE_HEIGHT;
        float x = leftOff + 3;

        row[COL_TRAIN_TEXT].preferredWidth.set(ttW);
        row[COL_TRAIN_TEXT].position.set(Point.of(x, y));
        x += ttW;

        row[COL_TIME].preferredWidth.set(timeW);
        row[COL_TIME].position.set(Point.of(x, y));
        x += timeW;

        float destW = isAutoDestW ? destMaxW : Math.min(destConfig, destMaxW);
        row[COL_DEST].preferredWidth.set(Math.max(0, destW));
        row[COL_DEST].position.set(Point.of(x, y));

        if (showPlatform() && platW > 0) {
            row[COL_PLATFORM].preferredWidth.set(platW);
            row[COL_PLATFORM].position.set(Point.of(totalW - 3 - platW, y));
        } else {
            row[COL_PLATFORM].preferredWidth.set(0f);
        }
    }

    protected static String loc(String key, String fallback) {
        try { return CustomLanguage.translate(key).getString(); }
        catch (Exception e) { return fallback; }
    }

    /**
     * The stations a departure goes on to call, joined for display. Empty when the call
     * serves no onward station — a terminus, or a departure from the section's own last
     * stop — which is the common case and must not add a dangling separator.
     */
    private static String stopovers(DisplayEntry entry) {
        String sep = loc("gui.crndisplaynext.jre.separator", "  ／  ");
        StringBuilder sb = new StringBuilder();
        for (StationRef station : entry.getStopovers()) {
            String name = station.displayName();
            if (name == null || name.isBlank()) continue;
            if (sb.length() > 0) sb.append(sep);
            sb.append(name);
        }
        return sb.toString();
    }

    /** Diagnostic: how many of this board's rows will show the resolved through terminus. */
    private void logTerminusCoverage(AdvancedDisplayBlockEntity be) {
        if (!CRNDisplayNextMod.LOGGER.isDebugEnabled()) return;
        long now = System.currentTimeMillis();
        if (now - lastCoverageLog < 2000L) return;
        lastCoverageLog = now;
        int resolved = 0;
        String sample = "";
        for (DisplayEntry entry : lastDepartures) {
            var raw = entry.getStationData().raw();
            String name = ThroughTerminusCache.terminusOf(raw);
            if (sample.isEmpty()) {
                // The section the CALL belongs to, next to both candidate destinations —
                // this is what distinguishes "resolved for the right section" from
                // "resolved for wherever the train happens to be".
                sample = "row0: sec=" + raw.sectionIndex()
                    + " crn=" + entry.getStationData().getDestination()
                    + " ours=" + (name == null ? "<pending>" : name);
            }
            if (name == null) continue;
            resolved++;
        }
        CRNDisplayNextMod.LOGGER.debug("[Through] board at {} ({} rows): {}/{} resolved, {}",
            be.getBlockPos(), lastDepartures.size(), resolved, lastDepartures.size(), sample);
    }
}


