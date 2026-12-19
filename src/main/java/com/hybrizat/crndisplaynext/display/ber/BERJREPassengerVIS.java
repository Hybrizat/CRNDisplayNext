package com.hybrizat.crndisplaynext.display.ber;

import com.hybrizat.crndisplaynext.CRNDisplayNextMod;
import com.hybrizat.crndisplaynext.client.DynamicTextureHolder;
import com.hybrizat.crndisplaynext.client.TextureHolderSweeper;
import com.hybrizat.crndisplaynext.client.FontLoader;
import com.hybrizat.crndisplaynext.display.renderer.UpperLCDRenderer;
import com.hybrizat.crndisplaynext.display.renderer.LayoutConfig;
import com.hybrizat.crndisplaynext.display.settings.JREVISSettings;
import com.hybrizat.crndisplaynext.train.TrainView;
import de.mrjulsen.crn.CreateRailwaysNavigator;
import de.mrjulsen.crn.api.core.StopVisitState;
import de.mrjulsen.crn.block.blockentity.AdvancedDisplayBlockEntity;
import de.mrjulsen.crn.block.blockentity.AdvancedDisplayBlockEntity.EUpdateReason;
import de.mrjulsen.crn.client.ber.AdvancedDisplayRenderInstance;
import de.mrjulsen.crn.client.ber.variants.AbstractAdvancedDisplayRenderer;
import de.mrjulsen.crn.client.lang.CustomLanguage;
import de.mrjulsen.crn.config.ModClientConfig;
import de.mrjulsen.crn.util.ModUtils;
import de.mrjulsen.mcdragonlib.client.ber.BERGraphics;
import de.mrjulsen.mcdragonlib.client.util.RenderUtils;
import de.mrjulsen.mcdragonlib.util.DLColor;
import de.mrjulsen.mcdragonlib.util.time.DLTime;
import de.mrjulsen.mcdragonlib.util.time.TimeContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.joml.Vector3f;

import java.awt.*;
import java.awt.font.TextLayout;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.util.List;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * JRE Passenger VIS — E235-0 replica.
 * Coordinates the canvas (730×420 → DynamicTexture) and delegates
 * drawing to UpperLCDRenderer / LowerLCD (inline for now).
 */
public class BERJREPassengerVIS implements AbstractAdvancedDisplayRenderer<JREVISSettings> {

    private static final String KEY_OOS      = "block." + CreateRailwaysNavigator.MOD_ID + ".advanced_display.ber.not_in_service";
    private static final String KEY_NO_BOARD = "block." + CreateRailwaysNavigator.MOD_ID + ".advanced_display.ber.do_not_board";

    private static final UpperLCDRenderer UPPER = new UpperLCDRenderer(LayoutConfig.E235_0);

    // Canvas (e235_0/__init__.py)
    private static final int SW = 730, SH = 420, UH = 130;
    // Only the render thread paints here. draw() clears both halves, then each
    // holder copies its own pixels synchronously before the next display draws.
    private static final BufferedImage CANVAS = new BufferedImage(SW, SH, BufferedImage.TYPE_INT_RGB);
    // Lower LCD (constants.py STOPS_*)
    private static final int STOPS_WIDTH = 42;
    private static final int STOPS_BAR_HEIGHT = 30;
    private static final int BAR_OVERHANG = 10;
    private static final int BAR_TIP = 12;
    private static final int JOIN_STROKE = 4;
    private static final int JOIN_GAP = 3;
    private static final int JOIN_STEP = JOIN_STROKE + JOIN_GAP;
    private static final Color DARK_BG = new Color(25, 25, 25);
    private static final Color WHITE_BG = new Color(230, 230, 230);
    private static final Color INACTIVE = new Color(110, 110, 110);
    private static final Color CURRENT_COLOR = new Color(226, 180, 25);
    private static final Color GREEN = new Color(116, 193, 30);
    private static final Color RED = new Color(224, 54, 37);
    private static final Color PASSED_COLOR = new Color(80, 80, 80); // Gray for passed stations

    private static final int FONT_STOPS = 22, FONT_TIME = 14;
    private static final int STOP_RADIUS = 11;
    /** Smallest size a vertical station name may shrink to before it is allowed to clip. */
    private static final int FONT_STOPS_MIN = 10;

