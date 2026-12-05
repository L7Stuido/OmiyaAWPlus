package jp.omiyalab.trainlighting.mixin;

import com.shanhaii.dashpanels.reverser.content.StatusIndicatorModule;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(value=StatusIndicatorModule.class,remap=false)
public interface StatusLamp {
    @Invoker("isLit") boolean omiyaLampLit();
}
