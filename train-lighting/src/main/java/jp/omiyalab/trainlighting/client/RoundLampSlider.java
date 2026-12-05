package jp.omiyalab.trainlighting.client;

import java.util.Locale;
import jp.omiyalab.trainlighting.RoundLampOption;
import moth.boxxed.panels.api.module.config.ModuleConfigValue;
import moth.boxxed.panels.api.module.config.gui.ConfigFrameBuilder;
import moth.boxxed.panels.api.module.config.gui.widgets.ConfigFrameWidget;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.network.chat.Component;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;

@OnlyIn(Dist.CLIENT)
public final class RoundLampSlider extends AbstractSliderButton
        implements ConfigFrameWidget<Double, ModuleConfigValue.DoubleValue> {
    private final RoundLampOption option;
    private final boolean brightness;
    private final ModuleConfigValue.ValueChangedListener<Double> listener;

    public static void addTo(ConfigFrameBuilder builder, RoundLampOption option, boolean brightness) {
        builder.addWidget(new RoundLampSlider(option, brightness));
        builder.nextRow().addLabel(Component.translatable("module_config.value." + option.getId() + ".hint"));
    }

    private RoundLampSlider(RoundLampOption option, boolean brightness) {
        super(0, 0, 120, 16, Component.empty(), option.sliderPosition());
        this.option = option;
        this.brightness = brightness;
        this.listener = (oldValue, newValue) -> {
            value = option.sliderPosition();
            updateMessage();
        };
        option.addChangeListener(listener);
        updateMessage();
    }

    @Override
    public void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.renderWidget(graphics, mouseX, mouseY, partialTick);
    }

    @Override
    protected void updateMessage() {
        setMessage(Component.literal(String.format(Locale.ROOT, brightness ? "%.2f×" : "%.1f°", option.get())));
    }

    @Override
    protected void applyValue() {
        option.setSliderPosition(value);
    }

    @Override
    public void onRemove() {
        option.removeChangeListener(listener);
    }
}
