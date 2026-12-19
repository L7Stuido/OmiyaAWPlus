package moe.plushie.armourers_workshop.core.skin.door;

import jp.omiyalab.omiyadoors.block.DoorRange;
import moe.plushie.armourers_workshop.core.blockentity.SkinnableBlockEntity;
import moe.plushie.armourers_workshop.core.skin.SkinLoader;
import moe.plushie.armourers_workshop.init.ModItems;
import moe.plushie.armourers_workshop.init.ModPermissions;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/** Provides the current placed instance to the ordinary AW library's input slot. */
public record IntegratedDoorSample(BlockPos pos,boolean chalk,boolean weather) implements CustomPacketPayload {
    public static final String SURFACE="omiya:sample_surface";
    public interface Source { net.minecraft.nbt.CompoundTag omiya$sampleSurface(); }
    public static volatile boolean saveChalk=true,saveWeather=false;

    public IntegratedDoorSample(BlockPos pos) { this(pos,saveChalk,saveWeather); }

    private static final Type<IntegratedDoorSample> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath("omiya_train_lighting", "door_library_sample"));

    public static void register(RegisterPayloadHandlersEvent event) {
        event.registrar("1").optional().playToServer(TYPE, StreamCodec.ofMember(
                (value, buf) -> {
                    buf.writeBlockPos(value.pos());
                    buf.writeBoolean(value.chalk());
                    buf.writeBoolean(value.weather());
                }, buf -> new IntegratedDoorSample(buf.readBlockPos(),buf.readBoolean(),buf.readBoolean())),
                IntegratedDoorSample::handle);
    }

    public static void request(BlockPos pos) {
        PacketDistributor.sendToServer(new IntegratedDoorSample(pos));
    }

    private static void handle(IntegratedDoorSample msg, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player)) return;
            var level = player.serverLevel();
            if (!DoorRange.canEdit(player, msg.pos()) || !ModPermissions.SKIN_LIBRARY_SKIN_SAVE.accept(player)) return;
            if (!(level.getBlockEntity(msg.pos()) instanceof SkinnableBlockEntity target)) return;
            var parent = target.getParent();
            if (parent == null) return;
            var descriptor = parent.getSkin();
            var skin = SkinLoader.getInstance().loadSkin(descriptor.identifier());
            if (skin == null || !skin.settings().isSavable()) return;
            var inventory = player.getInventory();
            ItemStack template = null;
            if (!player.getAbilities().instabuild) {
                for (var slot : inventory.items) {
                    if (slot.is(ModItems.SKIN_TEMPLATE.get())) { template = slot; break; }
                }
                if (template == null) {
                    player.displayClientMessage(Component.literal("取得样本需要一张空白时装模板"), true);
                    return;
                }
            }
            if (parent instanceof Source source) {
                var data=source.omiya$sampleSurface();
                if (!msg.chalk()) data.remove("Chalk");
                if (!msg.weather()) data.remove("Weather");
                if (!data.isEmpty() || skin.properties().containsKey(SURFACE)) {
                    var variant=IntegratedDoorSnapshot.copyWithConfig(skin,IntegratedDoorSnapshot.readConfig(skin.properties()));
                    variant.properties().remove(SURFACE);
                    if (!data.isEmpty())
                        variant.properties().put(SURFACE,IntegratedDoorSnapshot.encodedConfig(data.toString()));
                    var id=SkinLoader.getInstance().saveSkin("",variant);
                    if (id==null || id.isEmpty()) return;
                    descriptor=new moe.plushie.armourers_workshop.core.skin.SkinDescriptor(id,descriptor.type(),
                            descriptor.options(),descriptor.paintScheme());
                }
            }
            if (template != null) template.shrink(1);
            var stack = descriptor.asItemStack();
            if (!inventory.add(stack)) player.drop(stack, false);
            player.displayClientMessage(Component.literal("已取得当前车辆的时装样本，可在资源库保存"), true);
        });
    }

    @Override public Type<IntegratedDoorSample> type() { return TYPE; }
}
