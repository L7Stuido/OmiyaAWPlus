package jp.omiyalab.omiyadoors.client;

import jp.omiyalab.omiyadoors.OmiyaDoors;
import jp.omiyalab.omiyadoors.block.OmiyaDoorContent;
import jp.omiyalab.omiyadoors.client.model.BbModelLoader;
import jp.omiyalab.omiyadoors.client.render.ConfigurableDoorRenderer;
import jp.omiyalab.omiyadoors.client.render.SableDoorRenderer;
import net.neoforged.fml.ModList;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.client.event.RegisterClientReloadListenersEvent;

@EventBusSubscriber(value = Dist.CLIENT, modid = OmiyaDoors.MOD_ID, bus = EventBusSubscriber.Bus.MOD)
public final class ClientModEvents {
    private ClientModEvents() {}

    @SubscribeEvent
    public static void registerRenderers(EntityRenderersEvent.RegisterRenderers event) {
        if (ModList.get().isLoaded("sable")) {
            SableDoorRenderer.register(event);
        } else {
            event.registerBlockEntityRenderer(OmiyaDoorContent.CONFIGURABLE_DOOR_BE.get(), ConfigurableDoorRenderer::new);
        }
    }

    @SubscribeEvent
    public static void registerPack(net.neoforged.neoforge.event.AddPackFindersEvent event) {
        jp.omiyalab.omiyadoors.client.model.DoorMaterialPack.register(event);
    }

    @SubscribeEvent
    public static void registerReloaders(RegisterClientReloadListenersEvent event) {
        event.registerReloadListener((ResourceManagerReloadListener) manager -> {
            jp.omiyalab.omiyadoors.client.lighting.DoorLightingScene.releaseInstances();
            BbModelLoader.clear();
            jp.omiyalab.omiyadoors.client.sound.DoorSoundCache.clear();
        });
    }
}
