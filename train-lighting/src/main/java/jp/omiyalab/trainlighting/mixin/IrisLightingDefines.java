package jp.omiyalab.trainlighting.mixin;

import com.google.common.collect.ImmutableList;
import net.irisshaders.iris.gl.shader.StandardMacros;
import net.irisshaders.iris.helpers.StringPair;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = StandardMacros.class, remap = false)
abstract class IrisLightingDefines {
    @Inject(method = "createStandardEnvironmentDefines", at = @At("RETURN"), cancellable = true)
    private static void addBlockLighting(CallbackInfoReturnable<ImmutableList<StringPair>> result) {
        result.setReturnValue(ImmutableList.<StringPair>builder().addAll(result.getReturnValue())
                .add(new StringPair("OMIYA_BLOCK_LIGHTING_1", "1"))
                .add(new StringPair("OMIYA_WORLD_LIGHT_COUNT", "1"))
                .add(new StringPair("OMIYA_EXTRA_SHELLS", "1"))
                .add(new StringPair("OMIYA_SHELL_BRICKS", "1"))
                .add(new StringPair("OMIYA_FIXED_ROUND", "1")).build());
    }
}
