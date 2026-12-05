package jp.omiyalab.trainlighting.mixin;

import dev.engine_room.flywheel.api.visualization.VisualEmbedding;
import dev.ryanhcode.sable.neoforge.mixinhelper.compatibility.flywheel.SubLevelEmbedding;
import jp.omiyalab.trainlighting.BodyEmbedding;
import jp.omiyalab.trainlighting.SableDrawOwner;
import net.minecraft.client.Minecraft;
import java.util.List;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value=SubLevelEmbedding.class,remap=false)
abstract class SableBodyEmbedding {
    @Inject(method="<init>",at=@At("RETURN"))
    private void mark(VisualEmbedding embedding,List<BlockEntity> blockEntities,int sky,CallbackInfo ci) {
        if (embedding instanceof BodyEmbedding body) body.omiya$markBody(SableDrawOwner.at(Minecraft.getInstance().level,embedding.renderOrigin()));
    }
}
