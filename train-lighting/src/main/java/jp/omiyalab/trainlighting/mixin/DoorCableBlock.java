package jp.omiyalab.trainlighting.mixin;

import edn.lakeopossmc.drivebysable.cable.CableNetworkManager;
import edn.lakeopossmc.drivebysable.cable.ModuleSinkTarget;
import edn.lakeopossmc.drivebysable.cable.MultiChannelCableSource;
import edn.lakeopossmc.drivebysable.cable.SubTargetCableEndpoint;
import edn.lakeopossmc.drivebysable.util.CableOutlineBox;
import jp.omiyalab.trainlighting.compat.VehicleDoorCable;
import jp.omiyalab.trainlighting.vehicle.PlacedDoors;
import jp.omiyalab.trainlighting.vehicle.VehicleDoorModel.Port;
import moe.plushie.armourers_workshop.core.block.SkinnableBlock;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import java.util.List;

@Mixin(value=SkinnableBlock.class, remap=false)
abstract class DoorCableBlock implements ModuleSinkTarget, MultiChannelCableSource, SubTargetCableEndpoint {
    @Unique private static List<Port> omiya$ports(Level level, BlockPos pos) {
        var vehicle = PlacedDoors.at(level, pos);
        return vehicle == null ? List.of() : vehicle.portBoxes(pos);
    }

    @Unique private static List<String> omiya$groups(Level level, BlockPos pos, String target) {
        if (target == null) return VehicleDoorCable.groups(level, pos);
        for (var port : omiya$ports(level, pos)) if (port.door().equals(target)) return port.groups();
        return List.of();
    }

    public List<String> cable$getSinkChannels(Level level, BlockPos pos) {
        return cable$getSinkChannels(level, pos, null);
    }

    public List<String> cable$getSinkChannels(Level level, BlockPos pos, String target) {
        return omiya$groups(level, pos, target).stream().map(VehicleDoorCable.INPUT::concat).toList();
    }

    public List<String> cable$getChannels(Level level, BlockPos pos) {
        return cable$getChannels(level, pos, null);
    }

    public List<String> cable$getChannels(Level level, BlockPos pos, String target) {
        var groups = omiya$groups(level, pos, target);
        if (target == null && groups.isEmpty()) return List.of(CableNetworkManager.WORLD_CHANNEL);
        return groups.stream().map(VehicleDoorCable.OUTPUT::concat).toList();
    }

    public String cable$nextChannel(Level level, BlockPos pos, String current, boolean forward) {
        return cable$nextChannel(level, pos, null, current, forward);
    }

    public String cable$nextChannel(Level level, BlockPos pos, String target, String current, boolean forward) {
        var channels = cable$getChannels(level, pos, target);
        if (channels.isEmpty()) return null;
        int index = channels.indexOf(current);
        return channels.get(index < 0 ? 0 : Math.floorMod(index + (forward ? 1 : -1), channels.size()));
    }

    public boolean cable$applySinkSignal(Level level, BlockPos pos, String channel, int signal) {
        return VehicleDoorCable.receive(level, pos, channel);
    }

    public String cable$pickSubTarget(Level level, BlockPos pos, Player player) {
        var vehicle = PlacedDoors.at(level, pos);
        var hit = vehicle == null ? null : vehicle.pickPort(pos, player);
        return hit == null ? null : hit.door();
    }

    public List<String> cable$getSubTargets(Level level, BlockPos pos) {
        return omiya$ports(level, pos).stream().map(Port::door).toList();
    }

    public String cable$subTargetForChannel(Level level, BlockPos pos, String channel) {
        String group;
        if (channel.startsWith(VehicleDoorCable.INPUT)) group = channel.substring(VehicleDoorCable.INPUT.length());
        else if (channel.startsWith(VehicleDoorCable.OUTPUT)) group = channel.substring(VehicleDoorCable.OUTPUT.length());
        else return null;
        for (var port : omiya$ports(level, pos)) if (port.groups().contains(group)) return port.door();
        return null;
    }

    public boolean cable$isSourceSubTarget(Level level, BlockPos pos, String target) {
        return target != null && !omiya$groups(level, pos, target).isEmpty();
    }

    public boolean cable$isSinkSubTarget(Level level, BlockPos pos, String target) {
        return cable$isSourceSubTarget(level, pos, target);
    }

    public List<CableOutlineBox> cable$getSubTargetOutline(Level level, BlockPos pos, String target) {
        for (var port : omiya$ports(level, pos))
            if (port.door().equals(target)) return List.of(CableOutlineBox.of(port.box()));
        return List.of();
    }
}
