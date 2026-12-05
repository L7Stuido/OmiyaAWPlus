package jp.omiyalab.omiyadoors.block;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import net.neoforged.fml.ModList;

public final class DoorRange {
    public static final int METRES = 128;

    private DoorRange() {}

    public static boolean contains(Vec3 eye, Vec3 doorCenter) {
        return eye.distanceToSqr(doorCenter) <= METRES * METRES;
    }

    public static boolean canEdit(Player player, BlockPos pos) {
        var level = player.level();
        if (!level.hasChunkAt(pos) || !player.mayInteract(level, pos)) return false;
        return contains(player.getEyePosition(), worldCenter(level, pos.getCenter()));
    }

    public static Vec3 worldCenter(net.minecraft.world.level.Level level, Vec3 center) {
        return ModList.get().isLoaded("sable") ? SablePosition.worldCenter(level, center) : center;
    }

    private static final class SablePosition {
        static Vec3 worldCenter(net.minecraft.world.level.Level level, Vec3 center) {
            return dev.ryanhcode.sable.Sable.HELPER.projectOutOfSubLevel(level, center);
        }
    }
}
