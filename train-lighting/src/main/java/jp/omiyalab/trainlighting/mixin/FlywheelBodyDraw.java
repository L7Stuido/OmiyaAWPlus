package jp.omiyalab.trainlighting.mixin;

import dev.engine_room.flywheel.api.visualization.VisualEmbedding;
import dev.engine_room.flywheel.backend.engine.embed.EmbeddedEnvironment;
import dev.engine_room.flywheel.backend.gl.shader.GlProgram;
import jp.omiyalab.trainlighting.BodyDraw;
import jp.omiyalab.trainlighting.BodyEmbedding;
import net.minecraft.core.Vec3i;
import java.util.UUID;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value=EmbeddedEnvironment.class,remap=false)
abstract class FlywheelBodyDraw implements BodyEmbedding {
    @Unique private UUID omiya$body;
    public void omiya$markBody(UUID uuid) { omiya$body=uuid; }

    @Inject(method="createEmbedding",at=@At("RETURN"))
    private void inherit(Vec3i origin,CallbackInfoReturnable<VisualEmbedding> result) {
        if (omiya$body!=null && result.getReturnValue() instanceof BodyEmbedding child) child.omiya$markBody(omiya$body);
    }

    @Inject(method="setupDraw",at=@At("RETURN"))
    private void bodyDraw(GlProgram program,CallbackInfo ci) {
        // IrisFlw instancing binds one program and one environment per draw, including mixed batches.
        if (BodyDraw.active()) program.setInt("omiyaBodyDraw",BodyDraw.owner(omiya$body));
    }
}
