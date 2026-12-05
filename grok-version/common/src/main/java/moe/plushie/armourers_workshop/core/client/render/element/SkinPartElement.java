package moe.plushie.armourers_workshop.core.client.render.element;

import moe.plushie.armourers_workshop.api.client.IGraphicsContext;
import moe.plushie.armourers_workshop.api.client.IGraphicsElement;
import moe.plushie.armourers_workshop.api.client.IGraphicsRenderable;
import moe.plushie.armourers_workshop.api.client.IRenderAttachment;
import moe.plushie.armourers_workshop.api.client.IRenderType;
import moe.plushie.armourers_workshop.api.client.IVertexConsumer;
import moe.plushie.armourers_workshop.api.core.math.IPoseStack;
import moe.plushie.armourers_workshop.core.client.bake.BakedSkin;
import moe.plushie.armourers_workshop.core.client.bake.BakedSkinPart;
import moe.plushie.armourers_workshop.compat.client.platform.opnegl.AbstractGLComputeTransform;
import moe.plushie.armourers_workshop.core.client.other.ConcurrentBufferCompiler;
import moe.plushie.armourers_workshop.core.client.other.ConcurrentRenderingContext;
import moe.plushie.armourers_workshop.core.client.other.ConcurrentRenderingPipeline;
import moe.plushie.armourers_workshop.core.client.other.FloatModelProbe;
import moe.plushie.armourers_workshop.core.client.other.RenderTrace;
import moe.plushie.armourers_workshop.core.client.other.SceneBufferBuilder;
import moe.plushie.armourers_workshop.core.client.other.SceneGraphicsContext;
import moe.plushie.armourers_workshop.core.client.shader.ShaderVertexGroup;
import moe.plushie.armourers_workshop.core.client.texture.SmartTexture;
import moe.plushie.armourers_workshop.core.math.OpenPoseStack;
import moe.plushie.armourers_workshop.core.skin.geometry.SkinGeometryTypes;
import moe.plushie.armourers_workshop.core.skin.texture.SkinPaintScheme;
import moe.plushie.armourers_workshop.core.utils.ObjectPool;
import moe.plushie.armourers_workshop.core.utils.Objects;
import moe.plushie.armourers_workshop.core.utils.ReferenceCounted;
import moe.plushie.armourers_workshop.init.ModDebugger;
import moe.plushie.armourers_workshop.init.ModLog;
import moe.plushie.armourers_workshop.utils.RenderSystem;

import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Optional;
import java.util.function.BiConsumer;

@SuppressWarnings("unsed")
public class SkinPartElement implements IGraphicsElement {

    private static final ObjectPool<SkinPartElement> POOL = ObjectPool.create(SkinPartElement::new);

    private static final ConcurrentBufferCompiler COMPILER = new ConcurrentBufferCompiler();
    private static final ConcurrentRenderingPipeline PIPELINE = new ConcurrentRenderingPipeline();
    private static final ConcurrentRenderingPipeline IMMEDIATE = new ConcurrentRenderingPipeline();
    private static final ThreadLocal<Boolean> REPLAY_COMPILED = ThreadLocal.withInitial(() -> false);
    private static final ThreadLocal<Boolean> IMMEDIATE_VBO = ThreadLocal.withInitial(() -> false);
    private static long lastCornerLogNs;

    public static void setReplayCompiled(boolean value) {
        REPLAY_COMPILED.set(value);
    }

    public static void setImmediateVBO(boolean value) {
        IMMEDIATE_VBO.set(value);
    }

    public static void flushImmediate() {
    }

    private BakedSkinPart part;
    private BakedSkin skin;
    private SkinPaintScheme scheme;

    private int lightmap;
    private int overlay;

    private int outlineColor;
    private float renderPriority;
    private boolean forceImmediateRendering;

    public static SkinPartElement newInstance(BakedSkinPart part, BakedSkin skin, SkinPaintScheme scheme, ConcurrentRenderingContext context) {
        return newInstance(part, skin, scheme, context, false);
    }

    public static SkinPartElement newInstance(BakedSkinPart part, BakedSkin skin, SkinPaintScheme scheme, ConcurrentRenderingContext context, boolean forceImmediateRendering) {
        var that = POOL.alloc();
        that.part = part;
        that.skin = skin;
        that.scheme = scheme;
        that.lightmap = context.lightmap();
        that.overlay = context.overlay();
        that.outlineColor = context.outlineColor();
        that.renderPriority = context.itemSource().renderPriority();
        that.forceImmediateRendering = forceImmediateRendering;
        return that;
    }

