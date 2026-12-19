package jp.omiyalab.trainlighting.mixin;
import jp.omiyalab.trainlighting.LocalLights;

import net.irisshaders.iris.gl.sampler.SamplerHolder;
import net.irisshaders.iris.gl.texture.TextureType;
import net.irisshaders.iris.samplers.IrisSamplers;
import net.irisshaders.iris.targets.RenderTargets;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = IrisSamplers.class, remap = false)
abstract class IrisCabinSamplers {
    @Inject(method = "addCompositeSamplers", at = @At("TAIL"))
    private static void addFields(SamplerHolder samplers, RenderTargets targets, CallbackInfo ci) {
        for (int i=0; i<LocalLights.CABINS; i++) {
            int slot = i;
            samplers.addDynamicSampler(TextureType.TEXTURE_3D, () -> LocalLights.hullTexture(slot), null, "omiyaShell"+i);
            String legacy="omiyaField"+i;
            if (samplers.hasSampler(legacy))
                samplers.addDynamicSampler(TextureType.TEXTURE_3D, () -> LocalLights.texture(slot), null, legacy);
        }
        samplers.addDynamicSampler(TextureType.TEXTURE_2D, LocalLights::lightTexture, null, "omiyaLights");
        samplers.addDynamicSampler(TextureType.TEXTURE_2D, LocalLights::fixedLampTexture, null, "omiyaFixedRoundMaps");
        samplers.addDynamicSampler(TextureType.TEXTURE_3D, LocalLights::fieldAtlas, null, "omiyaCabinFields");
        samplers.addDynamicSampler(TextureType.TEXTURE_3D, LocalLights::windowTexture, null, "omiyaWindowAtlas");
        samplers.addDynamicSampler(TextureType.TEXTURE_2D, LocalLights::cabinTable, null, "omiyaCabinTable");
        samplers.addDynamicSampler(TextureType.TEXTURE_2D, LocalLights::doorTexture, null, "omiyaDoors");
        samplers.addDynamicSampler(TextureType.TEXTURE_2D, LocalLights::extraShellPoses, null, "omiyaExtraShellPoses");
        samplers.addDynamicSampler(TextureType.TEXTURE_2D, LocalLights::extraShellVoxels, null, "omiyaExtraShellVoxels");
        samplers.addDynamicSampler(TextureType.TEXTURE_2D, LocalLights::doorMeshes, null, "omiyaDoorMeshes");
        samplers.addDynamicSampler(TextureType.TEXTURE_2D, LocalLights::glassTexture, null, "omiyaGlass");
    }
}
