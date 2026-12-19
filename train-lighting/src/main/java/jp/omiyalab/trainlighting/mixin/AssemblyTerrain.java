package jp.omiyalab.trainlighting.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.ryanhcode.sable.api.physics.callback.BlockSubLevelCollisionCallback;
import jp.omiyalab.trainlighting.assembly.AssemblyClearance;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

@Pseudo
@Mixin(targets="dev.ryanhcode.sable.api.block.BlockWithSubLevelCollisionCallback",remap=false)
public interface AssemblyTerrain {
    @ModifyReturnValue(method="sable$getCallback(Lnet/minecraft/world/level/block/state/BlockState;)Ldev/ryanhcode/sable/api/physics/callback/BlockSubLevelCollisionCallback;",at=@At("RETURN"))
    private static BlockSubLevelCollisionCallback omiya$clearance(BlockSubLevelCollisionCallback callback, BlockState state) {
        return AssemblyClearance.eligible(state)?AssemblyClearance.wrap(callback):callback;
    }
}
