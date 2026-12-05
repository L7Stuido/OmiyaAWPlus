package jp.omiyalab.trainlighting;

import jp.omiyalab.trainlighting.client.RoundLampSlider;
import moth.boxxed.panels.api.module.config.ModuleConfigValue;
import moth.boxxed.panels.api.module.config.gui.ConfigFrameBuilder;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;

public final class RoundLampOption extends ModuleConfigValue.DoubleValue {
    private final boolean logarithmic;

    private RoundLampOption(String id, double initial, double min, double max, boolean logarithmic) {
        super(id, initial, min, max);
        this.logarithmic = logarithmic;
        withValidator(v -> v != null && Double.isFinite(v) && v >= min && v <= max);
    }

    public static RoundLampOption brightness() {
        return new RoundLampOption("omiya_light_brightness", 1, 0.1, 100, true);
    }

    public static RoundLampOption beamAngle() {
        return beamAngle(false);
    }

    public static RoundLampOption beamAngle(boolean rotating) {
        double defaultAngle = rotating ? RoundLampSettings.DEFAULT_ROTOR_ANGLE : Math.toDegrees(Math.acos(-0.35));
        return new RoundLampOption("omiya_beam_angle", defaultAngle, 0, 180, false);
    }

    @Override
    public void load(CompoundTag tag, HolderLookup.Provider registries) {
        if (!tag.contains("value", Tag.TAG_ANY_NUMERIC)) return;
        double number = tag.getDouble("value");
        value = Double.isFinite(number) ? Math.clamp(number, min, max) : defaultValue;
    }

    public double sliderPosition() {
        return logarithmic ? Math.log(get() / min) / Math.log(max / min) : (get() - min) / (max - min);
    }

    public void setSliderPosition(double position) {
        if (!Double.isFinite(position)) return;
        double p = Math.clamp(position, 0, 1);
        double number = logarithmic ? min * Math.pow(max / min, p) : min + (max - min) * p;
        set(logarithmic ? Math.round(number * 100.0) / 100.0 : (double)Math.round(number));
    }

    @Override
    @OnlyIn(Dist.CLIENT)
    public void buildGuiFrame(ConfigFrameBuilder builder) {
        RoundLampSlider.addTo(builder, this, logarithmic);
    }
}
