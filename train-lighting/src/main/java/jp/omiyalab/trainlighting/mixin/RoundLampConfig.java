package jp.omiyalab.trainlighting.mixin;

import com.shanhaii.dashpanels.reverser.content.RedRotorLightModule;
import com.shanhaii.dashpanels.reverser.content.RoundLightModule;
import jp.omiyalab.trainlighting.RoundLampOption;
import jp.omiyalab.trainlighting.RoundLampSettings;
import moth.boxxed.panels.api.module.config.ModuleConfig;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = {RoundLightModule.class, RedRotorLightModule.class}, remap = false)
abstract class RoundLampConfig implements RoundLampSettings {
    @Unique private final RoundLampOption omiya$brightness = RoundLampOption.brightness();
    @Unique private final RoundLampOption omiya$beamAngle = RoundLampOption.beamAngle((Object)this instanceof RedRotorLightModule);

    @Inject(method = "createConfig", at = @At("HEAD"))
    private void omiya$addLightOptions(ModuleConfig.Builder builder, CallbackInfo ci) {
        builder.add(omiya$brightness);
        builder.add(omiya$beamAngle);
    }

    @Override public double omiyaLightBrightness() { return omiya$brightness.get(); }
    @Override public double omiyaBeamAngle() { return omiya$beamAngle.get(); }
}
