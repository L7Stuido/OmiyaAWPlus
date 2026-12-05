package jp.omiyalab.omiyadoors.block;

import com.mojang.serialization.MapCodec;
import jp.omiyalab.omiyadoors.animation.DoorCollision;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.level.pathfinder.PathComputationType;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

public final class ConfigurableDoorBlock extends BaseEntityBlock {
    public static final MapCodec<ConfigurableDoorBlock> CODEC = simpleCodec(ConfigurableDoorBlock::new);
    public static final DirectionProperty FACING = BlockStateProperties.HORIZONTAL_FACING;
    public static final BooleanProperty OPEN = BlockStateProperties.OPEN;
    public static final EnumProperty<CollisionSide> COLLISION_SIDE = EnumProperty.create("collision_side", CollisionSide.class);

    public ConfigurableDoorBlock(BlockBehaviour.Properties properties) {
        super(properties);
        // Missing properties in old chunks/blueprints resolve to this default, NOT the placement default.
        registerDefaultState(stateDefinition.any().setValue(FACING, Direction.NORTH).setValue(OPEN, false)
            .setValue(COLLISION_SIDE, CollisionSide.LEGACY));
    }

    /** The installed door assembly keeps its mass and mounting point throughout its travel. */
    public static BlockState massState(BlockState state) {
        return state.getBlock() instanceof ConfigurableDoorBlock && state.getValue(OPEN)
            ? state.setValue(OPEN, false) : state;
    }

    @Override
    protected MapCodec<? extends BaseEntityBlock> codec() {
        return CODEC;
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, OPEN, COLLISION_SIDE);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        Direction facing = context.getHorizontalDirection().getOpposite();
        return defaultBlockState().setValue(FACING, facing).setValue(COLLISION_SIDE, CollisionSide.fromDirection(facing));
    }

    @Override
    protected BlockState rotate(BlockState state, Rotation rotation) {
        return state.setValue(FACING, rotation.rotation().rotate(state.getValue(FACING)))
            .setValue(COLLISION_SIDE, state.getValue(COLLISION_SIDE).rotate(rotation));
    }

    @Override
    protected BlockState mirror(BlockState state, Mirror mirror) {
        return state.setValue(FACING, mirror.mirror(state.getValue(FACING)))
            .setValue(COLLISION_SIDE, state.getValue(COLLISION_SIDE).mirror(mirror));
    }

    @Override
    protected RenderShape getRenderShape(BlockState state) {
        return RenderShape.INVISIBLE;
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return baseShape(state);
    }

    @Override
    protected VoxelShape getCollisionShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        // Edge modes deliberately depend only on state, including in cached/BE-less physics queries.
        // Keep the legacy path and its cache behavior intact for existing doors.
        if (state.getValue(COLLISION_SIDE) != CollisionSide.LEGACY) {
            return state.getValue(OPEN) ? Shapes.empty() : baseShape(state);
        }
        if (level.getBlockEntity(pos) instanceof ConfigurableDoorBlockEntity door) {
            return DoorCollision.shape(door.definition(), state.getValue(FACING), door.linearProgress(0.0F));
        }
        return state.getValue(OPEN) ? Shapes.empty() : baseShape(state);
    }

    @Override
    protected VoxelShape getOcclusionShape(BlockState state, BlockGetter level, BlockPos pos) {
        return Shapes.empty();
    }

    @Override
    protected boolean isPathfindable(BlockState state, PathComputationType type) {
        return false;
    }

    private static VoxelShape baseShape(BlockState state) {
        return state.getValue(COLLISION_SIDE).outline(state.getValue(FACING));
    }

    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new ConfigurableDoorBlockEntity(pos, state);
    }

    @Override
    protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos,
                                               Player player, InteractionHand hand, BlockHitResult hit) {
        return interact(level, pos, player) ? ItemInteractionResult.sidedSuccess(level.isClientSide)
            : ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos,
                                                 Player player, BlockHitResult hit) {
        return interact(level, pos, player) ? InteractionResult.sidedSuccess(level.isClientSide) : InteractionResult.PASS;
    }

    private static boolean interact(Level level, BlockPos pos, Player player) {
        if (player.isShiftKeyDown()) return true;
        if (!(level.getBlockEntity(pos) instanceof ConfigurableDoorBlockEntity door)
            || !door.definition().activationMode().allowsManual()) return false;
        if (!level.isClientSide) door.toggleManual();
        return true;
    }

    @Override
    protected void onPlace(BlockState state, Level level, BlockPos pos, BlockState oldState, boolean movedByPiston) {
        super.onPlace(state, level, pos, oldState, movedByPiston);
        if (!level.isClientSide && level.getBlockEntity(pos) instanceof ConfigurableDoorBlockEntity door) {
            door.onRedstoneChanged();
        }
    }

    @Override
    protected void neighborChanged(BlockState state, Level level, BlockPos pos, Block neighborBlock,
                                   BlockPos neighborPos, boolean movedByPiston) {
        super.neighborChanged(state, level, pos, neighborBlock, neighborPos, movedByPiston);
        if (!level.isClientSide && level.getBlockEntity(pos) instanceof ConfigurableDoorBlockEntity door) {
            door.onRedstoneChanged();
        }
    }

    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state,
                                                                  BlockEntityType<T> type) {
        if (level.isClientSide || type != OmiyaDoorContent.CONFIGURABLE_DOOR_BE.get()) return null;
        return (tickLevel, tickPos, tickState, entity) -> ConfigurableDoorBlockEntity.serverTick(
            tickLevel, tickPos, tickState, (ConfigurableDoorBlockEntity) entity);
    }
}
