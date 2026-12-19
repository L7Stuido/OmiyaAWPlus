package jp.omiyalab.trainlighting.mixin;
import jp.omiyalab.trainlighting.vehicle.VehicleDoorClient;
import jp.omiyalab.trainlighting.BodyDraw;
import jp.omiyalab.trainlighting.SableDrawOwner;
import moe.plushie.armourers_workshop.core.blockentity.SkinnableBlockEntity;
import moe.plushie.armourers_workshop.core.client.render.state.SkinnableRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value=SkinnableRenderState.class,remap=false)
abstract class VehicleDoorRenderState implements jp.omiyalab.trainlighting.vehicle.SurfaceMaterial.RenderState {
    @org.spongepowered.asm.mixin.Unique private long omiya$weather;
    @org.spongepowered.asm.mixin.Unique private int omiya$owner;
    public int omiya$owner() { return omiya$owner; }
    public long omiya$weather() { return omiya$weather; }
    @Inject(method="extract",at=@At("RETURN"))
    private static void omiya$bind(SkinnableBlockEntity parent,SkinnableRenderState state,CallbackInfo ci) {
        VehicleDoorClient.bind(state.animationManager(),parent);
        ((VehicleDoorRenderState)(Object)state).omiya$owner =
                jp.omiyalab.trainlighting.vehicle.SurfaceState.SABLE && parent.isParent()
                ? BodyDraw.owner(SableDrawOwner.at(parent.getLevel(),parent.getBlockPos())) : 0;
        ((VehicleDoorRenderState)(Object)state).omiya$weather =
                jp.omiyalab.trainlighting.vehicle.SurfaceMaterial.amounts(parent);
    }
}
