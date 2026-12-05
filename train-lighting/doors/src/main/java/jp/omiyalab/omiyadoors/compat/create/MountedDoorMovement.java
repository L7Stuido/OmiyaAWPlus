package jp.omiyalab.omiyadoors.compat.create;

import java.lang.ref.WeakReference;
import com.simibubi.create.api.behaviour.movement.MovementBehaviour;
import com.simibubi.create.content.contraptions.Contraption;
import com.simibubi.create.content.contraptions.behaviour.MovementContext;
import com.simibubi.create.content.contraptions.elevator.ElevatorColumn;
import com.simibubi.create.content.contraptions.elevator.ElevatorColumn.ColumnCoords;
import com.simibubi.create.content.contraptions.elevator.ElevatorContraption;
import com.simibubi.create.content.decoration.slidingDoor.DoorControl;
import com.simibubi.create.content.decoration.slidingDoor.DoorControlBehaviour;
import com.simibubi.create.content.trains.entity.Carriage;
import com.simibubi.create.content.trains.entity.CarriageContraptionEntity;
import com.simibubi.create.content.trains.station.GlobalStation;
import com.simibubi.create.foundation.blockEntity.behaviour.BlockEntityBehaviour;
import jp.omiyalab.omiyadoors.animation.DoorDefinition;
import jp.omiyalab.omiyadoors.block.ConfigurableDoorBlock;
import jp.omiyalab.omiyadoors.block.OmiyaDoorContent;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Direction.AxisDirection;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate.StructureBlockInfo;
import net.minecraft.world.phys.Vec3;

public final class MountedDoorMovement implements MovementBehaviour {
    @Override
    public boolean mustTickWhileDisabled() {
        return true;
    }

    @Override
    public ItemStack canBeDisabledVia(MovementContext context) {
        return new ItemStack(OmiyaDoorContent.CONFIGURABLE_DOOR_ITEM.get());
    }

    @Override
    public void tick(MovementContext context) {
        StructureBlockInfo info = context.contraption.getBlocks().get(context.localPos);
        if (info == null || !info.state().hasProperty(ConfigurableDoorBlock.OPEN)) return;
        boolean open = info.state().getValue(ConfigurableDoorBlock.OPEN);
        if (!context.world.isClientSide()) tickOpen(context, open);
        else tickClient(context, open);
    }

    private static void tickClient(MovementContext context, boolean open) {
        try {
            Class.forName("jp.omiyalab.omiyadoors.compat.create.CreateDoorClient")
                .getDeclaredMethod("tick", MovementContext.class, boolean.class)
                .invoke(null, context, open);
        } catch (ReflectiveOperationException ignored) {
        }
    }

    private void tickOpen(MovementContext context, boolean currentlyOpen) {
        if (!definition(context).activationMode().usesRedstone()) return;
        boolean shouldOpen = shouldOpen(context);
        if (!shouldUpdate(context, shouldOpen) || currentlyOpen == shouldOpen) return;
        toggleDoor(context.localPos, context.contraption);
    }

    private static void toggleDoor(BlockPos pos, Contraption contraption) {
        StructureBlockInfo info = contraption.getBlocks().get(pos);
        if (info == null || !info.state().hasProperty(ConfigurableDoorBlock.OPEN)) return;
        BlockState newState = info.state().cycle(ConfigurableDoorBlock.OPEN);
        contraption.entity.setBlock(pos, new StructureBlockInfo(info.pos(), newState, info.nbt()));
        contraption.invalidateColliders();
    }

    private static boolean shouldUpdate(MovementContext context, boolean shouldOpen) {
        if (context.firstMovement && shouldOpen) return false;
        if (!context.data.contains("Open")) {
            context.data.putBoolean("Open", shouldOpen);
            return true;
        }
        boolean wasOpen = context.data.getBoolean("Open");
        context.data.putBoolean("Open", shouldOpen);
        return wasOpen != shouldOpen;
    }

