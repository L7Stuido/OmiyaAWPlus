package jp.omiyalab.trainlighting.compat;

import edn.lakeopossmc.drivebysable.cable.CableNetworkManager;
import moe.plushie.armourers_workshop.core.blockentity.SkinnableBlockEntity;
import moe.plushie.armourers_workshop.core.skin.door.IntegratedDoorEndpoint;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import java.util.List;

/** Loaded only when both the train workshop patch and DriveBySable are present. */
public final class VehicleDoorCable implements IntegratedDoorEndpoint.Cable {
    public static final String INPUT = "omiya.door.open/";
    public static final String OUTPUT = "omiya.door.closed/";

    public interface Connections {
        boolean omiya$hasInput(BlockPos port, String channel);
    }

    public static IntegratedDoorEndpoint parent(Level level, BlockPos port) {
        Object parent = level.getBlockEntity(port) instanceof SkinnableBlockEntity child ? child.getParent()
                : jp.omiyalab.trainlighting.vehicle.DoorOverlap.parent(level,port);
        return parent instanceof IntegratedDoorEndpoint endpoint ? endpoint : null;
    }

    public static List<String> groups(Level level, BlockPos port) {
        var parent = parent(level, port);
        return parent != null ? parent.doorGroupsAt(port) : List.of();
    }

    public static boolean receive(Level level, BlockPos port, String channel) {
        if (level.isClientSide() || !channel.startsWith(INPUT)) return false;
        var parent = parent(level, port);
        String group = channel.substring(INPUT.length());
        if (parent == null || !parent.doorGroupsAt(port).contains(group)) return false;
        var graph = CableNetworkManager.get(level);
        boolean connected = ((Connections)(Object)graph).omiya$hasInput(port, channel);
        Integer effective = connected ? Integer.valueOf(graph.getModuleSinkSignal(port, channel)) : null;
        parent.doorInput(port, group, effective);
        return true;
    }

    @Override
    public void restore(Level level, BlockPos port, String group) {
        receive(level, port, INPUT + group);
    }

    @Override
    public void publish(Level level, BlockPos port, String group, int value) {
        var graph = CableNetworkManager.get(level);
        if (graph.hasSinks(port, OUTPUT + group)) {
            graph.setSource(level, port, OUTPUT + group, value);
        }
    }
}
