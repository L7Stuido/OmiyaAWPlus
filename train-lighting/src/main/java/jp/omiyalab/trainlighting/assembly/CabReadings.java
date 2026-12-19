package jp.omiyalab.trainlighting.assembly;

import com.shanhaii.dashpanels.reverser.content.CouplingPanels;
import com.shanhaii.dashpanels.reverser.content.TrainControlModule;
import com.shanhaii.dashpanels.reverser.traction.PhysicalTraction;
import com.shanhaii.omiyadashpanels.instrument.Instruments;
import moth.boxxed.panels.api.panel.AbstractPanelBlockEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;

/** Publish local speed and world time on the explicitly configured desk only. */
public final class CabReadings {
    private CabReadings() {}

    public static void update(ServerLevel level, BlockPos root, CompoundTag mounts) {
        var desk = panel(level,root,mounts.getLong("Master"));
        if (desk == null) return;
        TrainControlModule master = null;
        for (var module : desk.getModules().values()) {
            if (module instanceof TrainControlModule controller) {
                master = controller;
                break;
            }
        }
        if (master == null) return;
        double speed = instrumentSpeed(master);
        double hour = Math.floorMod(level.getDayTime()+6000,12000)/1000.0;
        for (long offset : mounts.getLongArray("GaugePanels")) {
            var panel = panel(level,root,offset);
            if (panel == null) continue;
            Instruments.Receiver dirty = null;
            for (var module : panel.getModules().values()) {
                if (!(module instanceof Instruments.Receiver receiver)) continue;
                var state = receiver.instrument();
                if (state.definition == null) continue;
                var channels = state.definition.channels;
                for (int i=0; i<channels.size(); i++) {
                    var channel = channels.get(i);
                    double reading = switch (channel.source) {
                        case "SPEED" -> speed;
                        case "HOUR" -> Math.floor(hour*60)/60;
                        case "MINUTE" -> Math.floor(hour*60)%60;
                        default -> Double.NaN;
                    };
                    if (!Double.isFinite(reading) || channel.max <= channel.min) continue;
                    double previous = state.values[i];
                    receiver.setNormalizedValue(channel.name,(reading-channel.min)/(channel.max-channel.min));
                    if (previous != state.values[i]) dirty = receiver;
                }
            }
            if (dirty != null) CouplingPanels.sync(dirty);
        }
    }

    private static final java.lang.reflect.Method SPEED = speedMethod();
    private static java.lang.reflect.Method speedMethod() {
        try {
            return PhysicalTraction.class.getMethod("instrumentSpeedKmh",TrainControlModule.class);
        } catch (NoSuchMethodException olderAddon) {
            return null;
        }
    }

    private static double instrumentSpeed(TrainControlModule master) {
        if (SPEED == null) return Math.abs(PhysicalTraction.status(master).speedKmh());
        try {
            return ((Number)SPEED.invoke(null,master)).doubleValue();
        } catch (ReflectiveOperationException error) {
            throw new IllegalStateException(error);
        }
    }

    private static AbstractPanelBlockEntity panel(ServerLevel level,BlockPos root,long offset) {
        var delta = BlockPos.of(offset);
        if (delta.distManhattan(BlockPos.ZERO)>384) return null;
        var pos = root.offset(delta);
        return level.hasChunkAt(pos) && level.getBlockEntity(pos) instanceof AbstractPanelBlockEntity panel
                ? panel : null;
    }
}