    private static final class Entry {
        final DynamicTextureHolder holder = new DynamicTextureHolder(SW, SH);
        final VisRoutePages pager = new VisRoutePages();
        int lastActive;
        int lastSample;
        int lastPaint;
        boolean circular;
        TrainView view;
        VisRoutePages.Page routePage;
        VisConnections.Page transfers;
        VisDoorIndicator.Prediction doorPrediction;
        boolean showDoors;
    }
    /** A display is considered dead after this many ticks without renderer activity. */
    private static final int STALE_AFTER_TICKS = 200;
    private static final Map<AdvancedDisplayBlockEntity, Entry> H = new IdentityHashMap<>();
    private static final int RESYNC_INTERVAL_TICKS = 5;
    private final AtomicBoolean dirty = new AtomicBoolean(true);

    @Override public void render(BERGraphics<AdvancedDisplayBlockEntity> g, float pt,
                                  AdvancedDisplayRenderInstance p, int l, boolean bs) {
        var be = g.blockEntity();
        if (!be.isController()) return;
        Level level = be.getLevel();
        if (level == null) return;
        float width = be.getXSizeScaled() * 16 - 4;
        float height = be.getYSizeScaled() * 16 - 4;
        if (width <= 0 || height <= 0) return;

        // Create may construct the BER during Flywheel's parallel carriage build.
        // The actual render call is where it is safe to allocate and upload GL textures.
        Entry entry = H.computeIfAbsent(be, ignored -> new Entry());
        int now = TextureHolderSweeper.clientTicks;
        entry.lastActive = now;
        boolean invalidated = dirty.getAndSet(false) || !entry.holder.isReady();
        if (invalidated || now - entry.lastSample >= RESYNC_INTERVAL_TICKS) {
            entry.lastSample = now;
            TrainView view = TrainView.of(be);
            JREVISSettings settings = getDisplaySettings(be);
            boolean inService = view != null && !view.isIrregular(settings.showDoNotBoardText());
            entry.doorPrediction = inService && view.hasRoute()
                ? VisDoorIndicator.sample(be, view.waiting(), entry.doorPrediction) : null;
            boolean nearStop = inService && view.hasRoute() && (view.waiting() || isApproaching(view));
            entry.showDoors = entry.doorPrediction != null && settings.showExit() && nearStop;
            VisConnections.Page transfers = inService && view.hasRoute() && settings.showConnections() && !view.cancelled()
                ? VisConnections.sample(be, view.waiting(), nearStop, now) : null;
            boolean circular = view != null && view.route().size() >= 2 && (settings.circularMode() || view.cyclic());
            VisRoutePages.Page page = null;
            if (circular || !inService) {
                entry.pager.reset();
            } else {
                page = entry.pager.update(view.route(), view.waiting(), settings.getPageIntervalSecs(), now);
            }
            if (invalidated || !Objects.equals(entry.view, view) || !Objects.equals(entry.routePage, page)
                || !Objects.equals(entry.transfers, transfers) || entry.circular != circular || now - entry.lastPaint >= 20) {
                repaint(entry.holder, view, settings, level, circular, page, transfers);
                entry.transfers = transfers;
                entry.view = view;
                entry.circular = circular;
                entry.routePage = page;
                entry.lastPaint = now;
            }
        }
        if (!entry.holder.isReady()) return;
        float x = 2;
        float y = 2;
        if (entry.circular) {
            float scale = Math.min(width / SW, height / SH);
            x += (width - SW * scale) / 2;
            y += (height - SH * scale) / 2;
            width = SW * scale;
            height = SH * scale;
        }
        Direction facing = be.getBlockState().getValue(HorizontalDirectionalBlock.FACING);
        RenderUtils.renderTexture(entry.holder.getId(), g,
            new Vector3f(x, y, 0.02f), width, height,
            0, 0, 1, 1,
            facing, DLColor.WHITE, l, false);
        if (entry.showDoors) {
            var badge = entry.doorPrediction.forFace(facing, bs).texture();
            float sx = width / SW;
            float sy = height / SH;
            RenderUtils.renderTexture(badge.getId(), g,
                new Vector3f(x + VisDoorIndicator.X * sx, y + VisDoorIndicator.Y * sy, 0.04f),
                VisDoorIndicator.WIDTH * sx, VisDoorIndicator.HEIGHT * sy,
                0, 0, 1, 1, facing, DLColor.WHITE, l, false);
        }
    }