    public static void clearCache() {
        COMPILER.clear();
        PIPELINE.clear();
        IMMEDIATE.clear();
    }

    @Override
    public void prepare(IGraphicsContext context) {
        // This flag is propagated only through placed-block FLOAT subtrees.
        // Imported geometry needs world depth, without the bias used for skin layers.
        if (forceImmediateRendering && hasCustomGeometry(part)) {
            var collector = Collector.newInstance(COMPILER, PIPELINE);
            collector.prepare(context);
            collector.draw(part, skin, scheme, lightmap, overlay, false, outlineColor, renderPriority, true, FloatModelProbe.shouldCapture());
            if (shouldRenderOutline()) {
                collector.draw(part, skin, scheme, lightmap, overlay, true, outlineColor, renderPriority, true, false);
            }
            collector.submit(context);
            return;
        }
        if (forceImmediateRendering || IMMEDIATE_VBO.get()) {
            submitGpuImmediate(context);
            return;
        }
        if (REPLAY_COMPILED.get() || ModDebugger.withoutVBO) {
            if (REPLAY_COMPILED.get()) {
                submitReplay(context);
                return;
            }
            submitWithoutVBO(context);
            return;
        }
        if (ModDebugger.withoutAsyncVBO) {
            var tesselator = SceneGraphicsContext.tesselator();
            tesselator.ctm().last().set(context.ctm().last());
            submitWithVBO(tesselator, PIPELINE, true);
            tesselator.flush();
            return;
        }
        submitWithVBO(context, PIPELINE, true);
    }

    private static boolean hasCustomGeometry(BakedSkinPart part) {
        // BlockBenchExporter emits these kinds. Import filenames are not retained
        // in baked skins; ordinary AW voxel geometry is deliberately excluded.
        var counts = part.quads().usedCounter();
        return counts.getGeometryTotal(SkinGeometryTypes.CUBE) > 0
                || counts.getGeometryTotal(SkinGeometryTypes.CUBE_CULL) > 0
                || counts.getGeometryTotal(SkinGeometryTypes.MESH) > 0
                || counts.getGeometryTotal(SkinGeometryTypes.MESH_CULL) > 0;
    }

    private void submitWithVBO(IGraphicsContext context, ConcurrentRenderingPipeline pipeline, boolean defer) {
        var collector = Collector.newInstance(COMPILER, pipeline);
        collector.prepare(context);
        collector.draw(part, skin, scheme, lightmap, overlay, false, outlineColor, renderPriority);
        if (shouldRenderOutline()) {
            collector.draw(part, skin, scheme, lightmap, overlay, true, outlineColor, renderPriority);
        }
        if (defer) {
            collector.submit(context);
        }
    }

    private void submitGpuImmediate(IGraphicsContext context) {
        var group = COMPILER.compile(part, skin, scheme, false);
        if (group == null || group.isEmpty() || !part.isVisible() || !AbstractGLComputeTransform.isAvailable()) {
            submitWithoutVBO(context);
            return;
        }
        var any = false;
        for (var pass : group.passes()) {
            var data = pass.data();
            if (data == null || data.gpuBufferId() <= 0 || data.format().byteSize() != 36) {
                continue;
            }
            var renderType = pass.renderType();
            var smartTexture = SmartTexture.of(renderType);
            if (smartTexture != null) {
                smartTexture.retain();
            }
            var mesh = data;
            var light = lightmap;
            var ovl = overlay;
            context.draw(Lazy.create(renderType, (pose, builder) -> {
                var releaseTexture = true;
                if (smartTexture != null && builder instanceof SceneBufferBuilder builder1) {
                    builder1.addAttachment(new TextureLease(smartTexture));
                    releaseTexture = false;
                }
                try {
                    var transformed = AbstractGLComputeTransform.transform(mesh, new OpenPoseStack.Pose(pose));
                    if (transformed != null) {
                        writeTransformed(transformed, 36, mesh.vertexCount(), builder, light, ovl);
                    }
                } finally {
                    if (releaseTexture && smartTexture != null) {
                        smartTexture.release();
                    }
                }
            }));
            any = true;
        }
        if (!any) {
            submitWithoutVBO(context);
        }
    }

