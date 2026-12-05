package jp.omiyalab.trainlighting.mixin;

import jp.omiyalab.trainlighting.vehicle.PlacedDoors;
import moe.plushie.armourers_workshop.core.data.SkinBlockPlaceContext;
import moe.plushie.armourers_workshop.core.math.OpenRectangle3i;
import moe.plushie.armourers_workshop.core.math.OpenVector3f;
import moe.plushie.armourers_workshop.core.skin.SkinLoader;
import net.minecraft.core.Direction;
import net.neoforged.fml.ModList;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import java.util.HashSet;
import net.minecraft.core.BlockPos;

@Mixin(value=SkinBlockPlaceContext.class,remap=false)
abstract class VehicleDoorPlacement {
    @Unique private boolean omiya$alignToGround;
    @Unique private jp.omiyalab.trainlighting.vehicle.VehicleDoorModel omiya$doors;

    @Inject(method="transform",at=@At("HEAD"))
    private void omiya$addSweepCells(OpenVector3f rotation,CallbackInfo ci) {
        var placement=(SkinBlockPlaceContext)(Object)this;
        if(placement.skin().isEmpty()) return;
        var skin=SkinLoader.getInstance().getSkin(placement.skin().identifier());
        if(skin==null) return;
        var model=PlacedDoors.defaultModel(skin);
        if(model==null || model.placementCells().isEmpty()) return;
        omiya$doors = model;
        omiya$alignToGround = placement.getClickedFace() == Direction.UP && (!ModList.get().isLoaded("sable")
                || dev.ryanhcode.sable.Sable.HELPER.getContaining(placement.getLevel(), placement.getClickedPos()) == null);
        var used=new HashSet<BlockPos>();
        for(var part:placement.parts()) used.add(part.offset());
        for(var cell:model.placementCells()) if(used.add(cell))
            placement.parts().add(new SkinBlockPlaceContext.Part(cell, OpenRectangle3i.ZERO));
    }

    @Inject(method="transform",at=@At("RETURN"))
    private void omiya$groundAfterRotation(OpenVector3f rotation,CallbackInfo ci) {
        var placement=(SkinBlockPlaceContext)(Object)this;
        if (omiya$alignToGround) placement.alignLowestPartToGround();
        if (omiya$doors != null) {
            var cells=new HashSet<BlockPos>();
            for (var cell : omiya$doors.placementCells()) {
                var offset=jp.omiyalab.trainlighting.vehicle.VehicleDoorModel.rotate(net.minecraft.world.phys.Vec3.atLowerCornerOf(cell),rotation);
                var pos=new BlockPos((int)Math.round(offset.x),(int)Math.round(offset.y),(int)Math.round(offset.z));
                if (!pos.equals(BlockPos.ZERO)) cells.add(pos);
            }
            placement.setSharedDoorOffsets(cells);
        }
    }
}