    private boolean shouldOpen(MovementContext context) {
        if (context.disabled) return false;
        Contraption contraption = context.contraption;
        boolean canOpen = context.motion.length() < 1 / 128f && !contraption.entity.isStalled()
            || contraption instanceof ElevatorContraption elevator && elevator.arrived;
        if (!canOpen) {
            context.temporaryData = null;
            return false;
        }
        if (context.temporaryData instanceof WeakReference<?> ref && ref.get() instanceof DoorControlBehaviour controls
            && controls.blockEntity != null && !controls.blockEntity.isRemoved()) {
            return shouldOpenAt(controls, context);
        }
        context.temporaryData = null;
        DoorControlBehaviour doorControls = null;
        if (contraption instanceof ElevatorContraption elevator) {
            doorControls = getElevatorDoorControl(elevator, context);
        }
        if (context.contraption.entity instanceof CarriageContraptionEntity carriage) {
            doorControls = getTrainStationDoorControl(carriage, context);
        }
        if (doorControls == null) return false;
        context.temporaryData = new WeakReference<>(doorControls);
        return shouldOpenAt(doorControls, context);
    }

    private static boolean shouldOpenAt(DoorControlBehaviour controller, MovementContext context) {
        if (controller.mode == DoorControl.ALL) return true;
        if (controller.mode == DoorControl.NONE) return false;
        return controller.mode.matches(getDoorFacing(context));
    }

    private static DoorControlBehaviour getElevatorDoorControl(ElevatorContraption elevator, MovementContext context) {
        Integer currentTargetY = elevator.getCurrentTargetY(context.world);
        if (currentTargetY == null) return null;
        ColumnCoords columnCoords = elevator.getGlobalColumn();
        if (columnCoords == null) return null;
        ElevatorColumn column = ElevatorColumn.get(context.world, columnCoords);
        if (column == null) return null;
        return BlockEntityBehaviour.get(context.world, column.contactAt(currentTargetY), DoorControlBehaviour.TYPE);
    }

    private static DoorControlBehaviour getTrainStationDoorControl(CarriageContraptionEntity entity,
                                                                   MovementContext context) {
        Carriage carriage = entity.getCarriage();
        if (carriage == null || carriage.train == null) return null;
        GlobalStation station = carriage.train.getCurrentStation();
        if (station == null) return null;
        BlockPos stationPos = station.getBlockEntityPos();
        ResourceKey<Level> stationDim = station.getBlockEntityDimension();
        MinecraftServer server = context.world.getServer();
        if (server == null) return null;
        ServerLevel stationLevel = server.getLevel(stationDim);
        if (stationLevel == null || !stationLevel.isLoaded(stationPos)) return null;
        return BlockEntityBehaviour.get(stationLevel, stationPos, DoorControlBehaviour.TYPE);
    }

    private static Direction getDoorFacing(MovementContext context) {
        Direction stateFacing = context.state.getValue(ConfigurableDoorBlock.FACING);
        Direction originalFacing = Direction.get(AxisDirection.POSITIVE, stateFacing.getAxis());
        Vec3 center = context.contraption.bounds.getCenter();
        Vec3 diff = Vec3.atCenterOf(context.localPos)
            .add(Vec3.atLowerCornerOf(stateFacing.getNormal()).scale(-0.45f))
            .subtract(center);
        if (originalFacing.getAxis().choose(diff.x, diff.y, diff.z) < 0) {
            originalFacing = originalFacing.getOpposite();
        }
        Vec3 directionVec = context.rotation.apply(Vec3.atLowerCornerOf(originalFacing.getNormal()));
        return Direction.getNearest(directionVec.x, directionVec.y, directionVec.z);
    }

    private static DoorDefinition definition(MovementContext context) {
        CompoundTag nbt = context.blockEntityData;
        if (nbt == null) return DoorDefinition.DEFAULT;
        return DoorDefinition.load(nbt.getCompound("DoorDefinition"));
    }
}
