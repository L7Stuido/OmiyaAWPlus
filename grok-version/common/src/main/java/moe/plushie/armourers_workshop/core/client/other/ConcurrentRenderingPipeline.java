package moe.plushie.armourers_workshop.core.client.other;

import moe.plushie.armourers_workshop.api.client.IRenderAttachment;
import moe.plushie.armourers_workshop.compat.client.math.AbstractModelViewStack;
import moe.plushie.armourers_workshop.core.client.buffer.MeshData;
import java.util.Arrays;
import java.util.function.BiConsumer;
import moe.plushie.armourers_workshop.api.client.IBufferSource;
import moe.plushie.armourers_workshop.api.client.IMeshData;
import moe.plushie.armourers_workshop.api.client.IRenderType;
import moe.plushie.armourers_workshop.compat.client.platform.AbstractRenderDevice;
import moe.plushie.armourers_workshop.core.client.shader.ShaderPreprocessor;
import moe.plushie.armourers_workshop.core.client.shader.ShaderVertexGroup;
import moe.plushie.armourers_workshop.core.client.shader.ShaderVertexObject;
import moe.plushie.armourers_workshop.core.client.texture.ColorModulator;
import moe.plushie.armourers_workshop.core.client.texture.LightmapTexture;
import moe.plushie.armourers_workshop.core.client.texture.OverlayTexture;
import moe.plushie.armourers_workshop.core.client.texture.TextureAnimationController;
import moe.plushie.armourers_workshop.core.math.OpenMatrix4f;
import moe.plushie.armourers_workshop.core.math.OpenPoseStack;
import moe.plushie.armourers_workshop.core.utils.ObjectPool;
import moe.plushie.armourers_workshop.core.utils.Objects;
import moe.plushie.armourers_workshop.core.utils.ReferenceCounted;
import moe.plushie.armourers_workshop.core.utils.TickUtils;
import moe.plushie.armourers_workshop.init.ModLog;
import moe.plushie.armourers_workshop.utils.RenderSystem;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.List;

public class ConcurrentRenderingPipeline {

    private final AbstractRenderDevice device = AbstractRenderDevice.current();
    private final boolean vanillaModelView;

    private static long lastFlushLogNs;

    private final ArrayList<Group> sortedGroups = new ArrayList<>();
    private final IdentityHashMap<IRenderType, Group> unsortedGroups = new IdentityHashMap<>();

    public ConcurrentRenderingPipeline() {
        this(false);
    }

    public ConcurrentRenderingPipeline(boolean vanillaModelView) {
        this.vanillaModelView = vanillaModelView;
    }

    public void submit(ConcurrentBufferCompiler.Pass compiledTask, int lightmap, int overlay, int outlineColor, float renderPriority, OpenPoseStack.Pose pose) {
        addPass(Pass.newInstance(compiledTask, lightmap, overlay, outlineColor, renderPriority, pose));
    }

    public void submit(ConcurrentBufferCompiler.Pass compiledTask, int lightmap, int overlay, int outlineColor, float renderPriority, OpenPoseStack.Pose pose, FloatModelProbe.Sample sample, boolean noDepthBias) {
        var pass = Pass.newInstance(compiledTask, lightmap, overlay, outlineColor, renderPriority, pose);
        pass.probeSample = sample;
        pass.noDepthBias = noDepthBias;
        addPass(pass);
    }

    public ShaderVertexGroup find(IRenderType renderType) {
        return unsortedGroups.get(renderType);
    }

    public void beginTransaction() {
        beginTransaction(true);
    }

    public void beginTransaction(boolean identityModelView) {
        device.beginTransaction(identityModelView);
    }

    public void flush(IRenderType renderType) {
        // find the pending render group.
        var group = unsortedGroups.get(renderType);
        if (group == null || group.isEmpty()) {
            return;
        }
        device.beginGroup();
        device.setPolygonOffset(0.0f, -50.0f);

        // apply changes of texture animation.
        device.setTextureMatrix(group.getTextureMatrix(TickUtils.animationTick()));

        for (var object : group.objects()) {
            var pose = object.pose();
            var result = object.data();

            if (RenderTrace.enabled() && object instanceof Pass pass) {
                RenderTrace.flush(renderType, pass, pass.sourcePose, pass.submitPoseHash,
                        pass.submitPoseState, pose, result.vertexCount());
            }

            drawObject(object, result);
        }

        device.setPolygonOffset(0.0f, 0.0f);
        device.endGroup();

        // clear after the rendering.
        group.clear();
    }

