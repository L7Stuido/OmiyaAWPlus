package jp.omiyalab.trainlighting.mixin;

import jp.omiyalab.trainlighting.vehicle.PlacedDoors;
import moe.plushie.armourers_workshop.api.core.IDataSerializer;
import moe.plushie.armourers_workshop.core.data.SkinBlockPlaceContext;
import moe.plushie.armourers_workshop.core.math.OpenRectangle3i;
import moe.plushie.armourers_workshop.core.skin.Skin;
import moe.plushie.armourers_workshop.core.skin.SkinDescriptor;
import moe.plushie.armourers_workshop.core.skin.door.IntegratedDoorCatalog;
import moe.plushie.armourers_workshop.core.skin.property.SkinProperties;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import net.minecraft.core.BlockPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value=SkinBlockPlaceContext.ParentPart.class,remap=false)
abstract class VehicleDoorPlacedMarker {
    @Unique private boolean omiya$possible;
    @Unique private jp.omiyalab.trainlighting.vehicle.VehicleDoorModel omiya$model;
    @Shadow @Final @Mutable private SkinProperties properties;
    @Inject(method="<init>",at=@At("RETURN"))
    private void omiya$detect(BlockPos pos,OpenRectangle3i shape,SkinDescriptor descriptor,Skin skin,CallbackInfo ci) {
        omiya$model=PlacedDoors.defaultModel(skin);
        omiya$possible=omiya$model!=null;
        if (omiya$possible && properties.containsKey(IntegratedDoorCatalog.CONFIG)) {
            properties=properties.copy();
            properties.remove(IntegratedDoorCatalog.CONFIG);
        }
    }
    @Inject(method="serialize",at=@At("RETURN"))
    private void omiya$mark(IDataSerializer serializer,CallbackInfo ci) {
        if(omiya$possible) serializer.write(PlacedDoors.PRESENT,true);
        if(omiya$model != null) serializer.write(PlacedDoors.PORTS, omiya$model.portLayout());
    }
}
