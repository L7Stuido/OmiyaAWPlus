package jp.omiyalab.omiyadoors.compat.sable.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import jp.omiyalab.omiyadoors.block.ConfigurableDoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

@Mixin(targets = "dev.ryanhcode.sable.api.physics.mass.MassTracker", remap = false)
abstract class DoorMassTrackerMixin {
    // Both passes of a full rebuild test collision solidity before consulting mass properties.
    @ModifyExpressionValue(method = "build", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/level/BlockGetter;getBlockState(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/block/state/BlockState;"), require = 2)
    private static BlockState omiyadoors$rebuildDoorMass(BlockState state) {
        return ConfigurableDoorBlock.massState(state);
    }

    @ModifyVariable(method = "addBlockMass", at = @At("HEAD"), argsOnly = true)
    private BlockState omiyadoors$installedCenterOfMass(BlockState state) {
        return ConfigurableDoorBlock.massState(state);
    }
}
