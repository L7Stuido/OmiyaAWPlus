package jp.omiyalab.trainlighting.mixin;

import jp.omiyalab.trainlighting.vehicle.SurfaceExport;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;

@Pseudo
@Mixin(targets="com.shanhaii.omiyadashpanels.trainpack.VehiclePack",remap=false)
abstract class SurfacePack {
    @ModifyExpressionValue(method="collect(Ljava/nio/file/Path;Ljava/nio/file/Path;Ljava/nio/file/Path;Z)Lcom/shanhaii/omiyadashpanels/trainpack/VehiclePack$Contents;",
            at=@At(value="INVOKE",target="Lcom/shanhaii/omiyadashpanels/trainpack/VehiclePack;readFile(Ljava/nio/file/Path;I)[B",ordinal=0),require=0)
    private static byte[] omiya$pack(byte[] data) throws java.io.IOException {
        return SurfaceExport.filter(data,SurfaceExport.pack);
    }
}
