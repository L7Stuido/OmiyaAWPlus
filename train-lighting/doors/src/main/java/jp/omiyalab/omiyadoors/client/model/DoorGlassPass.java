package jp.omiyalab.omiyadoors.client.model;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexFormat;
import jp.omiyalab.omiyadoors.OmiyaDoors;
import jp.omiyalab.omiyadoors.client.lighting.DoorLighting.Face;
import jp.omiyalab.omiyadoors.client.lighting.DoorLighting.Material;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Keep the block entity's animated pose, then composite its windows alongside translucent terrain. */
@EventBusSubscriber(modid = OmiyaDoors.MOD_ID, value = Dist.CLIENT)
public final class DoorGlassPass {
    private record Surface(Face face, PoseStack.Pose pose, int light, float depth) {}

    private static final Comparator<Surface> BACK_TO_FRONT = Comparator.comparingDouble(Surface::depth).reversed();
    private static final List<Surface> surfaces = new ArrayList<>();
    private static final Vector3f center = new Vector3f();
    private static final Map<ResourceLocation, RenderType> culled = new HashMap<>(), doubleSided = new HashMap<>();
    private static final Set<ResourceLocation> filtered = new HashSet<>();
    private static final boolean IRIS = ModList.get().isLoaded("iris");
    private static ByteBufferBuilder scratch;
    private static VertexBuffer vertices;
    private static final boolean TRACE = Boolean.getBoolean("omiya.lightTrace");
    private static final Set<Integer> traced = new HashSet<>();
    private static boolean manual;

    public static boolean isWorldPass(Level level) {
        return level != null && level == Minecraft.getInstance().level &&
            !(IRIS && net.irisshaders.iris.api.v0.IrisApi.getInstance().isRenderingShadowPass());
    }

    static void submit(Face f, PoseStack.Pose pose, int light) {
        // Imported triangles repeat the last vertex. Their true centroid gives the ordering of thin stacked panes.
        boolean triangle = f.c() == f.d();
        center.set(f.a().x() + f.b().x() + f.c().x(), f.a().y() + f.b().y() + f.c().y(), f.a().z() + f.b().z() + f.c().z());
        if (!triangle) center.add(f.d().x(), f.d().y(), f.d().z());
        pose.pose().transformPosition(center.div(triangle ? 3f : 4f));
        float depth = center.dot(Minecraft.getInstance().gameRenderer.getMainCamera().getLookVector());
        if (f.material().color().getPath().startsWith("textures/imported/glazing/") ||
                (!surfaces.isEmpty() && !sameState(surfaces.getFirst().face.material(), f.material()))) manual=true;
        surfaces.add(new Surface(f, pose, light, depth));
    }

    private static boolean sameState(Material a, Material b) {
        return a == b || (a.doubleSided() == b.doubleSided() && a.color().equals(b.color()));
    }

    private static RenderType type(Material material) {
        var types = material.doubleSided() ? doubleSided : culled;
        return types.computeIfAbsent(material.color(), id -> GlassType.create(id, material.doubleSided()));
    }

