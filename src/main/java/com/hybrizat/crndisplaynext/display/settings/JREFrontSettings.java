package com.hybrizat.crndisplaynext.display.settings;

import com.hybrizat.crndisplaynext.display.EJREFrontBContent;
import net.minecraft.nbt.CompoundTag;

public class JREFrontSettings extends JRETrainSignSettings {
    public JREFrontSettings() { super(false); }

    public EJREFrontBContent getBContent() {
        return main == Main.LINE ? EJREFrontBContent.LINE_NAME : EJREFrontBContent.DESTINATION;
    }

    public void setBContent(EJREFrontBContent content) {
        main = content == EJREFrontBContent.LINE_NAME ? Main.LINE : Main.DESTINATION;
    }

    @Override
    public void deserializeNbt(CompoundTag nbt) {
        super.deserializeNbt(nbt);
        if (!nbt.contains("JREFront_Main")) setBContent(EJREFrontBContent.getById(nbt.getByte("JREFront_BContent")));
    }
}