    @Override public void update(Level lv, BlockPos pos, BlockState st,
                                  AdvancedDisplayBlockEntity be,
                                  AdvancedDisplayRenderInstance p, EUpdateReason r) {
        dirty.set(true);
    }

    private void repaint(DynamicTextureHolder holder, TrainView view, JREVISSettings cfg, Level lv,
                         boolean circular, VisRoutePages.Page page, VisConnections.Page transfers) {
        BufferedImage img = CANVAS;
        Graphics2D g2 = img.createGraphics();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        try {
            draw(g2, view, cfg, lv, circular, page, transfers);
        } catch (RuntimeException e) {
            CRNDisplayNextMod.LOGGER.error("[VIS] Failed to paint display", e);
            return;
        } finally {
            g2.dispose();
        }
        holder.copyFromBuffered(img);
        holder.upload();
        holder.markReady();
    }

    // ═══════════════════════════════════════════════════════════════════════════
    //  Master draw — delegates upper to UpperLCDRenderer, keeps lower inline
    // ═══════════════════════════════════════════════════════════════════════════

    private void draw(Graphics2D g, TrainView d, JREVISSettings cfg, Level lv, boolean circular,
                      VisRoutePages.Page page, VisConnections.Page transfers) {
        g.setColor(DARK_BG); g.fillRect(0, 0, SW, SH);
        g.setColor(WHITE_BG); g.fillRect(0, UH, SW, SH - UH);
        if (d == null || d.isIrregular(cfg.showDoNotBoardText())) {
            // Which of the two texts applies depends on the same setting that got us
            // here: with the soft terminus included, SOFT_TERMINUS_ANNOUNCED must read
            // as "do not board" too, not as a generic out-of-service.
            oos(g, d != null && d.shouldNotBoard(cfg.showDoNotBoardText()));
            return;
        }
        List<TrainView.StopView> stops = d.route();
        if (stops.isEmpty()) return;

        // Build model from CRN data. The badge is the 種別 where one is configured and
        // the line name otherwise; the badge therefore always takes the 種別 colour,
        // while the upper band is either 種別- or line-coloured by setting. Each stop
        // below may still override the band colour with its own section's colour.
        Color lineColor = toAwt(d.lineColor(), GREEN);
        Color catColor  = toAwt(d.categoryColor(), lineColor);
        Color ribbon    = cfg.showLineColor() ? lineColor : catColor;
        String cat = d.badge();
        String timeStr = new DLTime(lv, DLTime.defaultTimeSystem())
            .format(ModClientConfig.TIME_FORMAT.get().getFormat(), TimeContext.INGAME, DLTime.defaultTimeSystem());

        // 行先, already resolved through the through-service chain by TrainView.
        String dest = d.destination();
        if (dest.isBlank() && !stops.isEmpty())
            dest = stops.get(stops.size() - 1).name();

        // Station name must agree with prefix(): "ただいま" names the station the train is
        // standing at, "次は" names the one it is heading for. Always using the next
        // stop made a dwelling train read "ただいま <次站>".
        TrainView.StopView named = d.waiting() ? d.currentStop() : null;
        if (named == null) named = d.nextStop();
        String stnName = named != null ? named.name() : stops.get(0).name();

        UPPER.render(g, new UpperLCDRenderer.Model(
            dest,
            cat, catColor,
            prefix(d),
            stnName,
            timeStr, ribbon));

        g.setClip(0, UH, SW, SH - UH);
        long now = ModUtils.getTransformedWorldTime();
        if (transfers != null) drawConnections(g, transfers);
        else if (circular) lowerCirc(g, stops, ribbon, d.waiting(), now);
        else lowerPage(g, stops, page, ribbon, d.waiting(), now);
        g.setClip(null);
    }

