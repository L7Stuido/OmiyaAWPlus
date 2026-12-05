package jp.omiyalab.trainlighting.mixin;

import jp.omiyalab.trainlighting.compat.VehicleDoorCable;
import moe.plushie.armourers_workshop.core.block.SkinnableBlock;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.entity.player.Player;
import net.minecraft.network.chat.Component;
import jp.omiyalab.trainlighting.vehicle.PlacedDoors;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(targets="edn.lakeopossmc.drivebysable.client.ClientCableNetworkHandler", remap=false)
abstract class DoorCableClient {
    @Shadow private static BlockPos selectedSource;
    @Shadow private static BlockPos armedSinkPos;

    @com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation(
        method={"onRightClickBlock","handleCableUse","handleCutterUse","onMouseScrolled","requiresSubTarget","pickSubTarget","subTargetOutline","subTargetForChannel","isSourceSubTarget","isSinkSubTarget","sinkChannelsFor","changeArmedSinkChannel","armSink"},
        at=@At(value="INVOKE",target="Lnet/minecraft/world/level/Level;getBlockState(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/block/state/BlockState;"),require=0)
    private static net.minecraft.world.level.block.state.BlockState omiya$sharedEndpoint(Level level,BlockPos pos,
            com.llamalad7.mixinextras.injector.wrapoperation.Operation<net.minecraft.world.level.block.state.BlockState> original) {
        var actual=original.call(level,pos);
        if (actual.getBlock() instanceof SkinnableBlock) return actual;
        var owner=jp.omiyalab.trainlighting.vehicle.DoorOverlap.parent(level,pos);
        if (owner==null || VehicleDoorCable.groups(level,pos).isEmpty()) return actual;
        var car=PlacedDoors.at(level,pos);
        var player=net.minecraft.client.Minecraft.getInstance().player;
        boolean selected=pos.equals(selectedSource)||pos.equals(armedSinkPos);
        var hit=player==null ? null : jp.omiyalab.trainlighting.compat.VehicleDoorWiring.hovered(player);
        return car!=null && (selected || hit!=null && pos.equals(hit.port())) ? owner.getBlockState() : actual;
    }

    @Inject(method="pickSubTarget", at=@At("HEAD"), cancellable=true)
    private static void omiya$leafTarget(Level level, BlockPos pos, Player player, CallbackInfoReturnable<String> ci) {
        var hit = jp.omiyalab.trainlighting.compat.VehicleDoorWiring.hovered(player);
        if (hit != null && pos.equals(hit.port())) ci.setReturnValue(hit.door());
    }

    @com.llamalad7.mixinextras.injector.ModifyExpressionValue(method={"onClientTick","onRenderBlockHighlight","showCableHoverTip","showCableCutterHoverTip"},
            at=@At(value="INVOKE",target="Lnet/minecraft/world/phys/BlockHitResult;getBlockPos()Lnet/minecraft/core/BlockPos;"))
    private static BlockPos omiya$hoverPort(BlockPos original) {
        var player = net.minecraft.client.Minecraft.getInstance().player;
        var hit = player == null ? null : jp.omiyalab.trainlighting.compat.VehicleDoorWiring.hovered(player);
        return hit == null ? original : hit.port();
    }

    @Inject(method="announceChannel", at=@At("HEAD"), cancellable=true)
    private static void omiya$groupName(Player player, String message, String channel, CallbackInfo ci) {
        boolean input = channel.startsWith(VehicleDoorCable.INPUT);
        if (!input && !channel.startsWith(VehicleDoorCable.OUTPUT)) return;
        BlockPos port = input ? armedSinkPos : selectedSource;
        if (port == null) return;
        var vehicle = PlacedDoors.at(player.level(), port);
        if (vehicle == null) return;
        String id = channel.substring((input ? VehicleDoorCable.INPUT : VehicleDoorCable.OUTPUT).length());
        String name = vehicle.model.groupNames.get(id);
        if (name == null) return;
        player.displayClientMessage(Component.translatable(message,
                Component.literal(name + (input ? " · 控门输入" : " · 关妥输出"))), true);
        ci.cancel();
    }

    @Inject(method="requiresSubTarget", at=@At("HEAD"), cancellable=true)
    private static void omiya$plainWorkshopBlock(Level level, BlockPos pos, CallbackInfoReturnable<Boolean> ci) {
        if (level.getBlockState(pos).getBlock() instanceof SkinnableBlock && VehicleDoorCable.groups(level, pos).isEmpty())
            ci.setReturnValue(false);
    }
}
