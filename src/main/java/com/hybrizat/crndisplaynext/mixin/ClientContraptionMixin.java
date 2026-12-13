package com.hybrizat.crndisplaynext.mixin;

import com.hybrizat.crndisplaynext.display.VisContraptionLayout;
import com.simibubi.create.content.contraptions.Contraption;
import com.simibubi.create.content.contraptions.render.ClientContraption;
import com.simibubi.create.content.trains.entity.CarriageContraption;
import com.simibubi.create.foundation.virtualWorld.VirtualRenderWorld;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;

@Mixin(value = ClientContraption.class, remap = false)
abstract class ClientContraptionMixin {
    @Shadow @Final private Contraption contraption;
    @Shadow @Final public List<BlockEntity> renderedBlockEntityView;
    @Shadow public abstract VirtualRenderWorld getRenderLevel();

    @Inject(method = "setupRenderLevelAndRenderedBlockEntities", at = @At("TAIL"))
    private void crndisplaynext$initializeVisLayout(CallbackInfo ci) {
        if (contraption instanceof CarriageContraption) {
            // The virtual world now contains all neighboring panels and has yet to render.
            VisContraptionLayout.initialize(getRenderLevel(), renderedBlockEntityView);
        }
    }
}