    private static void drawConnections(Graphics2D g, VisConnections.Page page) {
        String heading = CustomLanguage.translate("gui.crndisplaynext.jre.vis.transfers").getString();
        var title = FontLoader.layout(font(31), heading, g.getFontRenderContext());
        g.setColor(DARK_BG);
        title.draw(g, (SW - title.getAdvance()) / 2, UH + 43);
        if (page.count() > 1) {
            var counter = FontLoader.layout(font(20), page.number() + " / " + page.count(), g.getFontRenderContext());
            counter.draw(g, SW - 30 - counter.getAdvance(), UH + 41);
        }
        g.setColor(new Color(165, 165, 165));
        g.fillRect(26, UH + 58, SW - 52, 2);

        int count = page.lines().size();
        int columns = count <= 3 ? 1 : 2;
        int rows = Math.ceilDiv(count, columns);
        int width = (SW - 48) / columns;
        int height = (SH - UH - 80) / rows;
        int size = count == 1 ? 54 : count == 2 ? 43 : columns == 1 ? 36 : 30;
        for (int i = 0; i < count; i++) {
            var line = page.lines().get(i);
            int cy = UH + 70 + height * (i / columns) + height / 2;
            var label = FontLoader.layout(font(size), displayText(line.name()), g.getFontRenderContext());
            var ink = label.getBounds();
            double scale = Math.min(1, (width - 36 - size) / Math.max(1, ink.getWidth()));
            int x = 24 + i % columns * width + 12;
            if (count == 1) x = (int) ((SW - size - 16 - ink.getWidth() * scale) / 2);
            g.setColor(toAwt(line.color(), INACTIVE));
            g.fillRect(x, cy - size / 2, size, size);
            g.setColor(DARK_BG);
            var transform = AffineTransform.getTranslateInstance(x + size + 16, cy);
            transform.scale(scale, 1);
            transform.translate(-ink.getMinX(), -ink.getCenterY());
            g.fill(label.getOutline(transform));
        }
    }

    /** CRN colour to AWT, falling back when the line/category has no colour of its own. */
    private static Color toAwt(DLColor color, Color fallback) {
        return color == null || color.isTransparent() ? fallback : new Color(color.getRed(), color.getGreen(), color.getBlue());
    }

    // ═══════════════════════════════════════════════════════════════════════════
    //  Lower LCD (inline for now — to be extracted)
    // ═══════════════════════════════════════════════════════════════════════════

