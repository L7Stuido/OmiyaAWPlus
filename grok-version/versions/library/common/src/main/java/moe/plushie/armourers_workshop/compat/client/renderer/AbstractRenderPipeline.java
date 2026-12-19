package moe.plushie.armourers_workshop.compat.client.renderer;

import moe.plushie.armourers_workshop.api.annotation.Available;
import moe.plushie.armourers_workshop.api.annotation.Dist;
import moe.plushie.armourers_workshop.api.annotation.OnlyIn;
import moe.plushie.armourers_workshop.api.client.IBufferSource;
import moe.plushie.armourers_workshop.api.client.IRenderType;
import moe.plushie.armourers_workshop.api.client.IVertexConsumer;
import moe.plushie.armourers_workshop.api.data.IAssociatedContainer;
import moe.plushie.armourers_workshop.compat.client.renderer.vertex.AbstractBufferBuilder;
import moe.plushie.armourers_workshop.core.client.other.SceneBufferBuilder;
import moe.plushie.armourers_workshop.core.client.other.SkinRenderType;
import moe.plushie.armourers_workshop.core.data.DataContainer;
import moe.plushie.armourers_workshop.core.utils.Objects;

import moe.plushie.armourers_workshop.core.client.other.ConcurrentRenderingPipeline;
import moe.plushie.armourers_workshop.utils.RenderSystem;

import java.util.HashMap;

@Available("[16, )")
@OnlyIn(Dist.CLIENT)
public class AbstractRenderPipeline extends AbstractRenderPipelineImpl implements IBufferSource {

    private static final DataContainer.Key<AbstractRenderPipeline> KEY = DataContainer.key("RenderAttachment", AbstractRenderPipeline::new);

    private final HashMap<IRenderType, SceneBufferBuilder> startedBuilders = new HashMap<>();

    // Only the world pass opens this queue. A sheet callback may run multiple
    // times per frame, e.g. when a mod flushes its own block entity buffers.
    private static GlassQueue worldGlass;

    public static void beginWorldGlass() {
        discardWorldGlass();
        worldGlass = new GlassQueue();
    }

    public static boolean hasWorldGlass() {
        return worldGlass != null;
    }

    public static void discardWorldGlass() {
        if (worldGlass != null) {
            worldGlass.close();
            worldGlass = null;
        }
    }

    public static void finishWorldGlass() {
        if (worldGlass == null) return;
        // Iris can still own a buffered sheet when the opaque phase ends.
        // Detach the AW attachment only. Vanilla will flush its own data later.
        clearRenderState(AbstractRenderAttachment.find(SkinRenderType.Group.TRANSLUCENT_BLOCKS));
        try (var glass = worldGlass) {
            worldGlass = null;
            glass.draw();
        }
    }

    protected AbstractRenderPipeline(IRenderType owner) {
        this.owner = owner;
    }

    /// Get a render pipeline from the render group.
    public static AbstractRenderPipeline of(IRenderType renderType) {
        var attachmentType = AbstractRenderAttachment.find(((SkinRenderType) renderType).group());
        if (attachmentType == null) {
            return null;
        }
        return DataContainer.of(attachmentType, KEY);
    }

    /// Callback the render pipeline before attached render type will start rendering.
    public static void setupRenderState(Object value) {
        // nop.
    }

    /// Callback the render pipeline after attached render type did end rendering.
    public static void clearRenderState(Object value) {
        // only allow render type.
        if (!(value instanceof IAssociatedContainer container)) {
            return;
        }
        // only callback once.
        var pipeline = container.getAssociatedObject(KEY);
        if (pipeline != null) {
            container.setAssociatedObject(KEY, null);
            pipeline.endBatch();
        }
    }

    protected void upload(IRenderType renderType, SceneBufferBuilder builder) {
        builder.setupRenderState();
        AbstractBufferBuilder.upload(renderType, builder);
        builder.clearRenderState();
    }

    @Override
    public IVertexConsumer getBuffer(IRenderType renderType) {
        var bufferBuilder = startedBuilders.get(renderType);
        if (bufferBuilder != null) {
            return bufferBuilder;
        }
        bufferBuilder = new SceneBufferBuilder(((SkinRenderType) renderType).bufferSize());
        bufferBuilder.begin(renderType);
        startedBuilders.put(renderType, bufferBuilder);
        return bufferBuilder;
    }

    @Override
    public void endBatch() {
        super.endBatch();
        boolean blockSheet = owner == AbstractRenderAttachment.find(SkinRenderType.Group.TRANSLUCENT_BLOCKS);
        GlassQueue queue = blockSheet ? worldGlass : null;
        try (var immediate = queue == null ? new GlassQueue() : null) {
            // Glass does not write depth. A buffer source may finish translucent sheets
            // first after a shader switch, letting the cabin paint over the windows.
            // Drain only pending workshop batches. Each detaches before drawing, so
            // the later vanilla sheet callback cannot draw the same batch again.
            if (blockSheet) {
                clearRenderState(AbstractRenderAttachment.find(SkinRenderType.Group.SOLID_BLOCKS));
                clearRenderState(AbstractRenderAttachment.find(SkinRenderType.Group.CUTOUT_BLOCKS));
            }
            startedBuilders.forEach((type, builder) -> {
                if (type.isTranslucent()) {
                    for (var attachment : builder.attachments()) {
                        if (attachment instanceof ConcurrentRenderingPipeline.GlassChannel channel)
                            (queue == null ? immediate : queue).collect(type, builder, channel);
                    }
                }
                upload(type, builder);
            });
            if (immediate != null) immediate.draw();
        } finally {
            startedBuilders.clear();
        }
    }

    private static final class GlassQueue implements AutoCloseable {
        private final ConcurrentRenderingPipeline.GlassBatch faces = new ConcurrentRenderingPipeline.GlassBatch();
        private final HashMap<IRenderType, SceneBufferBuilder> builders = new HashMap<>();

        void collect(IRenderType type, SceneBufferBuilder builder, ConcurrentRenderingPipeline.GlassChannel channel) {
            channel.collectGlass(faces);
            builders.put(type, builder);
        }

        void draw() {
            if (faces.isEmpty()) return;
            faces.draw((type, draw) -> {
                var builder = builders.get(type);
                builder.begin(type);
                for (int i = 0; i < 4; ++i) {
                    builder.vertex(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0);
                }
                RenderSystem.setDrawElementsCallback(draw);
                try {
                    AbstractBufferBuilder.upload(type, builder);
                } finally {
                    RenderSystem.setDrawElementsCallback(null);
                }
            });
        }

        @Override
        public void close() {
            faces.close();
            builders.clear();
        }
    }

    @Override
    public String toString() {
        return Objects.toString(this, "owner", owner.name());
    }
}
