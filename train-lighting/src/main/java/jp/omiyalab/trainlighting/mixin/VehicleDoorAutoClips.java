package jp.omiyalab.trainlighting.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import java.util.List;
import jp.omiyalab.trainlighting.vehicle.PlacedDoors;
import moe.plushie.armourers_workshop.core.blockentity.SkinnableBlockEntity;
import moe.plushie.armourers_workshop.core.client.animation.AnimationManager;
import moe.plushie.armourers_workshop.core.client.bake.BakedSkin;
import moe.plushie.armourers_workshop.core.skin.animation.SkinAnimation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value=AnimationManager.class, remap=false)
abstract class VehicleDoorAutoClips {
    @Unique private SkinnableBlockEntity omiya$owner;

    @Inject(method="<init>", at=@At("RETURN"))
    private void omiya$captureOwner(Object owner, CallbackInfo ci) {
        if (owner instanceof SkinnableBlockEntity block) omiya$owner = block;
    }

    @ModifyExpressionValue(method="createItem(Lmoe/plushie/armourers_workshop/core/client/bake/BakedSkin;)Lmoe/plushie/armourers_workshop/core/skin/animation/runtime/SkinAnimationManager$Item;",
            at=@At(value="INVOKE", target="Lmoe/plushie/armourers_workshop/core/client/bake/BakedSkin;animations()Ljava/util/List;"))
    private List<SkinAnimation> omiya$automaticClips(List<SkinAnimation> clips, BakedSkin skin) {
        if (clips.isEmpty() || omiya$owner == null || !omiya$owner.isParent()
                || !omiya$owner.getSkin().identifier().equals(skin.identifier())) return clips;
        var config = PlacedDoors.configuration(omiya$owner, skin.skin());
        var model = config == null ? null : PlacedDoors.model(skin.skin(), config);
        return model == null ? clips : model.automaticClips(clips);
    }
}
