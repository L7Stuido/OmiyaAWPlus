package jp.omiyalab.trainlighting.mixin;

import jp.omiyalab.trainlighting.BodyDraw;
import net.irisshaders.iris.gl.state.FogMode;
import net.irisshaders.iris.gl.uniform.DynamicUniformHolder;
import net.irisshaders.iris.uniforms.CommonUniforms;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value=CommonUniforms.class,remap=false)
abstract class BodyDrawUniform {
    @Inject(method="addDynamicUniforms",at=@At("RETURN"))
    private static void register(DynamicUniformHolder uniforms,FogMode fog,CallbackInfo ci) {
        BodyDraw.register(uniforms);
    }
}