    // E235-1000 JapaneseDisplay — two-row bar layout (JapaneseDisplay.show_stops)
    void lowerPage(Graphics2D g, List<TrainView.StopView> route, VisRoutePages.Page page, Color rc, boolean dwelling, long now) {
        List<TrainView.StopView> stops = route.subList(page.from(), page.to());
        int n = stops.size();
        if (n == 0) return;
        Font tf = font(FONT_TIME);
        int curr = page.active();
        int perLine = n <= VisRoutePages.STOPS_PER_ROW ? n : Math.ceilDiv(n, 2);
        int stopsW = page.upcoming() ? 100 : STOPS_WIDTH;
        int x = (SW - stopsW * perLine) / 2;
        int y = (int)(SH * 0.28);                          // 117
        int barH = STOPS_BAR_HEIGHT;                       // 30
        boolean twoRows = n > perLine;
        int hLine = twoRows ? 105 : 150;
        int topPad = 40;

        // Each row reads from left to right, including where the route wraps to the second row.
        boolean rowHasEta = false;
        for (int i = 0; i < n; i++) {
            int column = i % perLine;
            int line = i < perLine ? 1 : 2;
            int cellLeft = x + column * stopsW;
            int lY = y + hLine * line + topPad * (line - 1);
            var stop = stops.get(i);
            rowHasEta |= stop.visitState() == StopVisitState.UPCOMING && stop.scheduledArrival() > now;
            boolean first = column == 0;
            boolean last = column == perLine - 1 || i == n - 1;
            boolean wraps = last && line == 1 && twoRows;
            boolean joinedHead = first && line == 2;
            boolean pointed = last && (wraps || !twoRows || page.continuesAfter());
            int start = cellLeft - (first ? BAR_OVERHANG : 0);
            int unitWidth = last && rowHasEta ? g.getFontMetrics(tf).stringWidth("分") + 3 : 0;
            int end = cellLeft + stopsW + (last ? BAR_OVERHANG : 0);

            g.setColor(stop.isPassed() ? PASSED_COLOR : toAwt(stop.routeColor(), rc));
            drawStrip(g, start, end + unitWidth, lY, barH, joinedHead, pointed);
            if (wraps) drawJoin(g, end + unitWidth + JOIN_GAP, lY, barH);
            if (joinedHead) drawJoin(g, start - 2 * JOIN_STEP, lY, barH);
            if (unitWidth > 0) {
                g.setFont(tf);
                g.setColor(WHITE_BG);
                g.drawString("分", end, lY + barH / 2 + 5);
            }
            if (last) rowHasEta = false;
        }

        // Station names — vertical kanji above bar (draw_station_name at l_y-7)
        for (int i = 0; i < n; i++) {
            int localI = i;
            int ptr = (localI % perLine) * stopsW;
            int line = (localI < perLine) ? 1 : 2;
            int lY = y + hLine * line + topPad * (line - 1);

            de.mrjulsen.crn.api.core.StopVisitState visitState = stops.get(i).visitState();
            boolean isPassed = visitState == StopVisitState.PASSED;
            boolean active = !isPassed;
            // A wrapped second row only has the gap between the first row's bar and
            // its own bar to grow into; the first row has the whole upper area. Long
            // names shrink to that space instead of being clipped at the screen edge.
            int minTop = (line == 1) ? UH + 2 : (y + hLine + barH + 4);
            g.setColor(isPassed ? PASSED_COLOR : (active ? DARK_BG : INACTIVE));
            drawVertUp(g, stops.get(i).name(), x + ptr + stopsW / 2, lY - 7, minTop);
        }

        // Marks (draw_marks) — white ring r=11 active, small dot r=5 inactive,
        // inner red disk at curr_stop, gray for passed
        for (int i = 0; i < n; i++) {
            int localI = i;
            int ptr = (localI % perLine) * stopsW;
            int line = (localI < perLine) ? 1 : 2;
            int lY = y + hLine * line + topPad * (line - 1);
            int cx = x + ptr + stopsW / 2;
            int cy = lY + barH / 2;
            
            de.mrjulsen.crn.api.core.StopVisitState visitState = stops.get(i).visitState();
            boolean isPassed = visitState == StopVisitState.PASSED;
            boolean active = !isPassed;

            if (active) {
                drawStopCircle(g, cx, cy, STOP_RADIUS, WHITE_BG);
                // JR East highlights the station the train is bound for — the one it
                // stands at while dwelling, the one it is approaching while running.
                if (i == curr) { g.setColor(CURRENT_COLOR); g.fillOval(cx - 9, cy - 9, 18, 18); }
                if (visitState == StopVisitState.UPCOMING) {
                    eta(g, tf, stops.get(i), cx, cy, STOP_RADIUS, now);
                }
            } else {
                // Passed stations: small gray dot
                g.setColor(PASSED_COLOR); g.fillOval(cx - 5, cy - 5, 10, 10);
                g.setColor(DARK_BG); g.drawOval(cx - 5, cy - 5, 10, 10);
            }
        }

        // Pointer pentagon (draw_ptr) marks the station the train is STOPPING at.
        // It is only meaningful while dwelling, so it is suppressed while running
        // rather than being dragged onto the station ahead.
        //
        // The y position must follow the row the marked station is actually drawn in:
        // a long route wraps onto a second row, whose bars sit at
        // y + hLine*2 + topPad. Hard-coding the first row's y left the marker floating
        // over the wrong bar as soon as the train moved into the wrapped part.
        if (curr >= 0) {
            int ptrLine = (curr < perLine) ? 1 : 2;
            int ptrY = y + hLine * ptrLine + topPad * (ptrLine - 1);
            int cellLeft = x + (curr % perLine) * stopsW;
            if (dwelling) {
                boolean rowStart = curr % perLine == 0;
                drawPtrPentagon(g, cellLeft, ptrY, barH, stopsW, rowStart, rowStart && ptrLine == 2);
            } else {
                Color bound = toAwt(stops.get(curr).routeColor(), rc);
                drawTravelArrow(g, Math.max(x, cellLeft - TRAVEL_ARROW_W), ptrY, barH, bound);
            }
        }

        // Disclaimer bottom-right (draw_route_disclaimer)
        g.setFont(font(10)); g.setColor(DARK_BG);
        String disc = "のりかえ、待合せ時間は含まれません。電車により多少時間が異なります。一部区間では時間を表示しません。";
        int dw = g.getFontMetrics().stringWidth(disc);
        g.drawString(disc, SW - 8 - dw, SH - 4);
        if (page.upcoming() || page.count() > 1) {
            g.setFont(font(13));
            String label = page.upcoming() ? "この先の停車駅" : "路線図 " + page.number() + "/" + page.count();
            g.drawString(label, 10, SH - 4);
        }
    }

