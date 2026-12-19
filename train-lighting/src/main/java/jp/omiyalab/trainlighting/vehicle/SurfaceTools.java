package jp.omiyalab.trainlighting.vehicle;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.*;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.registration.NetworkRegistry;
import net.neoforged.neoforge.registries.DeferredRegister;
import moe.plushie.armourers_workshop.core.blockentity.SkinnableBlockEntity;

public final class SurfaceTools {
    static final String MOD="omiya_train_lighting";
    private static final DeferredRegister.Items ITEMS=DeferredRegister.createItems(MOD);
    static final java.util.function.Supplier<Item> CHALK=ITEMS.registerSimpleItem("chalk",new Item.Properties().stacksTo(1));
    static final java.util.function.Supplier<Item> CLOTH=ITEMS.registerSimpleItem("cloth",new Item.Properties().stacksTo(1));
    static final java.util.function.Supplier<Item> CLEAR=ITEMS.registerSimpleItem("super_cloth",new Item.Properties().stacksTo(1));

    static boolean tool(ItemStack stack) {
        return stack.is(CHALK.get()) || stack.is(CLOTH.get()) || stack.is(CLEAR.get());
    }

    public static void register(IEventBus bus) {
        ITEMS.register(bus);
        bus.addListener(SurfaceTools::creative);
        bus.addListener(SurfaceTools::network);
    }

    private static void creative(BuildCreativeModeTabContentsEvent event) {
        if (event.getTabKey()!=CreativeModeTabs.TOOLS_AND_UTILITIES) return;
        event.accept(CHALK.get());
        event.accept(CLOTH.get());
        event.accept(CLEAR.get());
    }

    record Brush(int color,int width) {
        static Brush current(ItemStack stack) {
            var data=stack.getOrDefault(DataComponents.CUSTOM_DATA,CustomData.EMPTY).copyTag();
            int width=data.getInt("ChalkWidth");
            if (Math.abs((long)width)<5 || Math.abs((long)width)>200) width=stack.is(CLOTH.get()) ? 100 : 24;
            return new Brush(data.contains("ChalkColor") ? data.getInt("ChalkColor") : 0xffffffff,width);
        }
    }

