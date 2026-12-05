package jp.omiyalab.trainlighting.mixin;

import jp.omiyalab.trainlighting.ExternalLightSettings;
import moth.boxxed.panels.api.module.Module;
import moth.boxxed.panels.api.module.config.ModuleConfig;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = Module.class, remap = false)
abstract class PanelLampWrenchConfig {
    // compileConfig dispatches to overrides and inherited createConfig implementations alike.
    @ModifyArg(method = "compileConfig", at = @At(value = "INVOKE",
            target = "Lmoth/boxxed/panels/api/module/Module;createConfig(Lmoth/boxxed/panels/api/module/config/ModuleConfig$Builder;)V"), index = 0)
    private ModuleConfig.Builder omiya$addExternalLight(ModuleConfig.Builder builder) {
        if (this instanceof ExternalLightSettings settings) builder.add(settings.omiyaExternalLightOption());
        return builder;
    }

    @Inject(method = "loadData", at = @At("HEAD"))
    private void omiya$readLegacyLight(CompoundTag tag, HolderLookup.Provider registries, CallbackInfoReturnable<Boolean> ci) {
        // DashPanels skips missing keys when reloading into an existing module.
        if (this instanceof ExternalLightSettings settings && !tag.getCompound("config").contains(ExternalLightSettings.OPTION_ID)) {
            settings.omiyaExternalLightOption().set(false);
        }
    }
}
