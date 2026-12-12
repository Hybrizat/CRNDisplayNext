package com.hybrizat.crndisplaynext.display.ber;

import java.awt.geom.Path2D;
import java.util.ArrayList;
import java.util.List;

/** The route moves right along the lower row and returns along the upper row. */
final class VisRingLayout {
    private static final int TURN_RADIUS = 33;
    private static final int STRAIGHT_INSET = 12;

    record Point(double x, double y, double heading) {}
    record Stop(double distance, boolean lowerRow) {}

    private final double left = 52;
    private final double right;
    private final double middle;
    private final double straight;
    private final double turn = Math.PI * TURN_RADIUS;
    private final double lap;

    VisRingLayout(int width, int top, int bottom) {
        right = width - left;
        middle = (top + bottom) / 2.0;
        straight = right - left;
        lap = 2 * (straight + turn);
    }

    List<Stop> stops(int count) {
        int lower = (count + 1) / 2;
        List<Stop> result = new ArrayList<>(count);
        addRow(result, lower, 0, true);
        addRow(result, count - lower, straight + turn, false);
        return result;
    }

    private void addRow(List<Stop> result, int count, double start, boolean lower) {
        for (int i = 0; i < count; i++) {
            double offset = count == 1 ? straight / 2
                : STRAIGHT_INSET + i * (straight - 2 * STRAIGHT_INSET) / (count - 1);
            result.add(new Stop(start + offset, lower));
        }
    }

    int labelWidth(int stationCount) {
        int lower = (stationCount + 1) / 2;
        return lower < 2 ? (int) straight : Math.max(2, (int) ((straight - 2 * STRAIGHT_INSET) / (lower - 1)) - 4);
    }

    double lap() { return lap; }

    Point at(double distance) {
        double d = distance - lap * Math.floor(distance / lap);
        if (d <= straight) return new Point(left + d, middle + TURN_RADIUS, 0);
        d -= straight;
        if (d < turn) {
            double a = d / TURN_RADIUS;
            return new Point(right + TURN_RADIUS * Math.sin(a), middle + TURN_RADIUS * Math.cos(a), -a);
        }
        d -= turn;
        if (d <= straight) return new Point(right - d, middle - TURN_RADIUS, Math.PI);
        double a = (d - straight) / TURN_RADIUS;
        return new Point(left - TURN_RADIUS * Math.sin(a), middle - TURN_RADIUS * Math.cos(a), Math.PI - a);
    }

    Path2D segment(double from, double to) {
        Path2D path = new Path2D.Double();
        Point start = at(from);
        path.moveTo(start.x, start.y);
        int steps = Math.max(1, (int) Math.ceil((to - from) / 4));
        for (int i = 1; i <= steps; i++) {
            Point p = at(from + (to - from) * i / steps);
            path.lineTo(p.x, p.y);
        }
        return path;
    }
}
