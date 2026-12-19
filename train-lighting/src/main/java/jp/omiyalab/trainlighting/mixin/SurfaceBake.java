package jp.omiyalab.trainlighting.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import jp.omiyalab.trainlighting.vehicle.SurfaceMaterial;
import org.spongepowered.asm.mixin.Mixin;
import moe.plushie.armourers_workshop.core.skin.Skin;
import moe.plushie.armourers_workshop.core.client.bake.BakedSkin;
import moe.plushie.armourers_workshop.core.client.bake.SkinBakery;
import moe.plushie.armourers_workshop.api.core.IResultHandler;

@Mixin(value=SkinBakery.class,remap=false)
abstract class SurfaceBake {
    @WrapMethod(method="bakeSkin")
    private void omiya$bake(String id,Skin skin,IResultHandler<BakedSkin> callback,Operation<Void> original) {
        try {
            SurfaceMaterial.begin(skin);
        } catch (RuntimeException failure) {
            // Optional weather metadata must not prevent AW from baking the skin.
            System.getLogger("OmiyaAWPlus").log(System.Logger.Level.WARNING,
                    "Could not classify weather surfaces for " + id, failure);
        }
        try {
            original.call(id,skin,callback);
        } finally {
            SurfaceMaterial.end();
        }
    }
}
