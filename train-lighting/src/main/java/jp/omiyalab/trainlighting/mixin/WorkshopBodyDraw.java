package jp.omiyalab.trainlighting.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import jp.omiyalab.trainlighting.BodyDraw;
import jp.omiyalab.trainlighting.BodyMeshPass;
import jp.omiyalab.trainlighting.vehicle.SurfaceClient;
import org.lwjgl.opengl.GL30;
import org.lwjgl.system.MemoryStack;
import moe.plushie.armourers_workshop.api.client.IMeshData;
import moe.plushie.armourers_workshop.core.client.other.ConcurrentRenderingPipeline;
import moe.plushie.armourers_workshop.core.client.shader.ShaderVertexObject;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(value=ConcurrentRenderingPipeline.class,remap=false)
abstract class WorkshopBodyDraw {
    @org.spongepowered.asm.mixin.injection.ModifyArg(method="drawObject", index=0,
            at=@org.spongepowered.asm.mixin.injection.At(value="INVOKE",target="Lmoe/plushie/armourers_workshop/compat/client/platform/AbstractRenderDevice;setMatrixFlags(I)V"))
    private int omiya$cabinLight(int flags) {
        return BodyDraw.cabinLit() ? flags | 0x100000 : flags;
    }

    @WrapMethod(method="drawObject")
    private void drawBody(ShaderVertexObject object,IMeshData mesh,Operation<Void> draw) {
        int saved=BodyDraw.overrideDraw(object instanceof BodyMeshPass pass ? pass.omiya$drawOwner() : 0);
        long previous=BodyDraw.weather(object instanceof BodyMeshPass pass ? pass.omiya$weather() : 0);
        try {
            if (object.isTranslucent() && BodyDraw.cabinLit() && SurfaceClient.isRevelation() && !window(object)) {
                // REV blends albedo but replaces the integer material attachment.
                // Keep the cabin radiance behind the pane while drawing glass tint and reflection.
                try (var stack=MemoryStack.stackPush()) {
                    var mask=stack.malloc(4);
                    GL30.glGetBooleani_v(GL30.GL_COLOR_WRITEMASK,1,mask);
                    GL30.glColorMaski(1,false,false,false,false);
                    try { draw.call(object,mesh); }
                    finally {
                        GL30.glColorMaski(1,mask.get(0)!=0,mask.get(1)!=0,mask.get(2)!=0,mask.get(3)!=0);
                    }
                }
            } else draw.call(object,mesh);
        }
        finally {
            BodyDraw.weather(previous);
            BodyDraw.overrideDraw(saved);
        }
    }

    private static boolean window(ShaderVertexObject object) {
        var texture=moe.plushie.armourers_workshop.core.client.texture.SmartTexture.of(object.type());
        return texture!=null && texture.isGlazing(object.type());
    }
}
