package jp.omiyalab.trainlighting.mixin;

import com.shanhaii.dashpanels.reverser.content.ElectronicDisplayModule;
import com.shanhaii.dashpanels.reverser.content.electronic.ElectronicDisplayScreen;
import jp.omiyalab.trainlighting.ExternalLightSettings;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = ElectronicDisplayScreen.class, remap = false)
abstract class ElectronicDisplayExternalLight extends Screen {
    @Shadow @Final private ElectronicDisplayModule module;

    protected ElectronicDisplayExternalLight(Component title) {
        super(title);
    }

    // The dedicated display editor builds its form by hand and saves the module's normal config on close.
    @Inject(method = "init", at = @At("HEAD"))
    private void omiya$addExternalLightButton(CallbackInfo ci) {
        var option = ((ExternalLightSettings) module).omiyaExternalLightOption();
        int left = (width - 420) / 2;
        int top = (height - 320) / 2;
        addRenderableWidget(CycleButton.onOffBuilder(option.get()).create(left + 268, top + 2, 144, 18,
                option.getName(), (button, value) -> option.set(value)));
    }
}