    private static void drawStrip(Graphics2D g, int start, int end, int y, int height, boolean notch, boolean tip) {
        if (!notch && !tip) {
            g.fillRect(start, y, end - start, height);
            return;
        }
        int middle = y + height / 2;
        int point = end + (tip ? BAR_TIP : 0);
        int inset = start + (notch ? BAR_TIP : 0);
        g.fillPolygon(new int[]{start, end, point, end, start, inset},
            new int[]{y, y, middle, y + height, y + height, middle}, 6);
    }

    private static void drawJoin(Graphics2D g, int x, int y, int height) {
        int middle = y + height / 2;
        int bottom = y + height;
        for (int i = 0; i < 2; i++, x += JOIN_STEP) {
            g.fillPolygon(
                new int[]{x, x + JOIN_STROKE, x + JOIN_STROKE + BAR_TIP, x + JOIN_STROKE, x, x + BAR_TIP},
                new int[]{y, y, middle, bottom, bottom, middle}, 6);
        }
    }

    private static void drawPtrPentagon(Graphics2D g, int cellLeft, int barY, int barH, int stopsW,
                                        boolean rowStart, boolean joinedHead) {
        int start = cellLeft - (rowStart ? BAR_OVERHANG : 3);
        int shoulder = cellLeft + stopsW - 5;
        g.setColor(WHITE_BG);
        drawStrip(g, start, shoulder + 3, barY, barH, joinedHead, true);
        g.setColor(RED);
        drawStrip(g, start, shoulder, barY, barH, joinedHead, true);
        int dotR = 6;
        g.setColor(WHITE_BG);
        g.fillOval(cellLeft + stopsW / 2 - dotR, barY + barH / 2 - dotR, dotR * 2, dotR * 2);
    }

    void lowerCirc(Graphics2D g, List<TrainView.StopView> stops, Color rc, boolean dwelling, long now) {
        VisRingLayout ring = new VisRingLayout(SW, UH, SH);
        var positions = ring.stops(stops.size());
        int labelWidth = ring.labelWidth(stops.size());
        int radius = Math.clamp(labelWidth / 2, 2, STOP_RADIUS);
        int active = -1;
        Stroke previousStroke = g.getStroke();
        g.setStroke(new BasicStroke(22, BasicStroke.CAP_BUTT, BasicStroke.JOIN_ROUND));
        for (int i = 0; i < stops.size(); i++) {
            var stop = stops.get(i);
            double end = positions.get(i).distance();
            double start = i == 0 ? positions.getLast().distance() - ring.lap() : positions.get(i - 1).distance();
            g.setColor(stop.isPassed() ? PASSED_COLOR : toAwt(stop.routeColor(), rc));
            g.draw(ring.segment(start, end));
            if (!stop.isPassed() && active < 0) active = i;
        }
        g.setStroke(previousStroke);

        if (active >= 0 && !dwelling) {
            double end = positions.get(active).distance();
            double start = active == 0 ? positions.getLast().distance() - ring.lap() : positions.get(active - 1).distance();
            double gap = end - start;
            var arrowPosition = ring.at(end - Math.min(23, gap / 2));
            Graphics2D arrow = (Graphics2D) g.create();
            arrow.translate(arrowPosition.x(), arrowPosition.y());
            arrow.rotate(arrowPosition.heading());
            double scale = Math.min(1, gap / 34);
            arrow.scale(scale, scale);
            drawTravelArrow(arrow, -TRAVEL_ARROW_W / 2, -8, 16, toAwt(stops.get(active).routeColor(), rc));
            arrow.dispose();
        }

        Font timeFont = font(FONT_TIME);
        for (int i = 0; i < stops.size(); i++) {
            var stop = stops.get(i);
            var position = positions.get(i);
            var point = ring.at(position.distance());
            int x = (int) Math.round(point.x());
            int y = (int) Math.round(point.y());
            if (dwelling && i == active) {
                drawRingPointer(g, point, labelWidth);
            } else {
                Color fill = stop.isPassed() ? INACTIVE : i == active ? CURRENT_COLOR : WHITE_BG;
                drawStopCircle(g, x, y, radius, fill);
                if (stop.visitState() == StopVisitState.UPCOMING) {
                    eta(g, timeFont, stop, x, y, radius, now);
                }
            }
            g.setColor(stop.isPassed() ? PASSED_COLOR : DARK_BG);
            int top = position.lowerRow() ? y + 16 : UH + 6;
            int bottom = position.lowerRow() ? SH - 7 : y - 16;
            drawRingName(g, stop.name(), x, top, bottom, labelWidth, position.lowerRow());
        }
    }