    private static void writeTransformed(java.nio.ByteBuffer bytes, int stride, int vertexCount, IVertexConsumer builder, int light, int overlay) {
        var src = bytes.duplicate();
        src.rewind();
        int limit = vertexCount * stride;
        if (src.remaining() < limit) {
            limit = src.remaining() / stride * stride;
        }
        for (int offset = 0; offset + 12 <= limit; offset += stride) {
            float x = src.getFloat(offset);
            float y = src.getFloat(offset + 4);
            float z = src.getFloat(offset + 8);
            int r = src.get(offset + 12) & 0xff;
            int g = src.get(offset + 13) & 0xff;
            int b = src.get(offset + 14) & 0xff;
            int a = src.get(offset + 15) & 0xff;
            float u = 0;
            float v = 0;
            if (stride >= 24) {
                u = src.getFloat(offset + 16);
                v = src.getFloat(offset + 20);
            }
            float nx = 0;
            float ny = 1;
            float nz = 0;
            if (stride >= 36) {
                nx = src.get(offset + 32) / 127.0f;
                ny = src.get(offset + 33) / 127.0f;
                nz = src.get(offset + 34) / 127.0f;
            }
            builder.vertex(x, y, z)
                    .color(r, g, b, a)
                    .uv(u, v)
                    .overlayCoords(overlay)
                    .uv2(light)
                    .normal(nx, ny, nz)
                    .endVertex();
        }
    }

    private void submitReplay(IGraphicsContext context) {
        var group = COMPILER.compile(part, skin, scheme, false);
        if (group == null || group.isEmpty() || !part.isVisible()) {
            submitWithoutVBO(context);
            return;
        }
        var any = false;
        for (var pass : group.passes()) {
            var local = pass.localBytes;
            if (local == null) {
                continue;
            }
            any = true;
            var renderType = pass.renderType();
            var smartTexture = SmartTexture.of(renderType);
            if (smartTexture != null) {
                smartTexture.retain();
            }
            var bytes = local.duplicate();
            var stride = pass.format.byteSize();
            var vertexCount = pass.vertexCount;
            var light = lightmap;
            var ovl = overlay;
            context.draw(Lazy.create(renderType, (pose, builder) -> {
                var releaseTexture = true;
                if (smartTexture != null && builder instanceof SceneBufferBuilder builder1) {
                    builder1.addAttachment(new TextureLease(smartTexture));
                    releaseTexture = false;
                }
                try {
                    replayVertices(bytes, stride, vertexCount, pose, builder, light, ovl);
                } finally {
                    if (releaseTexture && smartTexture != null) {
                        smartTexture.release();
                    }
                }
            }));
        }
        if (!any) {
            submitWithoutVBO(context);
        }
    }

    private static void replayVertices(java.nio.ByteBuffer bytes, int stride, int vertexCount, IPoseStack.Pose pose, IVertexConsumer builder, int light, int overlay) {
        var src = bytes.duplicate();
        src.rewind();
        int limit = vertexCount * stride;
        if (src.remaining() < limit) {
            limit = src.remaining() / stride * stride;
        }
        for (int offset = 0; offset + 12 <= limit; offset += stride) {
            float x = src.getFloat(offset);
            float y = src.getFloat(offset + 4);
            float z = src.getFloat(offset + 8);
            int r = src.get(offset + 12) & 0xff;
            int g = src.get(offset + 13) & 0xff;
            int b = src.get(offset + 14) & 0xff;
            int a = src.get(offset + 15) & 0xff;
            float u = 0;
            float v = 0;
            if (stride >= 24) {
                u = src.getFloat(offset + 16);
                v = src.getFloat(offset + 20);
            }
            float nx = 0;
            float ny = 1;
            float nz = 0;
            if (stride >= 36) {
                nx = src.get(offset + 32) / 127.0f;
                ny = src.get(offset + 33) / 127.0f;
                nz = src.get(offset + 34) / 127.0f;
            }
            builder.vertex(pose, x, y, z)
                    .color(r, g, b, a)
                    .uv(u, v)
                    .overlayCoords(overlay)
                    .uv2(light)
                    .normal(pose, nx, ny, nz)
                    .endVertex();
        }
    }

    private void submitWithoutVBO(IGraphicsContext context) {
        var poseStack = new OpenPoseStack();
        part.quads().forEach((renderType, quads) -> {
            var smartTexture = SmartTexture.of(renderType);
            if (smartTexture != null) {
                smartTexture.retain();
            }
            context.draw(Lazy.create(renderType, (pose, builder) -> {
                var releaseTexture = true;
                if (smartTexture != null && builder instanceof SceneBufferBuilder builder1) {
                    builder1.addAttachment(new TextureLease(smartTexture));
                    releaseTexture = false;
                }
                try {
                    quads.forEach((transform, faces) -> {
                        poseStack.last().set(pose);
                        transform.apply(poseStack);
                        faces.forEach(face -> face.render(part, scheme, lightmap, overlay, poseStack, builder));
                    });
                } finally {
                    if (releaseTexture && smartTexture != null) {
                        smartTexture.release();
                    }
                }
            }));
        });
    }

