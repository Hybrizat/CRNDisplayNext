package com.hybrizat.crndisplaynext.display.ber;

import com.hybrizat.crndisplaynext.compat.CrnDisplayAdapter;
import com.hybrizat.crndisplaynext.compat.StationDisplayData;
import com.hybrizat.crndisplaynext.compat.TrainDisplayData;
import de.mrjulsen.crn.CreateRailwaysNavigator;
import de.mrjulsen.crn.block.blockentity.AdvancedDisplayBlockEntity;
import de.mrjulsen.crn.block.blockentity.AdvancedDisplayBlockEntity.EUpdateReason;
import de.mrjulsen.crn.block.display.properties.BasicDisplaySettings;
import de.mrjulsen.crn.block.display.properties.components.IShowDoNotBoardText;
import de.mrjulsen.crn.block.display.properties.components.IShowLineColorSetting;
import de.mrjulsen.crn.client.ber.AdvancedDisplayRenderInstance;
import de.mrjulsen.crn.client.ber.variants.AbstractAdvancedDisplayRenderer;
import de.mrjulsen.crn.client.lang.CustomLanguage;
import de.mrjulsen.mcdragonlib.client.ber.BERGraphics;
import de.mrjulsen.mcdragonlib.util.DLColor;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

abstract class AbstractJRETrainLedRenderer<S extends BasicDisplaySettings & IShowLineColorSetting & IShowDoNotBoardText>
    implements AbstractAdvancedDisplayRenderer<S> {

    private static final String CRN_TEXT = "block." + CreateRailwaysNavigator.MOD_ID + ".advanced_display.ber.";
    private final LedSurface<JRELedLayout.Train> surface = new LedSurface<>();

    record Sign(JRELedLayout.Service service, String destination, String next) {}

    protected abstract int maxWidth();

    protected abstract Sign sign(TrainDisplayData train, S settings);

    @Override
    public void render(BERGraphics<AdvancedDisplayBlockEntity> graphics, float partial,
                       AdvancedDisplayRenderInstance parent, int light, boolean backSide) {
        surface.render(graphics, light, false, true, JRELedLayout::train);
    }

    @Override
    public void update(Level level, BlockPos pos, BlockState state, AdvancedDisplayBlockEntity be,
                       AdvancedDisplayRenderInstance parent, EUpdateReason reason) {
        if (!be.isController()) return;
        S settings = getDisplaySettings(be);
        TrainDisplayData train = CrnDisplayAdapter.train(be);
        Sign sign;
        if (train == null || train.getState().isIrregular(settings.showDoNotBoardText())) {
            boolean noBoard = train != null && train.getState().shouldNotBoard(settings.showDoNotBoardText());
            String text = CustomLanguage.translate(CRN_TEXT + (noBoard ? "do_not_board" : "not_in_service")).getString();
            sign = new Sign(new JRELedLayout.Service(text, 0, settings.getFontColor().getAsARGB()), "", "");
        } else {
            sign = sign(train, settings);
        }
        int width = JRELedLayout.trainWidth(maxWidth(), be.getXSizeScaled() * 16, be.getYSizeScaled() * 16);
        surface.update(new JRELedLayout.Train(width, sign.service, sign.destination, sign.next,
            settings.getFontColor().getAsARGB(), settings.getBackColor().getAsARGB()));
    }

    static String destination(TrainDisplayData train) {
        return train.getCurrentStop().map(StationDisplayData::getDestination).orElse("");
    }

    static JRELedLayout.Service service(String name, DLColor color, DLColor ink) {
        if (color.isTransparent()) return new JRELedLayout.Service(name, 0, ink.getAsARGB());
        DLColor contrast = DLColor.pickBasedOnBrightness(color, LIGHT_FONT_COLOR, DARK_FONT_COLOR, 0.5f);
        return new JRELedLayout.Service(name, color.getAsARGB(), contrast.getAsARGB());
    }
}