    private static void drawRingPointer(Graphics2D g, VisRingLayout.Point point, int labelWidth) {
        Graphics2D marker = (Graphics2D) g.create();
        marker.translate(point.x(), point.y());
        marker.rotate(point.heading());
        double scale = Math.min(1, labelWidth / 34.0);
        marker.scale(scale, scale);
        marker.setColor(RED);
        marker.fillPolygon(new int[]{-13, 5, 14, 5, -13}, new int[]{-11, -11, 0, 11, 11}, 5);
        marker.setColor(WHITE_BG);
        marker.fillOval(-7, -6, 12, 12);
        marker.dispose();
    }

    private void drawRingName(Graphics2D g, String name, int x, int top, int bottom, int width, boolean lower) {
        String text = displayText(name);
        int count = text.codePointCount(0, text.length());
        if (count == 0 || top >= bottom) return;
        int size = Math.max(1, Math.min(Math.min(FONT_STOPS, width), (bottom - top) / count));
        Graphics2D cell = (Graphics2D) g.create();
        cell.clipRect(x - width / 2, top, width, bottom - top);
        drawVertCells(cell, text, x, lower ? top : bottom - count * size, size);
        cell.dispose();
    }

    private static final int TRAVEL_ARROW_W = 18;
    /** Two arrow colours, picked against the ribbon so the arrow is never invisible. */
    private static final Color ARROW_DARK_RED = new Color(139, 24, 24);
    private static final Color ARROW_DARK_GREEN = new Color(27, 106, 20);

    /**
     * The travel arrow must stay visible against the route ribbon, whose colour is the
     * line/category colour and therefore arbitrary. Two fixed variants are swapped by
     * hue: a green ribbon gets the dark red arrow and anything else the dark green one.
     */
    private static Color arrowColorFor(Color ribbon) {
        boolean greenish = ribbon.getGreen() >= ribbon.getRed() && ribbon.getGreen() >= ribbon.getBlue();
        return greenish ? ARROW_DARK_RED : ARROW_DARK_GREEN;
    }

    /**
     * Green/dark right-pointing arrow drawn on the boundary between the station the
     * train left and the station it is approaching, per the JR East layout. Only shown
     * while running; the red pentagon is used while dwelling instead.
     */
    private void drawTravelArrow(Graphics2D g, int leftX, int barY, int barH, Color ribbon) {
        int midY = barY + barH / 2;
        int notch = TRAVEL_ARROW_W - 9;
        g.setColor(arrowColorFor(ribbon));
        g.fillPolygon(
            new int[]{leftX, leftX + notch, leftX + TRAVEL_ARROW_W, leftX + notch, leftX},
            new int[]{barY, barY, midY, barY + barH, barY + barH}, 5);
    }

    private static void drawStopCircle(Graphics2D g, int cx, int cy, int radius, Color fill) {
        g.setColor(fill);
        g.fillOval(cx - radius, cy - radius, radius * 2, radius * 2);
        g.setColor(DARK_BG);
        g.drawOval(cx - radius, cy - radius, radius * 2, radius * 2);
    }

    private static void eta(Graphics2D g, Font font, TrainView.StopView stop, int cx, int cy, int radius, long now) {
        long remaining = stop.scheduledArrival() - now;
        if (remaining <= 0) return;
        String minutes = Long.toString(remaining / 1200);
        TextLayout label = new TextLayout(minutes, font, g.getFontRenderContext());
        var bounds = label.getBounds();
        // Fit the ink rectangle's diagonal inside the circle, including multi-digit times.
        double diagonal = Math.hypot(bounds.getWidth(), bounds.getHeight());
        double scale = Math.min(1, (2 * radius - 3) / diagonal);
        AffineTransform transform = AffineTransform.getTranslateInstance(cx, cy);
        transform.scale(scale, scale);
        transform.translate(-bounds.getCenterX(), -bounds.getCenterY());
        g.setColor(DARK_BG);
        g.fill(label.getOutline(transform));
    }

