package com.hybrizat.crndisplaynext.display.ber;

import com.hybrizat.crndisplaynext.compat.TrainDisplayData;
import com.hybrizat.crndisplaynext.display.EJREFrontBContent;
import com.hybrizat.crndisplaynext.display.settings.JREFrontSettings;
import de.mrjulsen.mcdragonlib.util.DLColor;

/** E233-style front destination indicator. */
public class BERJREFront extends AbstractJRETrainLedRenderer<JREFrontSettings> {
    @Override
    protected int maxWidth() {
        return 160;
    }

    @Override
    protected Sign sign(TrainDisplayData train, JREFrontSettings settings) {
        var data = train.getTrainData();
        boolean hasCategory = !data.getCategoryName().isBlank();
        String name = hasCategory ? data.getCategoryName() : data.getLineName();
        DLColor color = hasCategory ? data.getCategoryColor() : data.getLineColor();
        boolean showLine = settings.getBContent() == EJREFrontBContent.LINE_NAME;
        String right = showLine ? data.getLineName() : destination(train);
        if (showLine && right.equals(name)) right = "";
        return new Sign(service(name, settings.showLineColor() ? color : DLColor.TRANSPARENT,
            settings.getFontColor()), right, "");
    }
}
