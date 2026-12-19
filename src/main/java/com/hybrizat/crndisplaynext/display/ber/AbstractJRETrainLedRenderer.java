package com.hybrizat.crndisplaynext.display.ber;

import com.hybrizat.crndisplaynext.display.settings.JRETrainSignSettings;
import com.hybrizat.crndisplaynext.display.settings.JRETrainSignSettings.Layout;
import com.hybrizat.crndisplaynext.display.settings.JRETrainSignSettings.Left;
import com.hybrizat.crndisplaynext.display.settings.JRETrainSignSettings.Main;
import com.hybrizat.crndisplaynext.train.TrainView;
import de.mrjulsen.crn.api.core.ref.LineRef;
import de.mrjulsen.crn.CreateRailwaysNavigator;
import de.mrjulsen.crn.block.blockentity.AdvancedDisplayBlockEntity;
import de.mrjulsen.crn.block.blockentity.AdvancedDisplayBlockEntity.EUpdateReason;
import de.mrjulsen.crn.client.ber.AdvancedDisplayRenderInstance;
import de.mrjulsen.crn.client.ber.variants.AbstractAdvancedDisplayRenderer;
import de.mrjulsen.crn.client.lang.CustomLanguage;
import de.mrjulsen.mcdragonlib.client.ber.BERGraphics;
import de.mrjulsen.mcdragonlib.util.DLColor;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

abstract class AbstractJRETrainLedRenderer<S extends JRETrainSignSettings>
    implements AbstractAdvancedDisplayRenderer<S> {

    private static final String CRN_TEXT = "block." + CreateRailwaysNavigator.MOD_ID + ".advanced_display.ber.";
    private final LedSurface<JRELedLayout.Train> surface = new LedSurface<>();
    private volatile Pages pages;

    record Pages(JRELedLayout.Train primary, JRELedLayout.Train alternate, int seconds) {
        boolean showAlternate(long millis) {
            return alternate != null && (millis / (seconds * 1000L) & 1) != 0;
        }
    }

    protected abstract int maxWidth();

    @Override
    public void render(BERGraphics<AdvancedDisplayBlockEntity> graphics, float partial,
                       AdvancedDisplayRenderInstance parent, int light, boolean backSide) {
        Pages current = pages;
        if (current == null) return;
        boolean alternate = current.showAlternate(System.currentTimeMillis());
        surface.update(alternate ? current.alternate : current.primary);
        surface.render(graphics, light, alternate, true, JRELedLayout::train);
    }

    @Override
    public void update(Level level, BlockPos pos, BlockState state, AdvancedDisplayBlockEntity be,
                       AdvancedDisplayRenderInstance parent, EUpdateReason reason) {
        if (!be.isController()) return;
        S settings = getDisplaySettings(be);
        TrainView train = TrainView.of(be);
        int width = JRELedLayout.trainWidth(maxWidth(), be.getXSizeScaled() * 16, be.getYSizeScaled() * 16);
        if (train == null || train.isIrregular(settings.showDoNotBoardText())) {
            boolean noBoard = train != null && train.shouldNotBoard(settings.showDoNotBoardText());
            String text = CustomLanguage.translate(CRN_TEXT + (noBoard ? "do_not_board" : "not_in_service")).getString();
            int ink = settings.getFontColor().getAsARGB();
            var status = new JRELedLayout.Service(text, 0, ink);
            var updated = new Pages(new JRELedLayout.Train(width, status, "", "", ink,
                settings.getBackColor().getAsARGB()), null, settings.intervalSeconds());
            if (!updated.equals(pages)) pages = updated;
            return;
        }

        // TrainView falls back to the train name for VIS. A sign needs the actual line
        // to skip a missing line page and preserve the original category-only layout.
        var line = be.getTrain().map(snapshot -> snapshot.line()).orElse(LineRef.NONE);
        Pages updated = signs(train, line.name(), line.color(), settings, width);
        if (!updated.equals(pages)) pages = updated;
    }

    static Pages signs(TrainView train, String line, DLColor lineColor, JRETrainSignSettings settings, int width) {
        Layout layout = settings.layout();
        Main main = layout.main();
        boolean lineOnly = main == Main.LINE_ONLY;
        boolean alternate = main == Main.ALTERNATE || main == Main.LOOP;
        Left left = layout.left();
        if (lineOnly) left = line.isBlank() ? Left.CATEGORY : Left.LINE;
        if (left == Left.AUTO) {
            // Keep the line available as its own page on trains without a category.
            left = train.categoryName().isBlank() && !alternate ? Left.LINE : Left.CATEGORY;
        }
        String name = switch (left) {
            case TRAIN -> train.trainName();
            case HIDDEN -> "";
            case LINE -> line;
            default -> train.categoryName();
        };
        DLColor color = left == Left.LINE ? lineColor : train.categoryColor();
        var badge = service(name, settings.showLineColor() ? color : DLColor.TRANSPARENT, settings.getFontColor());

        String destination = train.destination();
        if (main == Main.LOOP || main == Main.DIRECTION) {
            String direction = train.loopDirection();
            if (!direction.isBlank()) {
                destination = CustomLanguage.translate("gui.crndisplaynext.jre.direction", direction).getString();
            }
        }
        boolean showNext = switch (layout.next()) {
            case ALWAYS -> true;
            case STOPPED -> train.waiting();
            case MOVING -> !train.waiting();
            case OFF -> false;
        };
        String next = "";
        if (!lineOnly && showNext && train.nextStop() != null && !train.nextStop().name().isBlank()) {
            next = CustomLanguage.translate("gui.crndisplaynext.jre.next_stop_prefix").getString() + train.nextStop().name();
        }

        String primary = switch (main) {
            case LINE_ONLY -> "";
            case LINE -> line.isBlank() && name.isBlank() ? destination : line;
            default -> destination.isBlank() ? line : destination;
        };
        if (primary.equals(name) && !lineOnly) primary = "";
        if (primary.isBlank() && !next.isBlank()) {
            primary = next;
            next = "";
        }
        int ink = settings.getFontColor().getAsARGB();
        int background = settings.getBackColor().getAsARGB();
        var first = new JRELedLayout.Train(width, badge, primary, next, ink, background);
        JRELedLayout.Train second = null;
        if (alternate && !line.isBlank()
            && !line.equals(name) && !line.equals(primary) && !primary.isBlank()) {
            second = new JRELedLayout.Train(width, badge, line, next, ink, background);
        }
        return new Pages(first, second, settings.intervalSeconds());
    }

    static JRELedLayout.Service service(String name, DLColor color, DLColor ink) {
        if (color == null || color.isTransparent()) return new JRELedLayout.Service(name, 0, ink.getAsARGB());
        DLColor contrast = DLColor.pickBasedOnBrightness(color, LIGHT_FONT_COLOR, DARK_FONT_COLOR, 0.5f);
        return new JRELedLayout.Service(name, color.getAsARGB(), contrast.getAsARGB());
    }
}