    private static class TextureLease implements IRenderAttachment {

        private SmartTexture texture;

        private TextureLease(SmartTexture texture) {
            this.texture = texture;
        }

        @Override
        public void setupRenderState() {
        }

        @Override
        public void clearRenderState() {
            if (texture != null) {
                texture.release();
                texture = null;
            }
        }
    }

    private boolean shouldRenderOutline() {
        return (outlineColor & 0xff000000) != 0;
    }

    /**
     * Lazy the contents rendering.
     */
    private interface Lazy extends IGraphicsElement, IGraphicsRenderable {

        static Lazy create(IRenderType renderType, BiConsumer<IPoseStack.Pose, IVertexConsumer> consumer) {
            return new Lazy() {

                @Override
                public void render(IPoseStack.Pose pose, IVertexConsumer builder) {
                    consumer.accept(pose, builder);
                }

                @Override
                public IRenderType renderType() {
                    return renderType;
                }
            };
        }
    }

    private static class Collector {

        private static final ObjectPool<Collector> POOL = ObjectPool.create(Collector::new);

        private ConcurrentBufferCompiler compiler;
        private ConcurrentRenderingPipeline pipeline;
        private IGraphicsContext sourceContext;

        private final OpenPoseStack.Pose pose = new OpenPoseStack.Pose();
        private final HashSet<IRenderType> usingTypes = new HashSet<>();

        public static Collector newInstance(ConcurrentBufferCompiler compiler, ConcurrentRenderingPipeline pipeline) {
            var collector = POOL.alloc();
            collector.compiler = compiler;
            collector.pipeline = pipeline;
            return collector;
        }

        public void prepare(IGraphicsContext context) {
            sourceContext = context;
            var src = context.ctm().last();
            pose.setProperties(src.properties());
            pose.pose().set(src.pose());
            pose.normal().set(src.normal());
            logCornerProbe(src, pose);
            usingTypes.clear();
        }

        public void draw(BakedSkinPart part, BakedSkin skin, SkinPaintScheme scheme, int lightmap, int overlay, boolean isOutline, int outlineColor, float renderPriority) {
            draw(part, skin, scheme, lightmap, overlay, isOutline, outlineColor, renderPriority, false, false);
        }

        public void draw(BakedSkinPart part, BakedSkin skin, SkinPaintScheme scheme, int lightmap, int overlay, boolean isOutline, int outlineColor, float renderPriority, boolean noDepthBias, boolean probe) {
            // we need to compile the skin part, but not render when part invisible.
            var group = compiler.compile(part, skin, scheme, isOutline);
            if (group == null || group.isEmpty() || !part.isVisible()) {
                return;
            }
            if (probe) {
                FloatModelProbe.inventory(part, skin, group);
            }
            ConcurrentBufferCompiler.Pass probePass = null;
            if (probe) {
                for (var candidate : group.passes()) {
                    if (!candidate.isOutline() && candidate.format.byteSize() == 36
                            && (probePass == null || candidate.vertexCount > probePass.vertexCount)) {
                        probePass = candidate;
                    }
                }
            }
            // append all task into pipeline.
            for (var pass : group.passes()) {
                // skip outline task, when not enable.
                if ((outlineColor & 0xff000000) == 0 && pass.isOutline()) {
                    continue;
                }
                var sample = pass == probePass ? FloatModelProbe.capture(part, skin, scheme, pass, pose, lightmap, overlay) : null;
                if (sample != null) {
                    sourceContext.draw(FloatModelProbe.reference(sample, pass.renderType()));
                }
                pipeline.submit(pass, lightmap, overlay, outlineColor, renderPriority, pose, sample, noDepthBias);
                usingTypes.add(pass.renderType());
            }
        }

