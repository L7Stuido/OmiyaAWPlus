package jp.omiyalab.trainlighting.mixin;

import java.util.function.Function;
import net.irisshaders.iris.layer.BufferSourceWrapper;
import net.minecraft.client.renderer.RenderType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(value=BufferSourceWrapper.class,remap=false)
public interface IrisBufferLayers {
    @Accessor("typeChanger")
    Function<RenderType,RenderType> omiya$typeChanger();
}
