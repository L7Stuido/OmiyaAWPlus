package jp.omiyalab.trainlighting.mixin;

import jp.omiyalab.trainlighting.LocalLights;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Pseudo
@Mixin(targets="com.simibubi.create.foundation.virtualWorld.VirtualRenderWorld", remap=false)
abstract class OpticalCreateChanges {
    @Inject(method="setBlock", at=@At("RETURN"))
    private void omiya$changed(BlockPos pos, BlockState state, int flags, int recursion, CallbackInfoReturnable<Boolean> result) {
        if (result.getReturnValueZ()) LocalLights.opticalBlockChanged((BlockGetter)(Object)this,pos);
    }
}
