package jp.omiyalab.omiyadoors.client;

import com.mojang.blaze3d.platform.InputConstants;
import jp.omiyalab.omiyadoors.OmiyaDoors;
import jp.omiyalab.omiyadoors.block.ConfigurableDoorBlockEntity;
import jp.omiyalab.omiyadoors.block.ConfigurableDoorBlock;
import jp.omiyalab.omiyadoors.block.DoorRange;
import jp.omiyalab.omiyadoors.block.OmiyaDoorContent;
import jp.omiyalab.omiyadoors.client.screen.DoorEditorScreen;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.Input;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.MovementInputUpdateEvent;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;

@EventBusSubscriber(value = Dist.CLIENT, modid = OmiyaDoors.MOD_ID)
public final class ClientDoorEvents {
    private ClientDoorEvents() {}

    @SubscribeEvent
    public static void onRightClick(PlayerInteractEvent.RightClickBlock event) {
        if (!event.getLevel().isClientSide || event.getHand() != InteractionHand.MAIN_HAND
            || !event.getEntity().isShiftKeyDown()
            || !event.getLevel().getBlockState(event.getPos()).is(OmiyaDoorContent.CONFIGURABLE_DOOR.get())) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        if (!(event.getLevel().getBlockEntity(event.getPos()) instanceof ConfigurableDoorBlockEntity door)) return;
        if (!DoorRange.canEdit(event.getEntity(), event.getPos())) return;
        openEditor(minecraft, door);
        event.setCancellationResult(InteractionResult.SUCCESS);
        event.setCanceled(true);
    }

    @SubscribeEvent
    public static void onDistantUse(InputEvent.InteractionKeyMappingTriggered event) {
        Minecraft mc = Minecraft.getInstance();
        if (!event.isUseItem() || event.getHand() != InteractionHand.MAIN_HAND || mc.screen != null
            || mc.player == null || mc.level == null || !mc.player.isShiftKeyDown()
            || mc.hitResult == null || mc.hitResult.getType() != HitResult.Type.MISS) return;

        // The ordinary block ray respects walls and Sable projects it into moving sublevels.
        if (!(mc.player.pick(DoorRange.METRES, 1f, false) instanceof BlockHitResult hit)
            || hit.getType() != HitResult.Type.BLOCK
            || !(mc.level.getBlockEntity(hit.getBlockPos()) instanceof ConfigurableDoorBlockEntity door)
            || !DoorRange.canEdit(mc.player, hit.getBlockPos())) return;
        openEditor(mc, door);
        event.setSwingHand(false);
        event.setCanceled(true);
    }

    private static void openEditor(Minecraft mc, ConfigurableDoorBlockEntity door) {
        if (!(mc.screen instanceof DoorEditorScreen)) {
            mc.setScreen(new DoorEditorScreen(door.getBlockPos(), door.definition(),
                door.getBlockState().getValue(ConfigurableDoorBlock.COLLISION_SIDE)));
        }
    }

    @SubscribeEvent
    public static void onMovement(MovementInputUpdateEvent event) {
        Minecraft minecraft = Minecraft.getInstance();
        if (!(minecraft.screen instanceof DoorEditorScreen editor) || editor.isTyping()) return;
        long window = minecraft.getWindow().getWindow();
        Input input = event.getInput();
        boolean up = down(minecraft.options.keyUp, window);
        boolean down = down(minecraft.options.keyDown, window);
        boolean left = down(minecraft.options.keyLeft, window);
        boolean right = down(minecraft.options.keyRight, window);
        input.up = up;
        input.down = down;
        input.left = left;
        input.right = right;
        input.forwardImpulse = impulse(up, down);
        input.leftImpulse = impulse(left, right);
        input.jumping = down(minecraft.options.keyJump, window);
        input.shiftKeyDown = down(minecraft.options.keyShift, window);
    }

    private static boolean down(KeyMapping mapping, long window) {
        InputConstants.Key key = mapping.getKey();
        return key.getType() == InputConstants.Type.KEYSYM && InputConstants.isKeyDown(window, key.getValue());
    }

    private static float impulse(boolean positive, boolean negative) {
        if (positive == negative) return 0.0F;
        return positive ? 1.0F : -1.0F;
    }
}