    private void drawObject(ShaderVertexObject object, IMeshData result) {
        var pose = object.pose();
        logFlushOrigin(pose);
        int flags = pose.properties() | 0x01;
        if (object instanceof Pass pass && pass.noDepthBias && object.isTranslucent()) {
            flags |= ShaderPreprocessor.TRANSLUCENT_BLOCK_MODEL;
            var texture = moe.plushie.armourers_workshop.core.client.texture.SmartTexture.of(object.type());
            if (texture != null && texture.isGlazing(object.type())) {
                flags |= ShaderPreprocessor.GLAZING;
            }
        }
        device.setMatrixFlags(flags);
        device.setObjectViewMatrix(pose.pose());
        device.setObjectNormalMatrix(pose.normal());
        device.setColorModulator(ColorModulator.getColor(object.outlineColor()));
        device.setOverlayTextureMatrix(OverlayTexture.getTextureMatrix(object.overlay()));
        device.setLightmapTextureMatrix(LightmapTexture.getTextureMatrix(object.lightmap(), object.isEmissive()));
        // Placed skin models share world depth with surrounding blocks.
        // A skin-layer bias distorts their occlusion boundaries with distance.
        device.setPolygonOffset(0.0f, object instanceof Pass pass && pass.noDepthBias ? 0.0f : -50.0f + object.polygonOffset() * -1f);
        var previousProbe = FloatModelProbe.activate(object instanceof Pass pass ? pass.probeSample : null);
        try {
            device.draw(result);
        } finally {
            FloatModelProbe.activate(previousProbe);
        }
    }

    private static void logFlushOrigin(OpenPoseStack.Pose pose) {
        if (!RenderTrace.enabled()) {
            return;
        }
        long now = System.nanoTime();
        if (now - lastFlushLogNs < 200_000_000L) {
            return;
        }
        lastFlushLogNs = now;
        var origin = new float[]{0, 0, 0, 1};
        pose.pose().multiply(origin);
        ModLog.info("[aw.corner.flush] gpu0=({}, {}, {})", origin[0], origin[1], origin[2]);
    }

    public void endTransaction() {
        device.endTransaction();
    }

    public void drawImmediate(IBufferSource buffers) {
        var types = new ArrayList<>(unsortedGroups.keySet());
        for (var renderType : types) {
            var group = unsortedGroups.get(renderType);
            if (group == null || group.isEmpty()) {
                continue;
            }
            beginTransaction();
            RenderSystem.setDrawElementsCallback(() -> {
                flush(renderType);
                RenderSystem.setDrawElementsCallback(null);
            });
            var builder = buffers.getBuffer(renderType);
            for (var i = 0; i < 4; ++i) {
                builder.vertex(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0);
            }
            buffers.endBatch();
            RenderSystem.setDrawElementsCallback(null);
            endTransaction();
        }
    }

    public void clear() {
        sortedGroups.forEach(Group::clear);
        sortedGroups.clear();
        unsortedGroups.clear();
    }

    public void clear(IRenderType renderType) {
        var group = unsortedGroups.get(renderType);
        if (group != null) {
            group.clear();
        }
    }

    public int passCount() {
        int total = 0;
        for (var group : sortedGroups) {
            total += group.passCount();
        }
        return total;
    }

    public int vertexCount() {
        int vertexTotal = 0;
        for (var group : sortedGroups) {
            vertexTotal += group.vertexCount();
        }
        return vertexTotal;
    }

    public int maxVertexCount() {
        int vertexTotal = 0;
        for (var group : sortedGroups) {
            vertexTotal = Math.max(vertexTotal, group.vertexCount());
        }
        return vertexTotal;
    }

    @Override
    public String toString() {
        return Objects.toString(this, "passes", passCount(), "vertices", vertexCount());
    }

    private void addPass(ShaderVertexObject pass) {
        var group = unsortedGroups.get(pass.type());
        if (group == null) {
            group = addAndSortGroup(pass.type());
            unsortedGroups.put(pass.type(), group);
        }
        group.add(pass);
    }

    private Group addAndSortGroup(IRenderType type) {
        var group = new Group(type);
        sortedGroups.add(group);
        sortedGroups.sort(Comparator.comparing(this::getRenderOrder));
        return group;
    }

    private int getRenderOrder(Group group) {
        int index = group.renderType().ordinal();
        if (index > 0) {
            return index;
        }
        return Integer.MAX_VALUE;
    }

    public interface GlassChannel extends IRenderAttachment {
        void collectGlass(GlassBatch batch);
    }

