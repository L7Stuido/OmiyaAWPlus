package jp.omiyalab.omiyaaw.client;

import jp.omiyalab.omiyaaw.OmiyaAW;
import jp.omiyalab.omiyaaw.block.OmiyaAWContent;
import jp.omiyalab.omiyaaw.client.render.PlacedModelRenderer;
import jp.omiyalab.omiyaaw.client.render.WorkshopRenderer;
import jp.omiyalab.omiyaaw.model.BbModelLoader;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.client.event.RegisterClientReloadListenersEvent;

@EventBusSubscriber(value = Dist.CLIENT, modid = OmiyaAW.MOD_ID, bus = EventBusSubscriber.Bus.MOD)
public final class ClientModEvents {
    private ClientModEvents() {}

    @SubscribeEvent
    public static void registerRenderers(EntityRenderersEvent.RegisterRenderers event) {
        event.registerBlockEntityRenderer(OmiyaAWContent.WORKSHOP_BE.get(), WorkshopRenderer::new);
        event.registerBlockEntityRenderer(OmiyaAWContent.PLACED_MODEL_BE.get(), PlacedModelRenderer::new);
    }

    @SubscribeEvent
    public static void registerReloaders(RegisterClientReloadListenersEvent event) {
        event.registerReloadListener((ResourceManagerReloadListener) manager -> BbModelLoader.clear());
    }
}
