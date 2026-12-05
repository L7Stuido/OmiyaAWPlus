package jp.omiyalab.trainlighting.mixin;
import jp.omiyalab.trainlighting.vehicle.VehicleDoorClient;
import moe.plushie.armourers_workshop.core.client.animation.AnimationEngine;
import moe.plushie.armourers_workshop.core.client.bake.BakedSkin;
import moe.plushie.armourers_workshop.core.client.other.ConcurrentRenderingContext;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value=AnimationEngine.class,remap=false)
abstract class VehicleDoorAnimation {
    @Inject(method="apply",at=@At("RETURN"))
    private static void omiya$animate(Object source,BakedSkin skin,ConcurrentRenderingContext context,CallbackInfo ci) {
        VehicleDoorClient.apply(context.animationManager(),skin,context.partialTick());
    }
}
