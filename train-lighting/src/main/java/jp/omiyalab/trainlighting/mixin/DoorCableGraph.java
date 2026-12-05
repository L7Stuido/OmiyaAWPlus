package jp.omiyalab.trainlighting.mixin;

import edn.lakeopossmc.drivebysable.cable.CableNetworkManager;
import edn.lakeopossmc.drivebysable.cable.graph.CableNetworkNode.CableNetworkSink;
import jp.omiyalab.trainlighting.compat.VehicleDoorCable;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import java.util.Map;
import java.util.Set;

@Mixin(value=CableNetworkManager.class, remap=false)
abstract class DoorCableGraph implements VehicleDoorCable.Connections {
    @Shadow @Final private Map<Long, Set<?>> sinkReferences;

    public boolean omiya$hasInput(BlockPos port, String channel) {
        var refs = sinkReferences.get(port.asLong());
        if (refs != null) for (Object ref : refs) {
            if (channel.equals(((DoorCableSinkRef) ref).omiya$sinkChannel())) return true;
        }
        return false;
    }

    @Inject(method="isValidSinkChannel",at=@At("HEAD"),cancellable=true)
    private void omiya$sharedSink(Level level,BlockPos pos,String channel,CallbackInfoReturnable<Boolean> ci) {
        if (channel.startsWith(VehicleDoorCable.INPUT))
            ci.setReturnValue(VehicleDoorCable.groups(level,pos).contains(channel.substring(VehicleDoorCable.INPUT.length())));
    }
    @Inject(method="isValidChannel",at=@At("HEAD"),cancellable=true)
    private void omiya$sharedSource(Level level,BlockPos pos,String channel,CallbackInfoReturnable<Boolean> ci) {
        if (channel.startsWith(VehicleDoorCable.OUTPUT))
            ci.setReturnValue(VehicleDoorCable.groups(level,pos).contains(channel.substring(VehicleDoorCable.OUTPUT.length())));
    }

    // An active graph node omits zero inputs. Topology is authoritative even when power stays at zero.
    @Inject(method="applySignalToSink", at=@At("RETURN"))
    private void omiya$refresh(Level level, long source, String sourceChannel, CableNetworkSink sink,
                               int value, CallbackInfo ci) {
        if (sink.sinkChannel().startsWith(VehicleDoorCable.INPUT))
            VehicleDoorCable.receive(level, sink.blockPos(), sink.sinkChannel());
    }

    @Inject(method="getCurrentSignal", at=@At("HEAD"), cancellable=true)
    private void omiya$initialOutput(Level level, BlockPos port, String channel, CallbackInfoReturnable<Integer> ci) {
        if (!channel.startsWith(VehicleDoorCable.OUTPUT)) return;
        var parent = VehicleDoorCable.parent(level, port);
        String group = channel.substring(VehicleDoorCable.OUTPUT.length());
        ci.setReturnValue(parent != null && parent.doorGroupsAt(port).contains(group) ? parent.doorClosedSignal(group) : 0);
    }
}
