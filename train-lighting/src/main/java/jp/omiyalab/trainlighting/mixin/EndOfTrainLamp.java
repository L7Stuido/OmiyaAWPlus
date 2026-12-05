package jp.omiyalab.trainlighting.mixin;

import com.shanhaii.dashpanels.reverser.content.EOTControllerModule;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(value=EOTControllerModule.class,remap=false)
public interface EndOfTrainLamp {
    @Invoker("lampColor") int omiyaLampColor();
}
