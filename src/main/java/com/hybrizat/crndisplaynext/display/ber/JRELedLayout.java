package com.hybrizat.crndisplaynext.display.ber;

import java.util.List;
import java.util.regex.Pattern;

import com.hybrizat.crndisplaynext.display.ber.DepartureBoardGrid.Cell;
import com.hybrizat.crndisplaynext.display.ber.DepartureBoardGrid.Column;

import static com.hybrizat.crndisplaynext.display.ber.LedCanvas.Align.*;

/** E233-style destination layouts and the fixed columns of a JRE three-colour departure board. */
final class JRELedLayout {
    static final int TIME_GREEN = 0x76EC56;
    static final int DELAY_RED = 0xFF5340;

    private static final Pattern CLOCK = Pattern.compile("[0-9]{1,2}:[0-9]{2}");
    private static final int COLON_WIDTH = 4;

    record Service(String name, int badge, int ink) {}

    record Train(int width, Service service, String destination, String nextStop, int ink, int background) {}

    record Departure(Service service, String time, String delay, String destination, String via, String platform, int arrow) {}

    record Board(int width, int height, int bandCount, DepartureBoardGrid grid,
                 List<Departure> rows, String status, String platformSuffix, boolean showVia,
                 int ink, int background) {
        boolean hasDelay() { return rows.stream().anyMatch(row -> !row.delay.isEmpty()); }
    }

    static LedCanvas train(Train frame) {
        int w = frame.width;
        LedCanvas canvas = new LedCanvas(w, 32, frame.background);
        Service service = frame.service;
        if (frame.destination.isBlank() && frame.nextStop.isBlank()) {
            int labelWidth = Math.min(w - 4, LedCanvas.textWidth(service.name, 21) + 12);
            service(canvas, service, 21, (w - labelWidth) / 2, 4, labelWidth, 24);
            return canvas;
        }

        int left = 2;
        if (!service.name.isBlank()) {
            int serviceWidth = Math.min(w * 43 / 100, Math.max(w / 3, LedCanvas.textWidth(service.name, 16) + 8));
            service(canvas, service, 16, left, 3, serviceWidth, 26);
            left += serviceWidth + 5;
        }
        int mainWidth = w - left - 2;
        if (frame.nextStop.isBlank()) {
            canvas.text(frame.destination, frame.ink, 26, left, 2, mainWidth, 28, CENTER, true);
        } else {
            canvas.text(frame.destination, frame.ink, 17, left, 1, mainWidth, 15, CENTER, true);
            canvas.text(frame.nextStop, frame.ink, 15, left, 17, mainWidth, 14, CENTER, true);
        }
        return canvas;
    }

    static int trainWidth(int maxWidth, int blockWidth, int blockHeight) {
        return Math.clamp(Math.round(32f * Math.max(1, blockWidth - 4) / Math.max(1, blockHeight - 4)), 64, maxWidth);
    }

