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
        try (var glass = new ConcurrentRenderingPipeline.GlassBatch()) {
            startedBuilders.forEach((type, builder) -> {
                if (type.isTranslucent()) {
                    for (var attachment : builder.attachments()) {
                        if (attachment instanceof ConcurrentRenderingPipeline.GlassChannel channel) {
                            channel.collectGlass(glass);
                        }
                    }
                }
                upload(type, builder);
            });
            glass.draw((type, draw) -> {
                var builder = startedBuilders.get(type);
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
        } finally {
            startedBuilders.clear();
        }
    }

    @Override
    public String toString() {
        return Objects.toString(this, "owner", owner.name());
    }
}
