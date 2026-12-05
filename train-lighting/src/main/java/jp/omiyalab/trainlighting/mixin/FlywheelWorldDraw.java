package jp.omiyalab.trainlighting.mixin;

import dev.engine_room.flywheel.backend.engine.embed.GlobalEnvironment;
import dev.engine_room.flywheel.backend.gl.shader.GlProgram;
import jp.omiyalab.trainlighting.BodyDraw;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value=GlobalEnvironment.class,remap=false)
abstract class FlywheelWorldDraw {
    @Inject(method="setupDraw",at=@At("RETURN"))
    private void worldDraw(GlProgram program,CallbackInfo ci) {
        if (BodyDraw.active()) program.setInt("omiyaBodyDraw",0);
    }
}