    @SubscribeEvent
    public static void render(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS || surfaces.isEmpty()
            || (IRIS && net.irisshaders.iris.api.v0.IrisApi.getInstance().isRenderingShadowPass())) return;
        try {
            surfaces.sort(BACK_TO_FRONT);
            if (scratch == null) scratch = new ByteBufferBuilder(RenderType.SMALL_BUFFER_SIZE);
            var builder = new BufferBuilder(scratch, VertexFormat.Mode.QUADS, DefaultVertexFormat.BLOCK);
            for (var surface : surfaces) {
                BbModelDefinition.drawFace(builder, surface.pose, surface.face, surface.light, OverlayTexture.NO_OVERLAY);
            }
            if (manual) drawMaterialRuns(builder);
            else type(surfaces.getFirst().face.material()).draw(builder.buildOrThrow());
        } finally {
            clearQueue();
        }
    }

    // One upload, in the original blend order. Iris can extend the vertex format and
    // change PBR samplers and blend targets on each apply, so keep its ordinary shader binding.
    private static void drawMaterialRuns(BufferBuilder builder) {
        if (vertices == null) vertices = new VertexBuffer(VertexBuffer.Usage.DYNAMIC);
        vertices.bind();
        try {
            vertices.upload(builder.buildOrThrow());
            Material first = surfaces.getFirst().face.material();
            var state = type(first);
            state.setupRenderState();
            try {
                drawRanges(first, RenderSystem.getShader(), RenderSystem.getSequentialBuffer(VertexFormat.Mode.QUADS).type());
            } finally {
                state.clearRenderState();
            }
        } finally {
            VertexBuffer.unbind();
        }
    }

    private static void drawRanges(Material first, ShaderInstance shader, VertexFormat.IndexType indices) {
        boolean initialCull = !first.doubleSided();
        boolean useCull = initialCull;
        ResourceLocation texture = first.color();
        filtered.add(texture); // The first RenderType already established nearest filtering.
        shader.setDefaultUniforms(VertexFormat.Mode.QUADS, RenderSystem.getModelViewMatrix(),
            RenderSystem.getProjectionMatrix(), Minecraft.getInstance().getWindow());
        try {
            for (int start = 0; start < surfaces.size();) {
                Material material = surfaces.get(start).face.material();
                int end = start + 1;
                while (end < surfaces.size() && sameState(material, surfaces.get(end).face.material())) end++;

                boolean nextCull = !material.doubleSided();
                if (nextCull != useCull) {
                    if (nextCull) RenderSystem.enableCull();
                    else RenderSystem.disableCull();
                    useCull = nextCull;
                }
                if (!texture.equals(material.color())) {
                    texture = material.color();
                    if (filtered.add(texture)) Minecraft.getInstance().getTextureManager().getTexture(texture).setFilter(false, false);
                    RenderSystem.setShaderTexture(0, texture);
                    shader.setSampler("Sampler0", RenderSystem.getShaderTexture(0));
                }
                shader.apply();
                drawSurfaceRun(texture, indices, start, end);
                start = end;
            }
        } finally {
            shader.clear();
            filtered.clear();
            if (initialCull != useCull) {
                if (initialCull) RenderSystem.enableCull();
                else RenderSystem.disableCull();
            }
        }
    }

    private static void drawSurfaceRun(ResourceLocation texture, VertexFormat.IndexType indices, int start, int end) {
        int program = org.lwjgl.opengl.GL11.glGetInteger(org.lwjgl.opengl.GL20.GL_CURRENT_PROGRAM);
        boolean glazing = texture.getPath().startsWith("textures/imported/glazing/");
        int flag = glazing && program != 0 ? org.lwjgl.opengl.GL20.glGetUniformLocation(program,"omiyaDoorGlass") : -1;
        int old = flag < 0 ? 0 : org.lwjgl.opengl.GL20.glGetUniformi(program, flag);
        int layer = flag < 0 ? -1 : org.lwjgl.opengl.GL30.glGetFragDataLocation(program,"awWindowLayer");
        if (TRACE && glazing && traced.add(program))
            System.out.println("[omiya.door] glazing program="+program+" flag="+flag+" layer="+layer);
        try (var stack = org.lwjgl.system.MemoryStack.stackPush()) {
            var masks = stack.malloc(4 * Math.max(0,layer));
            boolean depth = org.lwjgl.opengl.GL11.glGetBoolean(org.lwjgl.opengl.GL11.GL_DEPTH_WRITEMASK);
            try {
                if (flag >= 0) org.lwjgl.opengl.GL20.glUniform1i(flag,1);
                if (layer >= 0) {
                    org.lwjgl.opengl.GL11.glDepthMask(false);
                    for (int i=0;i<layer;i++) {
                        masks.position(4*i);
                        org.lwjgl.opengl.GL30.glGetBooleani_v(org.lwjgl.opengl.GL11.GL_COLOR_WRITEMASK,i,masks);
                        org.lwjgl.opengl.GL30.glColorMaski(i,false,false,false,false);
                    }
                }
                GlStateManager._drawElements(VertexFormat.Mode.QUADS.asGLMode, (end-start)*6,indices.asGLType,(long)start*6*indices.bytes);
            } finally {
                if (layer >= 0) {
                    org.lwjgl.opengl.GL11.glDepthMask(depth);
                    for (int i=0;i<layer;i++)
                        org.lwjgl.opengl.GL30.glColorMaski(i,masks.get(4*i)!=0,masks.get(4*i+1)!=0,masks.get(4*i+2)!=0,masks.get(4*i+3)!=0);
                }
                if (flag >= 0) org.lwjgl.opengl.GL20.glUniform1i(flag,old);
            }
        }
    }

    @SubscribeEvent
    public static void unload(LevelEvent.Unload event) {
        if (!(event.getLevel() instanceof net.minecraft.client.multiplayer.ClientLevel)) return;
        clearQueue();
        if (vertices != null) {
            vertices.close();
            vertices = null;
        }
        if (scratch != null) {
            scratch.close();
            scratch = null;
        }
    }

    @SubscribeEvent
    public static void endFrame(RenderFrameEvent.Post event) {
        clearQueue();
    }

    private static void clearQueue() {
        surfaces.clear();
        manual=false;
    }

    static void release(ResourceLocation id) {
        culled.remove(id);
        doubleSided.remove(id);
    }

    private static final class GlassType extends RenderStateShard {
        private GlassType() { super("omiyadoors_glass", () -> {}, () -> {}); }

        static RenderType create(ResourceLocation texture, boolean twoSided) {
            var state = RenderType.CompositeState.builder()
                .setShaderState(RENDERTYPE_TRANSLUCENT_SHADER)
                .setTextureState(new TextureStateShard(texture, false, false))
                .setTransparencyState(TRANSLUCENT_TRANSPARENCY)
                .setCullState(twoSided ? NO_CULL : CULL)
                .setLightmapState(LIGHTMAP)
                .setOutputState(TRANSLUCENT_TARGET)
                .createCompositeState(false);
            return RenderType.create("omiyadoors_glass", DefaultVertexFormat.BLOCK, VertexFormat.Mode.QUADS,
                RenderType.SMALL_BUFFER_SIZE, false, false, state);
        }
    }
}

