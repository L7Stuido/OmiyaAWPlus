package jp.omiyalab.omiyadoors.block;

import jp.omiyalab.omiyadoors.OmiyaDoors;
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

public final class OmiyaDoorContent {
    public static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(OmiyaDoors.MOD_ID);
    public static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(OmiyaDoors.MOD_ID);
    public static final DeferredRegister<BlockEntityType<?>> BLOCK_ENTITIES =
        DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE, OmiyaDoors.MOD_ID);

    public static final DeferredHolder<Block, ConfigurableDoorBlock> CONFIGURABLE_DOOR =
        BLOCKS.register("configurable_door", () -> new ConfigurableDoorBlock(
            BlockBehaviour.Properties.of().strength(3.0F, 6.0F).sound(SoundType.METAL).noOcclusion()
                .isViewBlocking((state, level, pos) -> false)
        ));
    public static final DeferredHolder<Item, BlockItem> CONFIGURABLE_DOOR_ITEM =
        ITEMS.register("configurable_door", () -> new BlockItem(CONFIGURABLE_DOOR.get(), new Item.Properties()) {
            @Override
            public void appendHoverText(net.minecraft.world.item.ItemStack stack, Item.TooltipContext context,
                                        java.util.List<net.minecraft.network.chat.Component> tooltip,
                                        net.minecraft.world.item.TooltipFlag flag) {
                tooltip.add(net.minecraft.network.chat.Component.translatable("item.omiyadoors.configurable_door.tooltip")
                    .withStyle(net.minecraft.ChatFormatting.GRAY));
            }
        });
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<ConfigurableDoorBlockEntity>> CONFIGURABLE_DOOR_BE =
        BLOCK_ENTITIES.register("configurable_door", () -> BlockEntityType.Builder
            .of(ConfigurableDoorBlockEntity::new, CONFIGURABLE_DOOR.get()).build(null));

    private OmiyaDoorContent() {}

    public static void register(IEventBus bus) {
        BLOCKS.register(bus);
        ITEMS.register(bus);
        BLOCK_ENTITIES.register(bus);
        bus.addListener(OmiyaDoorContent::addCreativeItems);
    }

    private static void addCreativeItems(BuildCreativeModeTabContentsEvent event) {
        if (event.getTabKey().equals(CreativeModeTabs.REDSTONE_BLOCKS)
            || event.getTabKey().equals(CreativeModeTabs.FUNCTIONAL_BLOCKS)) {
            event.accept(CONFIGURABLE_DOOR_ITEM.get());
        }
    }
}