    public void collectGlass(IRenderType type, GlassBatch batch) {
        Group group = unsortedGroups.get(type);
        if (group == null || !type.isTranslucent()) {
            return;
        }
        group.objects.removeIf(object -> {
            if (object instanceof Pass pass && pass.noDepthBias && pass.compiledTask.faceCenters != null
                    && pass.data() instanceof IMeshData.OrderedFaces) {
                batch.add(this, group, pass);
                return true; // Transfer the group's retained reference to the batch.
            }
            return false;
        });
    }

    /** All placed translucent materials sharing the same vanilla upload stage. */
    public static final class GlassBatch implements AutoCloseable {
        // Only retain primitive sort storage between frames. Nested render passes
        // borrow their own workspace until the outer draw callback completes.
        private static final ThreadLocal<Workspace> FREE = new ThreadLocal<>();
        private record Workspace(long[] order, int[] owners, int[] vertices) {
            Workspace(int count) {
                this(new long[count], new int[count], new int[count]);
            }
        }
        private record Entry(ConcurrentRenderingPipeline pipeline, Group group, Pass pass, int firstFace) {}
        private final ArrayList<Entry> entries = new ArrayList<>();
        private int faceCount;

        public boolean isEmpty() {
            return faceCount == 0;
        }

        private void add(ConcurrentRenderingPipeline pipeline, Group group, Pass pass) {
            entries.add(new Entry(pipeline, group, pass, faceCount));
            faceCount += pass.compiledTask.faceCenters.length / 3;
        }

        public void draw(BiConsumer<IRenderType, Runnable> upload) {
            if (faceCount == 0) {
                return;
            }
            var workspace = FREE.get();
            FREE.remove();
            if (workspace == null || workspace.order.length < faceCount) {
                workspace = new Workspace(faceCount);
            }
            try {
                drawSorted(upload, workspace);
            } finally {
                if (workspace.order.length <= 262144) FREE.set(workspace);
            }
        }

        private void drawSorted(BiConsumer<IRenderType, Runnable> upload, Workspace workspace) {
            long[] order = workspace.order;
            int[] owners = workspace.owners;
            int[] vertices = workspace.vertices;
            var view = AbstractModelViewStack.getInstance().last();
            for (int i = 0; i < entries.size(); ++i) {
                var entry = entries.get(i);
                var eye = new OpenMatrix4f(view);
                eye.multiply(entry.pass.pose().pose());
                var centers = entry.pass.compiledTask.faceCenters;
                for (int f = 0; f < centers.length; f += 3) {
                    float z = eye.m02 * centers[f] + eye.m12 * centers[f + 1] + eye.m22 * centers[f + 2] + eye.m32;
                    int face = entry.firstFace + f / 3;
                    int bits = Float.floatToIntBits(z);
                    int sortable = bits ^ ((bits >> 31) & 0x7fffffff);
                    order[face] = ((long) sortable << 32) | (face & 0xffffffffL);
                    owners[face] = i;
                }
            }
            Arrays.sort(order, 0, faceCount); // More negative eye-space Z is farther away.
            // Coalesce adjacent runs of the same material, never crossing a
            // pipeline boundary or changing the global back-to-front order.
            for (int start = 0; start < faceCount;) {
                var entry = entries.get(owners[(int) order[start]]);
                int end = start + 1;
                while (end < faceCount) {
                    var next = entries.get(owners[(int) order[end]]);
                    if (entry.pipeline != next.pipeline || entry.group != next.group) break;
                    ++end;
                }
                int first = start;
                int limit = end;
                var pipeline = entry.pipeline;
                pipeline.beginTransaction();
                try {
                    upload.accept(entry.pass.type(), () -> {
                        pipeline.device.beginGroup();
                        try {
                            pipeline.device.setTextureMatrix(entry.group.getTextureMatrix(TickUtils.animationTick()));
                            for (int from = first; from < limit;) {
                                int owner = owners[(int) order[from]];
                                var current = entries.get(owner);
                                int to = from;
                                do {
                                    vertices[to] = ((int) order[to] - current.firstFace) * current.pass.compiledTask.verticesPerFace;
                                    ++to;
                                } while (to < limit && owners[(int) order[to]] == owner);
                                pipeline.drawObject(current.pass, new FaceRange(current.pass.data(), vertices, from, to));
                                from = to;
                            }
                        } finally {
                            pipeline.device.setPolygonOffset(0, 0);
                            pipeline.device.endGroup();
                        }
                    });
                } finally {
                    pipeline.endTransaction();
                }
                start = end;
            }
        }

