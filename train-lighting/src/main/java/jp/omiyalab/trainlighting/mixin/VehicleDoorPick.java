package jp.omiyalab.trainlighting.mixin;

import jp.omiyalab.trainlighting.vehicle.VehicleDoorTargets;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(GameRenderer.class)
abstract class VehicleDoorPick {
    @Inject(method="pick(F)V",at=@At("RETURN"))
    private void omiya$pickDoors(float partial, CallbackInfo ci) {
        VehicleDoorTargets.update(Minecraft.getInstance(),partial);
    }
}
