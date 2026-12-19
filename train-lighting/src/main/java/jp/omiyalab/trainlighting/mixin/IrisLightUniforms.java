package jp.omiyalab.trainlighting.mixin;
import jp.omiyalab.trainlighting.LocalLights;
import moe.plushie.armourers_workshop.core.entity.SeatEntity;
import net.minecraft.client.Minecraft;

import net.irisshaders.iris.gl.uniform.UniformHolder;
import net.irisshaders.iris.gl.uniform.UniformUpdateFrequency;
import net.irisshaders.iris.shaderpack.properties.PackDirectives;
import net.irisshaders.iris.uniforms.CommonUniforms;
import net.irisshaders.iris.uniforms.FrameUpdateNotifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = CommonUniforms.class, remap = false)
abstract class IrisLightUniforms {
    @Inject(method = "generalCommonUniforms", at = @At("TAIL"))
    private static void addLocalLights(UniformHolder uniforms, FrameUpdateNotifier notifier, PackDirectives directives, CallbackInfo ci) {
        uniforms.uniform1i(UniformUpdateFrequency.PER_FRAME, "omiyaSeatView", () -> {
            var mc = Minecraft.getInstance();
            return mc.player != null && mc.getCameraEntity() == mc.player && mc.options.getCameraType().isFirstPerson()
                    && mc.player.getVehicle() instanceof SeatEntity ? 1 : 0;
        });
        for (int i = 0; i < LocalLights.CABINS; i++) {
            int slot = i;
            uniforms.uniformMatrix(UniformUpdateFrequency.PER_FRAME, "omiyaGrid"+i, () -> LocalLights.grid(slot));
            uniforms.uniform1i(UniformUpdateFrequency.PER_FRAME, "omiyaShellOwner"+i, () -> LocalLights.shellOwner(slot));
            uniforms.uniform1i(UniformUpdateFrequency.PER_FRAME, "omiyaDz"+i, () -> LocalLights.dz(slot));
            uniforms.uniformMatrix(UniformUpdateFrequency.PER_FRAME, "omiyaPrevious"+i, () -> LocalLights.previous(slot));
            uniforms.uniformMatrix(UniformUpdateFrequency.PER_FRAME, "omiyaCabin"+i, () -> LocalLights.matrix(slot));
        }
        // The shader walks the complete dynamically sized light table. The six
        // legacy uniforms below remain only for older AW shader packs.
        uniforms.uniform1i(UniformUpdateFrequency.PER_FRAME, "omiyaLightCount", LocalLights::lightCount);
        uniforms.uniform1i(UniformUpdateFrequency.PER_FRAME, "omiyaProjectionCount", LocalLights::projectionCount);
        uniforms.uniform1i(UniformUpdateFrequency.PER_FRAME, "omiyaWorldLightCount", LocalLights::worldLightCount);
        uniforms.uniform1i(UniformUpdateFrequency.PER_FRAME, "omiyaGridEnabled", LocalLights::gridEnabled);
        uniforms.uniform3f(UniformUpdateFrequency.PER_FRAME, "omiyaTableOffset", LocalLights::tableOffset);
        uniforms.uniform3f(UniformUpdateFrequency.PER_FRAME, "omiyaFieldCamera", LocalLights::fieldCamera);
        uniforms.uniform1i(UniformUpdateFrequency.PER_FRAME, "omiyaBodyTableBase", LocalLights::bodyTableBase);
        uniforms.uniform1i(UniformUpdateFrequency.PER_FRAME, "omiyaLightOwnerBase", LocalLights::lightOwnerBase);
        uniforms.uniform1i(UniformUpdateFrequency.PER_FRAME, "omiyaCabinCount", LocalLights::cabinCount);
        uniforms.uniform1i(UniformUpdateFrequency.PER_FRAME, "omiyaDoorCount", LocalLights::doorCount);
        uniforms.uniformMatrix(UniformUpdateFrequency.PER_FRAME, "omiyaChangedDoorLights", LocalLights::changedDoorLights);
        uniforms.uniform1i(UniformUpdateFrequency.PER_FRAME, "omiyaSunDoorCount", LocalLights::sunDoorCount);
        uniforms.uniform3f(UniformUpdateFrequency.PER_FRAME, "omiyaSunDoorMin", LocalLights::sunDoorMin);
        uniforms.uniform3f(UniformUpdateFrequency.PER_FRAME, "omiyaSunDoorMax", LocalLights::sunDoorMax);
        uniforms.uniform1i(UniformUpdateFrequency.PER_FRAME, "omiyaExtraShellCount", LocalLights::extraShellCount);
        uniforms.uniform1i(UniformUpdateFrequency.PER_FRAME, "omiyaGlassCount", LocalLights::glassCount);
        uniforms.uniform1i(UniformUpdateFrequency.PER_FRAME, "omiyaShellLodAvailable", () -> 1);
        // Previous AW shader packs declare six individual uniforms.
        for (int i = 0; i < 6; i++) {
            int slot = i;
            uniforms.uniform4f(UniformUpdateFrequency.PER_FRAME, "omiyaLamp"+i, () -> LocalLights.get(slot).position());
            uniforms.uniform4f(UniformUpdateFrequency.PER_FRAME, "omiyaColor"+i, () -> LocalLights.get(slot).color());
            uniforms.uniform4f(UniformUpdateFrequency.PER_FRAME, "omiyaBeam"+i, () -> LocalLights.get(slot).beam());
        }
    }
}
