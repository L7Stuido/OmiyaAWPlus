package jp.omiyalab.omiyaaw.block;

import jp.omiyalab.omiyaaw.OmiyaAW;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

public final class OmiyaAWContent {
    public static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(OmiyaAW.MOD_ID);
    public static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(OmiyaAW.MOD_ID);
    public static final DeferredRegister<BlockEntityType<?>> BLOCK_ENTITIES =
        DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE, OmiyaAW.MOD_ID);

    public static final DeferredHolder<Block, WorkshopBlock> WORKSHOP =
        BLOCKS.register("workshop", () -> new WorkshopBlock(stationProperties()));
    public static final DeferredHolder<Block, BenchBlock> BENCH =
        BLOCKS.register("bench", () -> new BenchBlock(stationProperties()));
    public static final DeferredHolder<Block, PlacedModelBlock> PLACED_MODEL =
        BLOCKS.register("placed_model", () -> new PlacedModelBlock(
            BlockBehaviour.Properties.of().strength(1.5F, 6.0F).sound(SoundType.WOOD).noOcclusion()
                .isViewBlocking((state, level, pos) -> false)));

    public static final DeferredHolder<Item, BlockItem> WORKSHOP_ITEM =
        ITEMS.register("workshop", () -> new BlockItem(WORKSHOP.get(), new Item.Properties()));
    public static final DeferredHolder<Item, BlockItem> BENCH_ITEM =
        ITEMS.register("bench", () -> new BlockItem(BENCH.get(), new Item.Properties()));
    public static final DeferredHolder<Item, BlockItem> PLACED_MODEL_ITEM =
        ITEMS.register("placed_model", () -> new BlockItem(PLACED_MODEL.get(), new Item.Properties()));

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<WorkshopBlockEntity>> WORKSHOP_BE =
        BLOCK_ENTITIES.register("workshop", () -> BlockEntityType.Builder
            .of(WorkshopBlockEntity::new, WORKSHOP.get()).build(null));
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<BenchBlockEntity>> BENCH_BE =
        BLOCK_ENTITIES.register("bench", () -> BlockEntityType.Builder
            .of(BenchBlockEntity::new, BENCH.get()).build(null));
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<PlacedModelBlockEntity>> PLACED_MODEL_BE =
        BLOCK_ENTITIES.register("placed_model", () -> BlockEntityType.Builder
            .of(PlacedModelBlockEntity::new, PLACED_MODEL.get()).build(null));

    private OmiyaAWContent() {}

    public static void register(IEventBus bus) {
        BLOCKS.register(bus);
        ITEMS.register(bus);
        BLOCK_ENTITIES.register(bus);
        bus.addListener(OmiyaAWContent::addCreativeItems);
    }

    private static BlockBehaviour.Properties stationProperties() {
        return BlockBehaviour.Properties.of().strength(2.5F, 6.0F).sound(SoundType.WOOD).noOcclusion();
    }

    private static void addCreativeItems(BuildCreativeModeTabContentsEvent event) {
        if (event.getTabKey().equals(CreativeModeTabs.FUNCTIONAL_BLOCKS)) {
            event.accept(WORKSHOP_ITEM.get());
            event.accept(BENCH_ITEM.get());
            event.accept(PLACED_MODEL_ITEM.get());
        }
    }
}
