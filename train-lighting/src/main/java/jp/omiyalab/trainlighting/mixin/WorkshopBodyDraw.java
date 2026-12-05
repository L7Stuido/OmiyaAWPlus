package jp.omiyalab.trainlighting.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import jp.omiyalab.trainlighting.BodyDraw;
import jp.omiyalab.trainlighting.BodyMeshPass;
import moe.plushie.armourers_workshop.api.client.IMeshData;
import moe.plushie.armourers_workshop.core.client.other.ConcurrentRenderingPipeline;
import moe.plushie.armourers_workshop.core.client.shader.ShaderVertexObject;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(value=ConcurrentRenderingPipeline.class,remap=false)
abstract class WorkshopBodyDraw {
    @WrapMethod(method="drawObject")
    private void drawBody(ShaderVertexObject object,IMeshData mesh,Operation<Void> draw) {
        int saved=BodyDraw.overrideDraw(object instanceof BodyMeshPass pass ? pass.omiya$drawOwner() : 0);
        try { draw.call(object,mesh); }
        finally { BodyDraw.overrideDraw(saved); }
    }
}