    record Use(BlockPos anchor,boolean start,int color,int width) implements CustomPacketPayload {
        static final Type<Use> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath(MOD,"surface_use"));
        public Type<Use> type() { return TYPE; }
    }
    record Change(BlockPos anchor,String skin,int offset,int[] data) implements CustomPacketPayload {
        static final Type<Change> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath(MOD,"surface_change"));
        public Type<Change> type() { return TYPE; }
    }

    record Climate(BlockPos anchor,int[] data) implements CustomPacketPayload {
        static final Type<Climate> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath(MOD,"surface_weather"));
        public Type<Climate> type() { return TYPE; }
    }

    static void weather(SurfaceState state,net.minecraft.server.level.ServerLevel level,int[] amounts) {
        var packet=new Climate(state.owner.getBlockPos(),amounts.clone());
        for (var viewer:level.getChunkSource().chunkMap.getPlayers(new ChunkPos(packet.anchor),false))
            if (NetworkRegistry.hasChannel(viewer.connection,Climate.TYPE.id())) PacketDistributor.sendToPlayer(viewer,packet);
    }

    private static void network(RegisterPayloadHandlersEvent event) {
        var registrar=event.registrar("1").optional();
        registrar.playToClient(Climate.TYPE,StreamCodec.ofMember((Climate msg,RegistryFriendlyByteBuf b)->{
            b.writeBlockPos(msg.anchor);
            b.writeVarIntArray(msg.data);
        },b->new Climate(b.readBlockPos(),b.readVarIntArray(8))), (msg,context)->context.enqueueWork(()->{
            if (context.player().level().getBlockEntity(msg.anchor) instanceof SkinnableBlockEntity owner)
                SurfaceState.of(owner).weather.load(msg.data);
        }));
        registrar.playToServer(Use.TYPE,StreamCodec.ofMember((Use m,RegistryFriendlyByteBuf b)->{
            b.writeBlockPos(m.anchor); b.writeBoolean(m.start); b.writeInt(m.color); b.writeInt(m.width);
        },b->new Use(b.readBlockPos(),b.readBoolean(),b.readInt(),b.readInt())),
                (msg,context)->context.enqueueWork(()->apply((ServerPlayer)context.player(),msg)));
        registrar.playToClient(Change.TYPE,StreamCodec.ofMember((Change m,RegistryFriendlyByteBuf b)->{
            b.writeBlockPos(m.anchor); b.writeUtf(m.skin,1024); b.writeInt(m.offset); b.writeVarIntArray(m.data);
        },b->new Change(b.readBlockPos(),b.readUtf(1024),b.readInt(),b.readVarIntArray(SurfaceState.Stroke.SIZE))),
                (msg,context)->context.enqueueWork(()->{
                    if (!(context.player().level().getBlockEntity(msg.anchor) instanceof SkinnableBlockEntity owner)
                            || !msg.skin.equals(owner.getSkin().identifier())) return;
                    var state=SurfaceState.of(owner);
                    if (msg.offset<0) state.clear();
                    else if (state.strokes.size()==msg.offset && msg.data.length==SurfaceState.Stroke.SIZE)
                        state.strokes.add(SurfaceState.Stroke.get(msg.data,0));
                }));
    }

    private record Last(BlockPos anchor,int face,Vec3 point,long tick) {}
    private static final Map<ServerPlayer,Last> LAST=new WeakHashMap<>();

    private static void apply(ServerPlayer player,Use use) {
        var stack=player.getMainHandItem();
        if (!tool(stack) || player.isSpectator()) return;
        if (use.width!=0) {
            if (Math.abs((long)use.width)<5 || Math.abs((long)use.width)>200) return;
            CustomData.update(DataComponents.CUSTOM_DATA,stack,tag->{
                tag.putInt("ChalkColor",use.color);
                tag.putInt("ChalkWidth",use.width);
            });
            return;
        }
        var level=player.serverLevel();
        if (!level.isLoaded(use.anchor) || !(level.getBlockEntity(use.anchor) instanceof SkinnableBlockEntity owner)
                || !owner.isParent() || !player.mayBuild() || !level.mayInteract(player,use.anchor)) return;
        long now=level.getGameTime();
        var previous=LAST.get(player);
        if (previous!=null && previous.tick==now) return;
        var state=SurfaceState.of(owner);
        var eye=player.getEyePosition();
        var hit=state.pick(player,eye,eye.add(player.getLookAngle().scale(player.blockInteractionRange()+.01)),now);
        if (hit==null || !level.mayInteract(player,BlockPos.containing(hit.contact()))) return;
        int offset=state.strokes.size();
        int[] data;
        if (stack.is(CLEAR.get())) {
            state.clear();
            offset=-1;
            data=new int[0];
        } else {
            if ((hit.face().flags()&SurfaceGeometry.DENY)!=0) return;
            if (offset>=SurfaceState.LIMIT) {
                player.displayClientMessage(Component.literal("本模型字迹已满，可用超级抹布清空"),true);
                return;
            }
            var brush=Brush.current(stack);
            int color=stack.is(CLOTH.get()) ? 0 : brush.color;
            if (color==0 && offset==0) return;
            var from=hit.point();
            if (!use.start && previous!=null && previous.anchor.equals(use.anchor)
                    && now-previous.tick<=3 && previous.point.distanceToSqr(from)<.64
                    && previous.face<state.geometry().faces.size()) {
                var last=state.geometry().faces.get(previous.face);
                if (last.region()==hit.face().region() && last.normal().dot(hit.face().normal())>.92
                        && Math.abs(previous.point.subtract(from).dot(hit.face().normal()))<.02) from=previous.point;
            }
            if (!use.start && previous!=null && previous.point.distanceToSqr(hit.point())<1e-8
                    && previous.anchor.equals(use.anchor) && previous.face==hit.face().id()) {
                LAST.put(player,new Last(use.anchor,hit.face().id(),hit.point(),now));
                return;
            }
            var stroke=new SurfaceState.Stroke(hit.face().id(),from,hit.point(),color,brush.width);
            data=new int[SurfaceState.Stroke.SIZE];
            stroke.put(data,0);
            state.strokes.add(SurfaceState.Stroke.get(data,0));
        }
        LAST.put(player,new Last(use.anchor,hit.face().id(),hit.point(),now));
        owner.setChanged();
        var packet=new Change(use.anchor,owner.getSkin().identifier(),offset,data);
        for (var viewer:level.getChunkSource().chunkMap.getPlayers(new ChunkPos(use.anchor),false))
            if (NetworkRegistry.hasChannel(viewer.connection,Change.TYPE.id())) PacketDistributor.sendToPlayer(viewer,packet);
    }
}
