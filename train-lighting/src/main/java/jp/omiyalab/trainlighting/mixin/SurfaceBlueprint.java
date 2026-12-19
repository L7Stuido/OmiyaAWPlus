package jp.omiyalab.trainlighting.mixin;

import jp.omiyalab.trainlighting.vehicle.SurfaceExport;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

@Pseudo
@Mixin(targets="dev.rew1nd.sableschematicapi.tool.client.storage.BlueprintToolLocalFiles",remap=false)
abstract class SurfaceBlueprint {
    @ModifyVariable(method="save",at=@At("HEAD"),argsOnly=true,ordinal=0)
    private static byte[] omiya$save(byte[] data) throws java.io.IOException {
        return SurfaceExport.filter(data,SurfaceExport.blueprint);
    }
}
