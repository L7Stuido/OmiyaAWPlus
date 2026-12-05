package jp.omiyalab.trainlighting.mixin;

import dev.rew1nd.sableschematicapi.api.blueprint.BlueprintBlockRef;
import dev.rew1nd.sableschematicapi.compat.BlueprintRefTags;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Photomancy 1.0.27 writes a coordinate compound. Older DBS recovery expects a packed long. */
@Pseudo
@Mixin(targets="com.shanhaii.dashpanels.reverser.compat.photomancy.DriveBlueprintRecovery",remap=false)
abstract class DoorBlueprintRecovery {
    @Inject(method="readRef",at=@At("HEAD"),cancellable=true,require=0)
    private static void omiya$readRef(CompoundTag edge, String key, CallbackInfoReturnable<BlueprintBlockRef> result) {
        if (edge.getCompound(key).contains("local_pos", Tag.TAG_COMPOUND))
            result.setReturnValue(BlueprintRefTags.read(edge,key).orElse(null));
    }
}
