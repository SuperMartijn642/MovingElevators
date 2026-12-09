package com.supermartijn642.movingelevators.mixin;

import com.supermartijn642.movingelevators.blocks.ControllerBlockEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ServerLevelAccessor;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(StructureTemplate.class)
public class StructureTemplateMixin {

    @Inject(
        method = "placeInWorld",
        at = @At("HEAD")
    )
    private void placeInWorldHead(ServerLevelAccessor level, BlockPos offset, BlockPos pos, StructurePlaceSettings settings, RandomSource random, int flags, CallbackInfoReturnable<Boolean> ci){
        ControllerBlockEntity.setStructureMirror(settings.getMirror());
    }

    @Inject(
        method = "placeInWorld",
        at = @At("RETURN")
    )
    private void placeInWorldReturn(CallbackInfoReturnable<Boolean> ci){
        ControllerBlockEntity.setStructureMirror(null);
    }
}
