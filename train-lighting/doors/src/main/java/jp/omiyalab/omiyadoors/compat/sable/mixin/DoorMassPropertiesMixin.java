package jp.omiyalab.omiyadoors.compat.sable.mixin;

import jp.omiyalab.omiyadoors.block.ConfigurableDoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

@Mixin(targets = "dev.ryanhcode.sable.physics.config.block_properties.PhysicsBlockPropertyHelper", remap = false)
abstract class DoorMassPropertiesMixin {
    @ModifyVariable(method = {"getMass", "getInertia"}, at = @At("HEAD"), argsOnly = true)
    private static BlockState omiyadoors$installedDoor(BlockState state) {
        return ConfigurableDoorBlock.massState(state);
    }
}
