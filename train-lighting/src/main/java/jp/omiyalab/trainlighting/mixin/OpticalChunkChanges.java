package jp.omiyalab.trainlighting.mixin;

import jp.omiyalab.trainlighting.BlockOpticsIndex;
import jp.omiyalab.trainlighting.LocalLights;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(LevelChunk.class)
abstract class OpticalChunkChanges {
    @Inject(method = "setBlockState", at = @At("RETURN"))
    private void omiya$blockChanged(BlockPos pos, BlockState state, boolean moved, CallbackInfoReturnable<BlockState> result) {
        LevelChunk chunk = (LevelChunk) (Object) this;
        var before=result.getReturnValue();
        if (chunk.getLevel().isClientSide() && before!=null && before!=state) {
            BlockOpticsIndex.blockChanged(chunk, pos, before, state);
            LocalLights.opticalBlockChanged(chunk,pos);
        }
    }

    @Inject(method = "replaceWithPacketData", at = @At("RETURN"))
    private void omiya$packetReplaced(CallbackInfo ci) {
        BlockOpticsIndex.invalidate((LevelChunk) (Object) this);
        LocalLights.opticalChunkReplaced((LevelChunk) (Object) this);
    }
}
