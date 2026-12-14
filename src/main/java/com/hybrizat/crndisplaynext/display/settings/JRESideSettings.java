package com.hybrizat.crndisplaynext.display.settings;

import com.hybrizat.crndisplaynext.display.EJRESideMode;
import net.minecraft.nbt.CompoundTag;

public class JRESideSettings extends JRETrainSignSettings {
    public JRESideSettings() { super(true); }

    public EJRESideMode getSideMode() {
        if (main == Main.LINE_ONLY) return EJRESideMode.LINE;
        return next == Next.OFF ? EJRESideMode.DEST : EJRESideMode.NEXT_STOP;
    }

    public void setSideMode(EJRESideMode mode) {
        main = mode == EJRESideMode.LINE ? Main.LINE_ONLY : Main.DESTINATION;
        next = mode == EJRESideMode.NEXT_STOP ? Next.ALWAYS : Next.OFF;
    }

    @Override
    public void deserializeNbt(CompoundTag nbt) {
        super.deserializeNbt(nbt);
        if (!nbt.contains("JRESide_Main")) setSideMode(EJRESideMode.getById(nbt.getByte("JRESide_Mode")));
    }
}
