package jp.omiyalab.trainlighting;

import moth.boxxed.panels.api.module.config.ModuleConfigValue.BooleanValue;

/** Per-module wrench setting for lighting other physics bodies in independent mode. */
public interface ExternalLightSettings {
    String OPTION_ID = "omiya_external_light";

    BooleanValue omiyaExternalLightOption();

    static boolean enabled(Object module) {
        return module instanceof ExternalLightSettings settings && settings.omiyaExternalLightOption().get();
    }
}
