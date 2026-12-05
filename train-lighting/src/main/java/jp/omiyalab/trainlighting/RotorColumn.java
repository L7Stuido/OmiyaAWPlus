package jp.omiyalab.trainlighting;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.*;
import net.irisshaders.iris.api.v0.IrisApi;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterShadersEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL14;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** A rotating beam is drawn in view-aligned slices, each tested against the scene depth. */
@EventBusSubscriber(modid="omiya_train_lighting", value=Dist.CLIENT)
public final class RotorColumn {
    private static final boolean HAS_IRIS = ModList.get().isLoaded("iris");
    private static final int SLICES = 32;
    private static final List<Beam> pending = new ArrayList<>();
    private static ShaderInstance shader;

    private record Beam(Matrix4f view, Matrix4f projection, float length, float width, float intensity, int rgb) {}

    @EventBusSubscriber(modid="omiya_train_lighting", value=Dist.CLIENT, bus=EventBusSubscriber.Bus.MOD)
    public static final class Shaders {
        @SubscribeEvent
        public static void register(RegisterShadersEvent event) throws IOException {
            var name=ResourceLocation.fromNamespaceAndPath("omiya_train_lighting","rotor_column");
            event.registerShader(new ShaderInstance(event.getResourceProvider(),name,DefaultVertexFormat.POSITION), s -> shader=s);
        }
    }

    public static boolean submit(PoseStack pose, float glow, double brightness, double angle, int rgb) {
        if (!HAS_IRIS || !IrisApi.getInstance().isShaderPackInUse()) return false;
        if (LocalLights.bodyOnlyMode() && !BodyDraw.submitting()) return false;
        if (IrisApi.getInstance().isRenderingShadowPass() || glow<=.001 || angle<=0) return true;
        if (shader==null) return false;
        float length=(float)(.75*Math.sqrt(brightness));
        float width=(float)(.065*Math.sin(Math.toRadians(angle*.5))/Math.sin(Math.toRadians(RoundLampSettings.DEFAULT_ROTOR_ANGLE*.5)));
        if (width<.00001f) return true;
        var view=new Matrix4f(RenderSystem.getModelViewMatrix()).mul(pose.last().pose()).translate(.125f,.1875f,.125f);
        pending.add(new Beam(view,new Matrix4f(RenderSystem.getProjectionMatrix()),length,width,
                (float)(glow*Math.min(2.5,Math.sqrt(brightness))),rgb));
        return true;
    }

    @SubscribeEvent
    public static void beginFrame(RenderFrameEvent.Pre event) { pending.clear(); }

    @SubscribeEvent
    public static void render(RenderLevelStageEvent event) {
        if (event.getStage()!=RenderLevelStageEvent.Stage.AFTER_LEVEL || pending.isEmpty()) return;
        boolean depth=GL11.glIsEnabled(GL11.GL_DEPTH_TEST), blend=GL11.glIsEnabled(GL11.GL_BLEND), cull=GL11.glIsEnabled(GL11.GL_CULL_FACE);
        boolean write=GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK);
        int src=GL11.glGetInteger(GL14.GL_BLEND_SRC_RGB),dst=GL11.glGetInteger(GL14.GL_BLEND_DST_RGB);
        int srcA=GL11.glGetInteger(GL14.GL_BLEND_SRC_ALPHA),dstA=GL11.glGetInteger(GL14.GL_BLEND_DST_ALPHA);
        int oldProgram=org.lwjgl.opengl.GL20.glGetInteger(org.lwjgl.opengl.GL20.GL_CURRENT_PROGRAM);
        try {
            RenderSystem.enableDepthTest(); RenderSystem.depthMask(false); RenderSystem.disableCull(); RenderSystem.enableBlend();
            RenderSystem.blendFuncSeparate(GL11.GL_SRC_ALPHA,GL11.GL_ONE,GL11.GL_ZERO,GL11.GL_ONE);
            for (var beam:pending) draw(beam);
        } finally {
            shader.clear();
            com.mojang.blaze3d.platform.GlStateManager._glUseProgram(oldProgram);
            RenderSystem.blendFuncSeparate(src,dst,srcA,dstA);
            if (!blend) RenderSystem.disableBlend();
            if (cull) RenderSystem.enableCull();
            if (!depth) RenderSystem.disableDepthTest();
            RenderSystem.depthMask(write); pending.clear();
        }
    }

    private static void draw(Beam b) {
        // Scale the unit sphere into the beam, then cover it with parallel ellipsoidal slices.
        var shape=new Matrix4f(b.view).scale(b.width,b.width,b.length);
        var normal=new Vector3f(shape.m02(),shape.m12(),shape.m22());
        if (normal.lengthSquared()<1e-16f) return;
        normal.normalize();
        var u=normal.cross(Math.abs(normal.y)<.9f ? new Vector3f(0,1,0) : new Vector3f(1,0,0), new Vector3f()).normalize();
        var v=normal.cross(u,new Vector3f());
        shader.safeGetUniform("BeamTransform").set(new Matrix4f(b.projection).mul(shape));
        // Normalize opacity against transverse thickness; cap end-on intensity at the lamp.
        float stretch=(float)Math.sqrt(normal.x*normal.x+normal.y*normal.y+
                normal.z*normal.z*b.length*b.length/(b.width*b.width));
        shader.safeGetUniform("Strength").set(b.intensity*Math.min(stretch,2.5f)*2f/SLICES);
        shader.safeGetUniform("BeamColor").set(((b.rgb>>16)&255)/255f,((b.rgb>>8)&255)/255f,(b.rgb&255)/255f);
        shader.apply();
        var out=Tesselator.getInstance().begin(VertexFormat.Mode.QUADS,DefaultVertexFormat.POSITION);
        for (int i=0;i<SLICES;i++) {
            float z=(2f*i+1)/SLICES-1;
            float r=(float)Math.sqrt(1-z*z);
            for (int j=0;j<4;j++) {
                float x=(j==0 || j==3) ? -r : r, y=j<2 ? -r : r;
                out.addVertex(normal.x*z+u.x*x+v.x*y,normal.y*z+u.y*x+v.y*y,normal.z*z+u.z*x+v.z*y);
            }
        }
        BufferUploader.draw(out.buildOrThrow());
    }
}
