package jp.omiyalab.trainlighting.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.simibubi.create.content.contraptions.render.ContraptionVisual;
import com.simibubi.create.content.contraptions.AbstractContraptionEntity;
import dev.engine_room.flywheel.api.visualization.VisualizationContext;
import dev.engine_room.flywheel.api.visualization.VisualEmbedding;
import jp.omiyalab.trainlighting.BodyEmbedding;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(value=ContraptionVisual.class,remap=false)
abstract class CreateBodyEmbedding {
    @ModifyExpressionValue(method="<init>",at=@At(value="INVOKE",target="Ldev/engine_room/flywheel/api/visualization/VisualizationContext;createEmbedding(Lnet/minecraft/core/Vec3i;)Ldev/engine_room/flywheel/api/visualization/VisualEmbedding;"))
    private VisualEmbedding mark(VisualEmbedding embedding,VisualizationContext context,AbstractContraptionEntity entity,float partial) {
        if (embedding instanceof BodyEmbedding body) body.omiya$markBody(entity.getUUID());
        return embedding;
    }
}
