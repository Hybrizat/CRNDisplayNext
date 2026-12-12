package com.hybrizat.crndisplaynext.display.ber;

import com.hybrizat.crndisplaynext.compat.TrainDisplayData;
import com.hybrizat.crndisplaynext.display.EJRESideMode;
import com.hybrizat.crndisplaynext.display.settings.JRESideSettings;
import de.mrjulsen.crn.client.lang.CustomLanguage;
import de.mrjulsen.mcdragonlib.util.DLColor;

/** E233-style side destination indicator, with a second line for the next stop. */
public class BERJRESide extends AbstractJRETrainLedRenderer<JRESideSettings> {
    @Override
    protected int maxWidth() {
        return 128;
    }

    @Override
    protected Sign sign(TrainDisplayData train, JRESideSettings settings) {
        var data = train.getTrainData();
        EJRESideMode mode = settings.getSideMode();
        boolean hasCategory = !data.getCategoryName().isBlank();
        boolean hasLine = !data.getLineName().isBlank();
        boolean useLine = hasLine && (mode == EJRESideMode.LINE || !hasCategory);
        String name = useLine ? data.getLineName() : data.getCategoryName();
        DLColor color = useLine ? data.getLineColor() : data.getCategoryColor();
        var service = service(name, settings.showLineColor() ? color : DLColor.TRANSPARENT, settings.getFontColor());
        if (mode == EJRESideMode.LINE) return new Sign(service, "", "");

        String next = mode == EJRESideMode.NEXT_STOP
            ? train.getNextStop().map(stop -> stop.getRealTimeStation().displayName()).orElse("") : "";
        if (!next.isBlank()) {
            next = CustomLanguage.translate("gui.crndisplaynext.jre.next_stop_prefix").getString() + next;
        }
        return new Sign(service, destination(train), next);
    }
}