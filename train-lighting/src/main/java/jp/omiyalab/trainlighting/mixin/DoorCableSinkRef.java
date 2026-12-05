package jp.omiyalab.trainlighting.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(targets="edn.lakeopossmc.drivebysable.cable.CableNetworkManager$SinkReference", remap=false)
public interface DoorCableSinkRef {
    @Accessor("sinkChannel") String omiya$sinkChannel();
}