        @Override
        public void close() {
            entries.forEach(entry -> entry.pass.release());
        }
    }

    private static final class FaceRange extends MeshData implements Runnable {
        private final IMeshData.OrderedFaces mesh;
        private final int[] vertices;
        private final int from;
        private final int to;

        FaceRange(IMeshData mesh, int[] vertices, int from, int to) {
            super(null, mesh.vertexCount(), mesh.format());
            this.mesh = (IMeshData.OrderedFaces) mesh;
            this.vertices = vertices;
            this.from = from;
            this.to = to;
        }

        @Override
        public void run() {
            mesh.drawFaces(vertices, from, to);
        }
    }

    private static class Group implements ShaderVertexGroup {

        private final IRenderType renderType;
        private final TextureAnimationController animationController;
        private final ArrayList<ShaderVertexObject> objects = new ArrayList<>();

        public Group(IRenderType renderType) {
            this.renderType = renderType;
            this.animationController = TextureAnimationController.of(renderType);
        }

        public void add(ShaderVertexObject object) {
            object.retain();
            objects.add(object);
        }

        public void clear() {
            objects.forEach(ShaderVertexObject::release);
            objects.clear();
        }

        public List<? extends ShaderVertexObject> objects() {
            return objects;
        }

        @Override
        public IRenderType renderType() {
            return renderType;
        }

        @Override
        public OpenMatrix4f getTextureMatrix(double animationTime) {
            return animationController.getTextureMatrix(animationTime);
        }

        @Override
        public int passCount() {
            return objects.size();
        }

        @Override
        public int vertexCount() {
            var vertexTotal = 0;
            for (var object : objects) {
                vertexTotal += object.data().vertexCount();
            }
            return vertexTotal;
        }

        public boolean isEmpty() {
            return objects.isEmpty();
        }

        @Override
        public String toString() {
            return Objects.toString(this, "passes", passCount(), "vertices", vertexCount());
        }
    }

    private static class Pass extends ReferenceCounted implements ShaderVertexObject {

        private static final ObjectPool<Pass> POOL = ObjectPool.create(Pass::new);

        private int overlay;
        private int lightmap;
        private int outlineColor;

        private float polygonOffset;

        private OpenPoseStack.Pose pose;
        private FloatModelProbe.Sample probeSample;
        private boolean noDepthBias;
        // Kept only while diagnostics are enabled; never part of the render path.
        private OpenPoseStack.Pose sourcePose;
        private int submitPoseHash;
        private String submitPoseState;
        private ConcurrentBufferCompiler.Pass compiledTask;

        public static Pass newInstance(ConcurrentBufferCompiler.Pass compiledTask, int lightmap, int overlay, int outlineColor, float renderPriority, OpenPoseStack.Pose pose) {
            var that = POOL.alloc();
            that.compiledTask = compiledTask;
            // The collector reuses and mutates its Pose between submissions and
            // frames. Deferred draws must retain the submission-time matrices.
            that.pose = pose.copy();
            that.probeSample = null;
            that.noDepthBias = false;
            that.sourcePose = null;
            that.submitPoseHash = 0;
            that.submitPoseState = null;
            that.overlay = overlay;
            that.lightmap = lightmap;
            that.outlineColor = outlineColor;
            that.polygonOffset = compiledTask.polygonOffset + renderPriority;
            return that;
        }

        @Override
        public IRenderType type() {
            return compiledTask.renderType;
        }

        @Override
        public IMeshData data() {
            return compiledTask.data;
        }

        @Override
        public float polygonOffset() {
            return polygonOffset;
        }

        @Override
        public OpenPoseStack.Pose pose() {
            return pose;
        }

        @Override
        public int overlay() {
            return overlay;
        }

        @Override
        public int lightmap() {
            return lightmap;
        }

        @Override
        public int outlineColor() {
            if (isOutline()) {
                return outlineColor;
            }
            return -1;
        }

        @Override
        public boolean isEmissive() {
            return compiledTask.isEmissive;
        }

        @Override
        public boolean isTranslucent() {
            return compiledTask.isTranslucent;
        }

        @Override
        public boolean isOutline() {
            return compiledTask.isOutline;
        }

        @Override
        protected void init() {
            if (compiledTask != null) {
                compiledTask.retain();
            }
        }

        @Override
        protected void dispose() {
            probeSample = null;
            if (compiledTask != null) {
                compiledTask.release();
                compiledTask = null;
            }
            sourcePose = null;
            submitPoseHash = 0;
            submitPoseState = null;
        }
    }
}
