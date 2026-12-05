package moe.plushie.armourers_workshop.core.skin.door;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;

import java.util.List;

/** Door side of the optional cable integration. Ports use the block positions of this vehicle. */
public interface IntegratedDoorEndpoint {
    List<String> doorGroupsAt(BlockPos port);
    void doorInput(BlockPos port, String group, Integer value);
    int doorClosedSignal(String group);
    default void doorConfigurationSaved(moe.plushie.armourers_workshop.core.skin.Skin skin) {}

    interface Cable {
        void publish(Level level, BlockPos port, String group, int value);
        void restore(Level level, BlockPos port, String group);
    }

    final class Connection {
        private Connection() {}
        private static volatile Cable cable;
    }

    static void connect(Cable cable) {
        Connection.cable = cable;
    }

    static void publish(Level level, BlockPos port, String group, int value) {
        Cable cable = Connection.cable;
        if (cable != null && !level.isClientSide()) cable.publish(level, port, group, value);
    }

    static void restore(Level level, BlockPos port, String group) {
        Cable cable = Connection.cable;
        if (cable != null && !level.isClientSide()) cable.restore(level, port, group);
    }
}