        private static void logCornerProbe(IPoseStack.Pose src, OpenPoseStack.Pose copied) {
            if (!RenderTrace.enabled()) {
                return;
            }
            long now = System.nanoTime();
            if (now - lastCornerLogNs < 200_000_000L) {
                return;
            }
            lastCornerLogNs = now;
            var srcOrigin = new float[]{0, 0, 0, 1};
            var srcArm = new float[]{16, 0, 0, 1};
            src.pose().multiply(srcOrigin);
            src.pose().multiply(srcArm);
            var copyOrigin = new float[]{0, 0, 0, 1};
            var copyArm = new float[]{16, 0, 0, 1};
            copied.pose().multiply(copyOrigin);
            copied.pose().multiply(copyArm);
            ModLog.info("[aw.corner] src0=({}, {}, {}) copy0=({}, {}, {}) d0=({}, {}, {}) src16=({}, {}, {}) copy16=({}, {}, {}) d16=({}, {}, {})",
                    srcOrigin[0], srcOrigin[1], srcOrigin[2],
                    copyOrigin[0], copyOrigin[1], copyOrigin[2],
                    copyOrigin[0] - srcOrigin[0], copyOrigin[1] - srcOrigin[1], copyOrigin[2] - srcOrigin[2],
                    srcArm[0], srcArm[1], srcArm[2],
                    copyArm[0], copyArm[1], copyArm[2],
                    copyArm[0] - srcArm[0], copyArm[1] - srcArm[1], copyArm[2] - srcArm[2]);
        }

        public void submit(IGraphicsContext context) {
            // submit into context.
            for (var renderType : usingTypes) {
                context.draw(Channel.newInstance(renderType, pipeline));
            }
        }
    }

    private static class Channel implements IGraphicsElement, IGraphicsRenderable, ConcurrentRenderingPipeline.GlassChannel {

        private static final IdentityHashMap<ConcurrentRenderingPipeline, IdentityHashMap<IRenderType, Channel>> CHANNELS = new IdentityHashMap<>();

        private final IRenderType renderType;
        private final ConcurrentRenderingPipeline pipeline;

        private Object lastContext;

        protected Channel(IRenderType renderType, ConcurrentRenderingPipeline pipeline) {
            this.pipeline = pipeline;
            this.renderType = renderType;
        }

        public static Channel newInstance(IRenderType renderType, ConcurrentRenderingPipeline pipeline) {
            var channels = CHANNELS.computeIfAbsent(pipeline, key -> new IdentityHashMap<>());
            var channel = channels.get(renderType);
            if (channel != null) {
                return channel;
            }
            channel = new Channel(renderType, pipeline);
            channels.put(renderType, channel);
            return channel;
        }

        @Override
        public void setupRenderState() {
            pipeline.beginTransaction();
            RenderTrace.channelSetup(renderType, pipeline);

            // we let the vanilla's rendering system normal call rendering once,
            // and then insert our the rendering content in end stage.
            RenderSystem.setDrawElementsCallback(() -> {
                RenderTrace.channelCallback(renderType, pipeline);
                // allow the next render task.
                reset();
                // flush the pipeline pass of the render type.
                pipeline.flush(renderType);
            });
        }

        @Override
        public void clearRenderState() {
            RenderTrace.channelClear(renderType, pipeline);
            // the draw callback is completed, clear it.
            RenderSystem.setDrawElementsCallback(null);

            // end a render transaction of the device.
            pipeline.endTransaction();
        }

        @Override
        public void collectGlass(ConcurrentRenderingPipeline.GlassBatch batch) {
            pipeline.collectGlass(renderType, batch);
        }

        public void reset() {
            lastContext = null;
        }

        @Override
        public boolean shouldRender(IGraphicsContext context) {
            if (lastContext != context) {
                lastContext = context;
                return true;
            }
            return false;
        }

        @Override
        public void render(IPoseStack.Pose pose, IVertexConsumer builder) {
            // try attach the render pipeline into builder buffer.
            if (builder instanceof SceneBufferBuilder builder1 && !builder1.attachments().contains(this)) {
                // we'll use vanilla's rendering system to immediately draw a transparent point,
                // and then we will get this call in `GlStateManager._drawElements`.
                for (var i = 0; i < 4; ++i) {
                    builder.vertex(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0);
                }
                builder1.addAttachment(this);
            }
        }

        @Override
        public IRenderType renderType() {
            return renderType;
        }

        @Override
        public String toString() {
            var group = pipeline.find(renderType);
            var passCount = Objects.flatMap(group, ShaderVertexGroup::passCount, 0);
            var vertexCount = Objects.flatMap(group, ShaderVertexGroup::vertexCount, 0);
            return Objects.toString(this, "type", renderType.name(), "passes", passCount, "vertices", vertexCount);
        }
    }
}
