package jp.omiyalab.trainlighting.mixin;

import jp.omiyalab.trainlighting.vehicle.VehicleDoorTargets;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;

@Mixin(GameRenderer.class)
abstract class VehicleDoorPick {
    // Allow the panel and Sable pick hooks to finish before resolving AW placeholders.
    @WrapMethod(method="pick(F)V")
    private void omiya$pickDoors(float partial, Operation<Void> original) {
        original.call(partial);
        VehicleDoorTargets.update(Minecraft.getInstance(),partial);
    }
}
