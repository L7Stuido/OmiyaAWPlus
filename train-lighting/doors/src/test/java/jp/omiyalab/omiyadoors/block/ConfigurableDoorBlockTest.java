package jp.omiyalab.omiyadoors.block;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.RegistrationInfo;
import net.minecraft.core.registries.Registries;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.NbtOps;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.CollisionContext;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ConfigurableDoorBlockTest {
    private static ConfigurableDoorBlock door;
    private static MappedRegistry<Block> registry;

    @BeforeAll
    static void bootstrap() {
        net.neoforged.fml.loading.LoadingModList.of(java.util.List.of(), java.util.List.of(),
            java.util.List.of(), java.util.List.of(), java.util.Map.of());
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        // Match the mod-registration phase in this isolated test JVM.
        registry = (MappedRegistry<Block>) BuiltInRegistries.BLOCK;
        registry.unfreeze();
        door = new ConfigurableDoorBlock(BlockBehaviour.Properties.of().noOcclusion());
        registry.register(ResourceKey.create(Registries.BLOCK,
            ResourceLocation.fromNamespaceAndPath("omiyadoors", "configurable_door")), door, RegistrationInfo.BUILT_IN);
        registry.freeze();
    }

    private static CompoundTag savedState(Direction facing, boolean open, CollisionSide side) {
        CompoundTag tag = new CompoundTag();
        tag.putString("Name", "omiyadoors:configurable_door");
        CompoundTag properties = new CompoundTag();
        properties.putString("facing", facing.getSerializedName());
        properties.putString("open", Boolean.toString(open));
        if (side != null) properties.putString("collision_side", side.getSerializedName());
        tag.put("Properties", properties);
        return tag;
    }

    @Test
    void oldChunkAndBlueprintStatesKeepLegacyFacingAndOpenFlag() {
        for (Direction facing : Direction.Plane.HORIZONTAL) {
            for (boolean open : new boolean[] {false, true}) {
                BlockState loaded = NbtUtils.readBlockState(registry.asLookup(), savedState(facing, open, null));
                assertSame(door, loaded.getBlock());
                assertEquals(CollisionSide.LEGACY, loaded.getValue(ConfigurableDoorBlock.COLLISION_SIDE));
                assertEquals(facing, loaded.getValue(ConfigurableDoorBlock.FACING));
                assertEquals(open, loaded.getValue(ConfigurableDoorBlock.OPEN));
                BlockState paletteLoaded = BlockState.CODEC.parse(NbtOps.INSTANCE, savedState(facing, open, null)).getOrThrow();
                assertEquals(loaded, paletteLoaded, "chunk palette codec must also use the legacy default");
            }
        }
    }

    @Test
    void savedSidesSurviveReloadIndependentlyOfModelFacing() {
        for (CollisionSide side : CollisionSide.values()) {
            BlockState loaded = NbtUtils.readBlockState(registry.asLookup(), savedState(Direction.WEST, true, side));
            assertEquals(side, loaded.getValue(ConfigurableDoorBlock.COLLISION_SIDE));
            assertEquals(Direction.WEST, loaded.getValue(ConfigurableDoorBlock.FACING));
            assertTrue(loaded.getValue(ConfigurableDoorBlock.OPEN));
            assertEquals(loaded, NbtUtils.readBlockState(registry.asLookup(), NbtUtils.writeBlockState(loaded)));
            var encoded = BlockState.CODEC.encodeStart(NbtOps.INSTANCE, loaded).getOrThrow();
            assertEquals(loaded, BlockState.CODEC.parse(NbtOps.INSTANCE, encoded).getOrThrow());
        }
    }

    @Test
    void allSidesKeepAnOutlineWhenOpenAndHaveConsistentCachedCollision() {
        for (CollisionSide side : CollisionSide.values()) {
            BlockState closed = door.defaultBlockState().setValue(ConfigurableDoorBlock.COLLISION_SIDE, side);
            BlockState open = closed.setValue(ConfigurableDoorBlock.OPEN, true);
            closed.initCache();
            open.initCache();
            assertEquals(side.outline(Direction.NORTH).bounds(), closed.getCollisionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO).bounds());
            assertTrue(open.getCollisionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO).isEmpty());
            assertFalse(open.getShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO).isEmpty());
            assertEquals(closed.getShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO).bounds(),
                open.getShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO).bounds());
            if (side != CollisionSide.LEGACY) {
                assertTrue(open.getCollisionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO, CollisionContext.empty()).isEmpty());
            }
        }
    }

    @Test
    void openMassUsesTheInstalledDoorButPlayersCanPassThrough() {
        for (var side : CollisionSide.values()) {
            var closed = door.defaultBlockState().setValue(ConfigurableDoorBlock.COLLISION_SIDE, side);
            var open = closed.setValue(ConfigurableDoorBlock.OPEN, true);
            assertSame(closed, ConfigurableDoorBlock.massState(open));
            assertSame(closed, ConfigurableDoorBlock.massState(closed));
            open.initCache();
            assertTrue(open.getCollisionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO).isEmpty());
        }
        var air = net.minecraft.world.level.block.Blocks.AIR.defaultBlockState();
        assertSame(air, ConfigurableDoorBlock.massState(air));
    }

    @Test
    void rangeIncludes128MetresFromTheBlockCenter() {
        var center = new net.minecraft.world.phys.Vec3(10.5, 64.5, -1.5);
        assertTrue(DoorRange.contains(center.add(0,0,128), center));
        assertFalse(DoorRange.contains(center.add(0,0,128.001), center));
        assertFalse(DoorRange.contains(center.add(100,0,100), center));
    }

    @Test
    void edgeBoxesOccupyExactlyThreeSixteenthsAtTheChosenBoundary() {
        assertEquals(new AABB(0, 0, 0, 1, 1, 3.0 / 16), CollisionSide.NORTH.outline(Direction.WEST).bounds());
        assertEquals(new AABB(13.0 / 16, 0, 0, 1, 1, 1), CollisionSide.EAST.outline(Direction.SOUTH).bounds());
        assertEquals(new AABB(0, 0, 13.0 / 16, 1, 1, 1), CollisionSide.SOUTH.outline(Direction.EAST).bounds());
        assertEquals(new AABB(0, 0, 0, 3.0 / 16, 1, 1), CollisionSide.WEST.outline(Direction.NORTH).bounds());
    }

    @Test
    void blueprintRotationTransformsBothIndependentDirectionsAndKeepsOpenFlag() {
        BlockState original = door.defaultBlockState().setValue(ConfigurableDoorBlock.FACING, Direction.EAST)
            .setValue(ConfigurableDoorBlock.COLLISION_SIDE, CollisionSide.NORTH).setValue(ConfigurableDoorBlock.OPEN, true);
        BlockState rotated = original.rotate(Rotation.CLOCKWISE_90);
        assertEquals(Direction.SOUTH, rotated.getValue(ConfigurableDoorBlock.FACING));
        assertEquals(CollisionSide.EAST, rotated.getValue(ConfigurableDoorBlock.COLLISION_SIDE));
        assertTrue(rotated.getValue(ConfigurableDoorBlock.OPEN));
        assertEquals(original, rotated.rotate(Rotation.COUNTERCLOCKWISE_90));
    }

    @Test
    void mirrorUsesTheCollisionDirectionNotTheModelsRotation() {
        BlockState original = door.defaultBlockState().setValue(ConfigurableDoorBlock.FACING, Direction.EAST)
            .setValue(ConfigurableDoorBlock.COLLISION_SIDE, CollisionSide.NORTH);
        BlockState mirrored = original.mirror(Mirror.LEFT_RIGHT);
        assertEquals(Direction.EAST, mirrored.getValue(ConfigurableDoorBlock.FACING));
        assertEquals(CollisionSide.SOUTH, mirrored.getValue(ConfigurableDoorBlock.COLLISION_SIDE));
        assertEquals(original, mirrored.mirror(Mirror.LEFT_RIGHT));
        assertEquals(CollisionSide.LEGACY, door.defaultBlockState().mirror(Mirror.FRONT_BACK)
            .rotate(Rotation.CLOCKWISE_90).getValue(ConfigurableDoorBlock.COLLISION_SIDE));
    }
}
