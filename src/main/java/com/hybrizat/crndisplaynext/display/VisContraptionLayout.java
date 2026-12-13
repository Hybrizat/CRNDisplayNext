package com.hybrizat.crndisplaynext.display;

import de.mrjulsen.crn.block.IBlockGetter;
import de.mrjulsen.crn.block.blockentity.AdvancedDisplayBlockEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

public final class VisContraptionLayout {
    private VisContraptionLayout() {}

    public static void initialize(BlockAndTintGetter renderLevel, Iterable<BlockEntity> blockEntities) {
        var getter = new IBlockGetter.WorldBlockGetter(renderLevel) {
            @Override
            public BlockEntity getBlockEntity(BlockPos pos) {
                // The CRN width scan checks the block state, so expose only VIS
                // panels to avoid merging a nearby display of a different type.
                return visPanel(super.getBlockEntity(pos));
            }

            @Override
            public BlockState getBlockState(BlockPos pos) {
                return getBlockEntity(pos) == null ? null : super.getBlockState(pos);
            }
        };
        for (BlockEntity blockEntity : blockEntities) {
            AdvancedDisplayBlockEntity panel = visPanel(blockEntity);
            if (panel != null) panel.updateControllerStatus2(getter);
        }
    }

    private static AdvancedDisplayBlockEntity visPanel(BlockEntity blockEntity) {
        return blockEntity instanceof AdvancedDisplayBlockEntity panel
            && panel.getDisplayType().equals(ModDisplayTypesExt.JRE_VIS) ? panel : null;
    }
}
