package com.hybrizat.crndisplaynext.display.ber;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/** Fixed display modules shared by every departure on one board. */
record DepartureBoardGrid(Map<DepartureBoardGrid.Column, DepartureBoardGrid.Cell> cells, int bandsPerDeparture) {
    private static final int DOTS_PER_UNIT = 3;
    private static final int INSET = 3;
    private static final int GAP = 5;

    enum Column {
        LEFT_ARROW(7), SERVICE(30), TIME(29), DESTINATION(28), PLATFORM(24), RIGHT_ARROW(7);

        final int minimum;

        Column(int minimum) { this.minimum = minimum; }
    }

    record Cell(int x, int width, int band) {
        private static final Cell EMPTY = new Cell(0, 0, 0);
    }

    DepartureBoardGrid {
        cells = Map.copyOf(cells);
    }

    static DepartureBoardGrid of(int width, int serviceWidth, int timeWidth, int destinationWidth,
                                 boolean platform, boolean leftArrow, boolean rightArrow) {
        var preferred = new EnumMap<Column, Integer>(Column.class);
        preferred.put(Column.SERVICE, requested(serviceWidth, 55));
        preferred.put(Column.TIME, requested(timeWidth, 44));
        preferred.put(Column.DESTINATION, requested(destinationWidth, 62));
        preferred.put(Column.PLATFORM, platform ? 37 : 0);
        preferred.put(Column.LEFT_ARROW, leftArrow ? 14 : 0);
        preferred.put(Column.RIGHT_ARROW, rightArrow ? 14 : 0);

        List<Column> columns = List.of(Column.values()).stream().filter(col -> preferred.get(col) > 0).toList();
        int minimum = columns.stream().mapToInt(col -> Math.min(preferred.get(col), col.minimum)).sum();
        boolean stacked = minimum + gaps(columns.size(), GAP) + 2 * INSET > width;
        var cells = new EnumMap<Column, Cell>(Column.class);
        Column stretch = destinationWidth < 0 ? Column.DESTINATION : null;
        if (width < 60 && columns.contains(Column.TIME) && columns.contains(Column.DESTINATION)) {
            List<Column> service = columns.stream().filter(col -> col == Column.SERVICE || col == Column.PLATFORM).toList();
            if (!service.isEmpty()) {
                List<Column> clock = columns.stream().filter(col -> col == Column.TIME
                    || col == Column.LEFT_ARROW || col == Column.RIGHT_ARROW).toList();
                place(cells, service, preferred, width, 2, 0, serviceWidth < 0 ? Column.SERVICE : null);
                place(cells, clock, preferred, width, 2, 1, null);
                place(cells, List.of(Column.DESTINATION), preferred, width, 2, 2, stretch);
                return new DepartureBoardGrid(cells, 3);
            }
        }
        if (stacked) {
            List<Column> top = columns.stream().filter(col -> col == Column.SERVICE || col == Column.TIME).toList();
            List<Column> bottom = columns.stream().filter(col -> col != Column.SERVICE && col != Column.TIME).toList();
            // When all configured fields belong to one band, give that band the full height.
            stacked = !top.isEmpty() && !bottom.isEmpty();
            if (stacked) {
                int gap = width < 64 ? 2 : GAP;
                place(cells, top, preferred, width, gap, 0, serviceWidth < 0 ? Column.SERVICE : null);
                place(cells, bottom, preferred, width, gap, 1, stretch);
            }
        }
        if (!stacked) place(cells, columns, preferred, width, GAP, 0, stretch);
        return new DepartureBoardGrid(cells, stacked ? 2 : 1);
    }

    Cell cell(Column col) { return cells.getOrDefault(col, Cell.EMPTY); }
    int capacity(int bands, boolean hasNotice) {
        return Math.max(1, (bands - (hasNotice ? 1 : 0)) / bandsPerDeparture());
    }

    private static int requested(int value, int automatic) {
        return value < 0 ? automatic : value * DOTS_PER_UNIT;
    }

    private static int gaps(int count, int gap) {
        return Math.max(0, count - 1) * gap;
    }

    private static void place(Map<Column, Cell> cells, List<Column> line, Map<Column, Integer> preferred,
                              int width, int gap, int band, Column stretch) {
        int available = width - 2 * INSET - gaps(line.size(), gap);
        int target = line.stream().mapToInt(preferred::get).sum();
        int minimum = line.stream().mapToInt(col -> Math.min(preferred.get(col), col.minimum)).sum();
        int[] widths = new int[line.size()];
        for (int i = 0; i < line.size(); i++) {
            Column column = line.get(i);
            int desired = preferred.get(column);
            int floor = Math.min(desired, column.minimum);
            if (available < minimum) {
                widths[i] = Math.max(1, floor * available / minimum);
            } else if (available < target) {
                widths[i] = floor + (desired - floor) * (available - minimum) / (target - minimum);
            } else {
                widths[i] = desired;
            }
        }

        int leftover = available;
        for (int size : widths) leftover -= size;
        // Allocate the whole remaining module to auto destination instead of resizing for each name.
        int stretchIndex = stretch == null ? -1 : line.indexOf(stretch);
        if (stretchIndex >= 0) {
            widths[stretchIndex] += leftover;
            leftover = 0;
        }
        int x = INSET + leftover / 2;
        for (int i = 0; i < line.size(); i++) {
            cells.put(line.get(i), new Cell(x, widths[i], band));
            x += widths[i] + gap;
        }
    }
}