    static LedCanvas board(Board frame, boolean showDelay, String emptyMessage, String languageCode) {
        LedCanvas canvas = new LedCanvas(frame.width, frame.height, frame.background);
        LedBitmapFont bitmap = frame.width < 60 ? null : LedBitmapFont.forLanguage(languageCode);
        int bands = frame.bandCount;
        int step = (frame.height - 2) / bands;
        int top = (frame.height - step * bands) / 2;
        int rowHeight = step - (step < 14 ? 2 : 3);
        int font = frame.width < 60 ? 11 : frame.width < 90 ? 12 : frame.width < 150 ? 14 : 16;
        if (frame.rows.isEmpty()) {
            canvas.text(emptyMessage, frame.ink, font, 3, (frame.height - rowHeight) / 2,
                frame.width - 6, rowHeight, CENTER, true);
            return canvas;
        }

        DepartureBoardGrid grid = frame.grid;
        int perDeparture = grid.bandsPerDeparture();
        Cell service = grid.cell(Column.SERVICE);
        Cell time = grid.cell(Column.TIME);
        Cell platform = grid.cell(Column.PLATFORM);
        Cell destination = grid.cell(Column.DESTINATION);
        boolean separateVia = frame.showVia && destination.width() >= 100;
        Cell via = new Cell(0, 0, destination.band());
        if (separateVia) {
            int mainWidth = destination.width() * 3 / 5;
            via = new Cell(destination.x() + mainWidth + 6, destination.width() - mainWidth - 6, destination.band());
            destination = new Cell(destination.x(), mainWidth, destination.band());
        }
        boolean writePlatformSuffix = platform.width() >= 33;

        for (int i = 0; i < frame.rows.size(); i++) {
            Departure row = frame.rows.get(i);
            int y = top + i * step * perDeparture;
            drawBoardService(canvas, bitmap, row.service, frame.background, font,
                service, y + service.band() * step, rowHeight);
            boolean late = showDelay && !row.delay.isEmpty();
            int timeY = y + time.band() * step;
            if (late) {
                boardText(canvas, null, row.delay, DELAY_RED, font, time, timeY, rowHeight, CENTER, false);
            } else {
                drawTime(canvas, row.time, font, time, timeY, rowHeight);
            }

            String head = row.destination;
            if (!separateVia && !row.via.isBlank()) {
                head = head.isBlank() ? row.via : head + "   " + row.via;
            }
            int destY = y + destination.band() * step;
            boardText(canvas, bitmap, head, frame.ink, font, destination, destY, rowHeight, CENTER, true);
            if (separateVia) {
                boardText(canvas, bitmap, row.via, frame.ink, font - 2, via, destY, rowHeight, LEFT, true);
            }
            String platformText = row.platform.isBlank() || !writePlatformSuffix
                ? row.platform : row.platform + frame.platformSuffix;
            boardText(canvas, null, platformText, TIME_GREEN, font - 2, platform, y + platform.band() * step, rowHeight, CENTER, true);
            if (row.arrow != 0) {
                Cell arrow = grid.cell(row.arrow < 0 ? Column.LEFT_ARROW : Column.RIGHT_ARROW);
                boardText(canvas, null, row.arrow < 0 ? "←" : "→", TIME_GREEN, font, arrow,
                    y + arrow.band() * step, rowHeight, CENTER, false);
            }
        }
        if (!frame.status.isBlank()) {
            canvas.text(frame.status, frame.ink, font - 1, 3, top + (bands - 1) * step,
                frame.width - 6, rowHeight, LEFT, true);
        }
        return canvas;
    }

    private static void drawBoardService(LedCanvas canvas, LedBitmapFont bitmap, Service service, int background, int font,
                                         Cell cell, int y, int height) {
        if (cell.width() == 0 || service.name.isBlank()) return;
        if (service.badge != 0) canvas.fill(cell.x(), y, cell.width(), height, service.badge);
        int padding = service.badge == 0 ? 0 : Math.min(2, cell.width() / 8);
        int width = cell.width() - 2 * padding;
        int size = fittedSize(service.name, font, Math.max(8, font - 5), width);
        canvas.boardText(bitmap, service.name, service.ink, size, cell.x() + padding, y + 1, width, height - 2,
            CENTER, true, service.badge == 0 ? background : service.badge);
    }

    private static void drawTime(LedCanvas canvas, String value, int font, Cell cell, int y, int height) {
        if (cell.width() >= 16 && CLOCK.matcher(value).matches()) {
            // A one-digit hour keeps the same colon and minute positions as a two-digit hour.
            String time = value.length() == 4 ? " " + value : value;
            int digit = Math.min(9, (cell.width() - COLON_WIDTH) / 4);
            int x = cell.x() + (cell.width() - digit * 4 - COLON_WIDTH) / 2;
            int size = Math.min(font, digit * 2 + 1);
            for (int i = 0; i < time.length(); i++) {
                int w = i == 2 ? COLON_WIDTH : digit;
                canvas.text(time.substring(i, i + 1), TIME_GREEN, size, x, y, w - 1, height, CENTER, false);
                x += w;
            }
        } else {
            boardText(canvas, null, value, TIME_GREEN, font, cell, y, height, CENTER, true);
        }
    }

    private static void boardText(LedCanvas canvas, LedBitmapFont bitmap, String value, int color, int font,
                                  Cell cell, int y, int height, LedCanvas.Align align, boolean scroll) {
        if (cell.width() <= 0 || value.isBlank()) return;
        int size = fittedSize(value, font, Math.max(8, font - 3), cell.width());
        canvas.boardText(bitmap, value, color, size, cell.x(), y, cell.width(), height, align, scroll);
    }

    private static int fittedSize(String text, int nominalSize, int smallest, int width) {
        int size = nominalSize;
        while (size > smallest && LedCanvas.textWidth(text, size) > width) size--;
        return size;
    }

    private static void service(LedCanvas canvas, Service service, int size, int x, int y, int w, int h) {
        if (service.name.isBlank() || w < 2) return;
        if (service.badge != 0) canvas.fill(x, y, w, h, service.badge);
        int pad = Math.min(2, w / 4);
        canvas.text(service.name, service.ink, size, x + pad, y + 1, w - 2 * pad, h - 2, CENTER, false);
    }
}
