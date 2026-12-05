package jp.omiyalab.omiyadoors.network;

import jp.omiyalab.omiyadoors.animation.DoorCollision;
import jp.omiyalab.omiyadoors.animation.DoorDefinition;
import jp.omiyalab.omiyadoors.block.CollisionSide;
import jp.omiyalab.omiyadoors.block.ConfigurableDoorBlock;
import jp.omiyalab.omiyadoors.block.ConfigurableDoorBlockEntity;
import jp.omiyalab.omiyadoors.block.DoorRange;
import jp.omiyalab.omiyadoors.block.OmiyaDoorContent;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/** One server-thread transaction for both the small and chunked editor submissions. */
public final class DoorEditRequest {
    private static final String COLLISION_EDIT = "CollisionEdit";

    private DoorEditRequest() {}

    public static CompoundTag encode(DoorDefinition definition, CollisionSide expected, CollisionSide requested) {
        CompoundTag tag = definition.save();
        if (expected != requested) {
            CompoundTag edit = new CompoundTag();
            edit.putString("Expected", expected.getSerializedName());
            edit.putString("Side", requested.getSerializedName());
            tag.put(COLLISION_EDIT, edit);
        }
        return tag;
    }

    /** Old submissions omit the edit and preserve the authoritative block state. */
    public static CollisionSide requestedSide(CompoundTag tag, CollisionSide current) {
        if (!tag.contains(COLLISION_EDIT)) return current;
        if (!tag.contains(COLLISION_EDIT, Tag.TAG_COMPOUND)) throw new IllegalArgumentException("Invalid collision edit");
        CompoundTag edit = tag.getCompound(COLLISION_EDIT);
        CollisionSide expected = CollisionSide.parse(edit.getString("Expected"));
        CollisionSide requested = CollisionSide.parse(edit.getString("Side"));
        if (expected != current) throw new IllegalStateException("Collision side changed since the editor opened");
        return requested;
    }

    public static void apply(ServerPlayer player, BlockPos pos, CompoundTag tag) {
        var level = player.serverLevel();
        if (!DoorRange.canEdit(player, pos)
            || !level.getBlockState(pos).is(OmiyaDoorContent.CONFIGURABLE_DOOR.get())
            || !(level.getBlockEntity(pos) instanceof ConfigurableDoorBlockEntity door)) {
            reject(player, "door_unavailable");
            return;
        }
        DoorDefinition definition = DoorDefinition.load(tag);
        if (!definition.validForNetwork()) {
            reject(player, "invalid_definition");
            return;
        }
        BlockState state = level.getBlockState(pos);
        CollisionSide current = state.getValue(ConfigurableDoorBlock.COLLISION_SIDE);
        CollisionSide requested;
        try {
            requested = requestedSide(tag, current);
        } catch (IllegalStateException stale) {
            reject(player, "collision_changed");
            return;
        } catch (IllegalArgumentException invalid) {
            reject(player, "invalid_definition");
            return;
        }
        if (requested != current) {
            // Also check an open door's future closed shape: do not arm a new wall inside an entity.
            VoxelShape occupied = requested.outline(state.getValue(ConfigurableDoorBlock.FACING));
            if (requested == CollisionSide.LEGACY) {
                occupied = Shapes.or(occupied, DoorCollision.shape(definition,
                    state.getValue(ConfigurableDoorBlock.FACING), 0), DoorCollision.shape(definition,
                    state.getValue(ConfigurableDoorBlock.FACING), door.linearProgress(0)));
            }
            for (AABB box : occupied.toAabbs()) {
                // Sable's entity getter projects this storage-coordinate query into world space.
                if (!level.getEntities((Entity) null, box.move(pos), entity -> entity.isAlive() && !entity.isSpectator()
                    && (entity instanceof LivingEntity || entity.canBeCollidedWith())).isEmpty()) {
                    reject(player, "collision_occupied");
                    return;
                }
            }
            // A real block-state update also notifies Sable's block/physics update hooks.
            if (!level.setBlock(pos, state.setValue(ConfigurableDoorBlock.COLLISION_SIDE, requested), Block.UPDATE_ALL)) {
                reject(player, "door_unavailable");
                return;
            }
        }
        DoorAssetIndex.put(definition);
        door.setDefinition(definition);
        player.displayClientMessage(Component.translatable("message.omiyadoors.saved"), true);
    }

    private static void reject(ServerPlayer player, String reason) {
        player.displayClientMessage(Component.translatable("message.omiyadoors." + reason), true);
    }
}
