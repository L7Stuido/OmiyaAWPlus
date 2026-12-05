package jp.omiyalab.trainlighting.mixin;

import com.shanhaii.dashpanels.reverser.content.*;
import jp.omiyalab.trainlighting.ExternalLightSettings;
import moth.boxxed.panels.api.module.config.ModuleConfigValue.BooleanValue;
import moth.boxxed.panels.content.modules.IndicatorBulbModule;
import moth.boxxed.panels.content.modules.SevenSegmentModule;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

@Mixin(value = {
        IndicatorBulbModule.class, SevenSegmentModule.class, RoundLightModule.class, RedRotorLightModule.class,
        StatusIndicatorModule.class, MRIndicatorModule.class, TrainControlModule.class,
        ElectronicDisplayModule.class, SpeedometerModule.class, DualSpeedometerModule.class,
        DualPressureMeterModule.class, DualIndicatorModule.class, EOTControllerModule.class
}, remap = false)
abstract class PanelLampExternalLight implements ExternalLightSettings {
    @Unique private final BooleanValue omiya$externalLight = new BooleanValue(OPTION_ID, false);

    @Override public BooleanValue omiyaExternalLightOption() {
        return omiya$externalLight;
    }
}
