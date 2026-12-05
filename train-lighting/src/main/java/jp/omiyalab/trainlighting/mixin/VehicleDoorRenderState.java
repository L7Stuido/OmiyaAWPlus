package jp.omiyalab.trainlighting.mixin;
import jp.omiyalab.trainlighting.vehicle.VehicleDoorClient;
import moe.plushie.armourers_workshop.core.blockentity.SkinnableBlockEntity;
import moe.plushie.armourers_workshop.core.client.render.state.SkinnableRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value=SkinnableRenderState.class,remap=false)
abstract class VehicleDoorRenderState {
    @Inject(method="extract",at=@At("RETURN"))
    private static void omiya$bind(SkinnableBlockEntity parent,SkinnableRenderState state,CallbackInfo ci) {
        VehicleDoorClient.bind(state.animationManager(),parent);
    }
}