    private void oos(Graphics2D g, boolean nb) {
        // CRN's own keys, so the text follows the game language instead of being
        // hardcoded English like the rest of the VIS chrome.
        String key = nb ? KEY_NO_BOARD : KEY_OOS;
        String text = CustomLanguage.translate(key).getString();
        if (text.isBlank()) return;
        var layout = FontLoader.layout(font(40), text, g.getFontRenderContext());
        g.setColor(DARK_BG);
        layout.draw(g, (SW - layout.getAdvance()) / 2, SH / 2);
    }

    private static String prefix(TrainView d) {
        if (d.waiting()) return "ただいま";
        return isApproaching(d) ? "まもなく" : "次は";
    }

    private static boolean isApproaching(TrainView view) {
        if (view.nextStop() == null) return false;
        long tta = view.nextStop().realtimeArrival() - ModUtils.getTransformedWorldTime();
        return tta > 0 && tta < 100;
    }

    private static Font font(int size) {
        return FontLoader.bold(size);
    }

    /**
     * Vertical station name that grows upward from {@code bottom} and shrinks to fit
     * the space down to {@code minTop}. JR East narrows the character size instead of
     * clipping, which is what a long name such as 甘露平ティンバー needs.
     */
    private void drawVertUp(Graphics2D g, String name, int cx, int bottom, int minTop) {
        String text = displayText(name);
        int n = text.codePointCount(0, text.length());
        if (n == 0) return;
        int size = fitSize(n, bottom - minTop);
        drawVertCells(g, text, cx, bottom - n * size, size);
    }

    /** Per-character size that keeps {@code n} glyphs inside {@code available} pixels. */
    private static int fitSize(int n, int available) {
        if (n <= 0) return FONT_STOPS;
        return Math.min(FONT_STOPS, Math.max(FONT_STOPS_MIN, available / n));
    }

    private static String displayText(String name) {
        return com.hybrizat.crndisplaynext.client.KanjiConverter.toDisplay(name, font(FONT_STOPS));
    }

    /**
     * Draws one glyph per {@code size}-tall cell, each in a font that can actually
     * display it and centred both across the column and within its cell.
     */
    private void drawVertCells(Graphics2D g, String text, int cx, int top, int size) {
        Font base = font(size);
        for (int index = 0, cell = 0; index < text.length(); cell++) {
            int codePoint = text.codePointAt(index);
            String ch = new String(Character.toChars(codePoint));
            Font f = Character.isBmpCodePoint(codePoint) ? FontLoader.resolveFor(base, (char) codePoint)
                : base.canDisplay(codePoint) ? base : new Font(Font.SANS_SERIF, Font.BOLD, size);
            index += ch.length();
            // g.setFont(f) is REQUIRED: g.drawString renders with the font currently
            // set on the Graphics2D, not with the one passed to getFontMetrics(). The
            // fallback faces have different metrics from the primary face, so
            // measuring one and drawing the other shifted each glyph.
            g.setFont(f);
            var fm = g.getFontMetrics();
            int cw = fm.stringWidth(ch);
            int cellTop = top + cell * size;
            // Baseline that centres the glyph's ink in its cell, so mixed fallback
            // faces still sit on an even column.
            int baseline = cellTop + (size + fm.getAscent() - fm.getDescent()) / 2;
            g.drawString(ch, cx - cw / 2, baseline);
        }
    }
    public static void clear() {
        VisConnections.clear();
        H.values().forEach(entry -> entry.holder.close());
        H.clear();
        VisDoorIndicator.releaseTextures();
    }

    /**
     * Activity-based reclamation: release a holder only after its display has
     * been quiet for STALE_AFTER_TICKS (block unloaded, removed, or the
     * carriage dismantled). Live displays - including carriage-mounted VIS,
     * whose block entity never lives in the level's BE map - keep getting
     * touched by CRN's renderer calls, so they are never reaped.
     */
    public static void cleanup() {
        int now = TextureHolderSweeper.clientTicks;
        VisConnections.cleanup(now);
        H.values().removeIf(entry -> {
            if (now - entry.lastActive < STALE_AFTER_TICKS) return false;
            entry.holder.close();
            return true;
        });
        if (H.isEmpty()) VisDoorIndicator.releaseTextures();
    }
}
