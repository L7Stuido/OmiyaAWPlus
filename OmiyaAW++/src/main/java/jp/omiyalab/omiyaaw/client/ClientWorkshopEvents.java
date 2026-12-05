package jp.omiyalab.omiyaaw.client;

import jp.omiyalab.omiyaaw.OmiyaAW;
import jp.omiyalab.omiyaaw.block.OmiyaAWContent;
import jp.omiyalab.omiyaaw.block.WorkshopBlockEntity;
import jp.omiyalab.omiyaaw.client.screen.WorkshopScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;

@EventBusSubscriber(value = Dist.CLIENT, modid = OmiyaAW.MOD_ID)
public final class ClientWorkshopEvents {
    private ClientWorkshopEvents() {}

    @SubscribeEvent
    public static void onRightClick(PlayerInteractEvent.RightClickBlock event) {
        if (!event.getLevel().isClientSide || event.getHand() != InteractionHand.MAIN_HAND
            || !event.getEntity().isShiftKeyDown()
            || !event.getLevel().getBlockState(event.getPos()).is(OmiyaAWContent.WORKSHOP.get())) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        if (!(event.getLevel().getBlockEntity(event.getPos()) instanceof WorkshopBlockEntity workshop)) return;
        if (!(minecraft.screen instanceof WorkshopScreen)) {
            minecraft.setScreen(new WorkshopScreen(event.getPos(), workshop.document()));
        }
        event.setCancellationResult(InteractionResult.SUCCESS);
        event.setCanceled(true);
    }
}
