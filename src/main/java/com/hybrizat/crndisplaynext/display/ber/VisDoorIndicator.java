package com.hybrizat.crndisplaynext.display.ber;

import com.hybrizat.crndisplaynext.client.DynamicTextureHolder;
import com.hybrizat.crndisplaynext.client.FontLoader;
import de.mrjulsen.crn.api.core.ref.StationRef;
import de.mrjulsen.crn.block.blockentity.AdvancedDisplayBlockEntity;
import de.mrjulsen.crn.client.lang.CustomLanguage;
import de.mrjulsen.crn.data.CarriageData;
import de.mrjulsen.crn.data.TrainExitSide;
import net.minecraft.core.Direction;

import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.util.UUID;

/** Passenger-facing directions for one stop, with a small shared texture per label. */
enum VisDoorIndicator {
    LEFT("left_door"),
    RIGHT("right_door"),
    THIS_SIDE("this_side_door"),
    OTHER_SIDE("other_side_door");

    static final int X = 444, Y = 3, WIDTH = 120, HEIGHT = 28;
    private static final Color BACKGROUND = new Color(245, 205, 76);
    private static final Color FOREGROUND = new Color(25, 25, 25);

    private final String translationKey;
    private String paintedLabel;
    private DynamicTextureHolder texture;

    VisDoorIndicator(String suffix) {
        translationKey = "gui.crndisplaynext.jre.vis." + suffix;
    }

    private record Visit(UUID train, UUID session, int entry, StationRef station, int completedVisits) {}

    record Prediction(Visit visit, TrainExitSide side, CarriageData carriage) {
        VisDoorIndicator forFace(Direction facing, boolean backSide) {
            Direction forward = carriage.assemblyDirection();
            if (carriage.isOppositeDirection()) forward = forward.getOpposite();
            return relativeToFace(side, forward, backSide ? facing.getOpposite() : facing);
        }
    }

    static Prediction sample(AdvancedDisplayBlockEntity display, boolean waiting, Prediction previous) {
        var train = display.getTrain().orElse(null);
        var stop = (waiting ? display.getCurrentStop() : display.getNextStop()).orElse(null);
        var carriage = display.getCarriageData();
        if (train == null || train.position() == null || carriage == null
                || stop == null || !stop.station().isKnown()) return null;

        var visit = new Visit(train.trainId(), train.sessionId(), stop.entryIndex(),
            stop.station(), stop.completedVisits());
        var position = train.position();
        // At departure CRN can already report a different navigation target. Keep the
        // arrival prediction for this visit, including the orientation on arrival.
        if (waiting && previous != null && visit.equals(previous.visit())) return previous;
        if (waiting != (position.distanceToNextStop() < 0) || position.exitSide() == TrainExitSide.UNKNOWN) {
            return null;
        }
        return new Prediction(visit, position.exitSide(), carriage);
    }

    static VisDoorIndicator relativeToFace(TrainExitSide side, Direction forward, Direction face) {
        // CRN's left/right is relative to the station facing. Convert it to the carriage's side.
        Direction doors = side == TrainExitSide.LEFT ? forward.getClockWise() : forward.getCounterClockWise();
        if (forward.getAxis() == face.getAxis()) {
            // The viewer looks opposite the screen's facing.
            return doors == face.getCounterClockWise() ? RIGHT : LEFT;
        }
        // On a side-facing display, "this side" is the side the viewer looks towards.
        return doors == face.getOpposite() ? THIS_SIDE : OTHER_SIDE;
    }

    DynamicTextureHolder texture() {
        String label = CustomLanguage.translate(translationKey).getString();
        if (texture == null) texture = new DynamicTextureHolder(WIDTH, HEIGHT);
        if (!label.equals(paintedLabel)) {
            texture.copyFromBuffered(paint(label));
            texture.upload();
            paintedLabel = label;
        }
        return texture;
    }

    static BufferedImage paint(String label) {
        BufferedImage image = new BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        try {
            g.setColor(BACKGROUND);
            g.fillRect(0, 0, WIDTH, HEIGHT);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            Font base = FontLoader.bold(18);
            Font[] fonts = new Font[label.length()];
            int[] widths = new int[label.length()];
            int total = 0;
            for (int i = 0; i < label.length(); i++) {
                fonts[i] = FontLoader.resolveFor(base, label.charAt(i));
                widths[i] = g.getFontMetrics(fonts[i]).charWidth(label.charAt(i));
                total += widths[i];
            }
            if (total > WIDTH - 10) {
                double scale = (WIDTH - 10.0) / total;
                g.translate(5, 0);
                g.scale(scale, 1);
            } else {
                g.translate((WIDTH - total) / 2.0, 0);
            }
            var metrics = g.getFontMetrics(base);
            int baseline = (HEIGHT + metrics.getAscent() - metrics.getDescent()) / 2;
            g.setColor(FOREGROUND);
            int x = 0;
            for (int i = 0; i < label.length(); i++) {
                g.setFont(fonts[i]);
                g.drawString(label.substring(i, i + 1), x, baseline);
                x += widths[i];
            }
        } finally {
            g.dispose();
        }
        return image;
    }

    static void releaseTextures() {
        for (VisDoorIndicator indicator : values()) {
            if (indicator.texture == null) continue;
            indicator.texture.close();
            indicator.texture = null;
            indicator.paintedLabel = null;
        }
    }
}
