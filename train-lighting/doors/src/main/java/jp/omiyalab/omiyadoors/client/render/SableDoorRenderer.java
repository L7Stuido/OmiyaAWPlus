package jp.omiyalab.omiyadoors.client.render;

import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.sublevel.ClientSubLevel;
import jp.omiyalab.omiyadoors.block.ConfigurableDoorBlockEntity;
import jp.omiyalab.omiyadoors.block.OmiyaDoorContent;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.common.NeoForge;

/** Installed on the client only when Sable is present. Drawing remains in Sable's own pose stack. */
public final class SableDoorRenderer extends ConfigurableDoorRenderer {
    private static final SableDoorVisibility VISIBILITY = new SableDoorVisibility();
    private final boolean hasIris;

    private SableDoorRenderer(BlockEntityRendererProvider.Context context) {
        super(context);
        hasIris = ModList.get().isLoaded("iris");
    }

    public static void register(EntityRenderersEvent.RegisterRenderers event) {
        event.registerBlockEntityRenderer(OmiyaDoorContent.CONFIGURABLE_DOOR_BE.get(), SableDoorRenderer::new);
        NeoForge.EVENT_BUS.addListener(RenderFrameEvent.Post.class, frame -> VISIBILITY.clear());
    }

    private static ClientSubLevel owner(ConfigurableDoorBlockEntity door) {
        if (!(door.getLevel() instanceof ClientLevel level)) return null;
        return Sable.HELPER.getContaining(level, door.getBlockPos()) instanceof ClientSubLevel body ? body : null;
    }

    @Override
    public boolean shouldRenderOffScreen(ConfigurableDoorBlockEntity door) {
        // At section compilation, false puts mounted doors in Sable's section list.
        // Sable traverses all its compiled sections and also handles single-block bodies.
        return owner(door) == null && super.shouldRenderOffScreen(door);
    }

    @Override
    public AABB getRenderBoundingBox(ConfigurableDoorBlockEntity door) {
        ClientSubLevel body = owner(door);
        if (body != null) {
            var bounds = body.getPlot().getBoundingBox();
            // Sable's NeoForge hook applies the body transform to this storage-space box.
            if (SableDoorVisibility.hasBounds(bounds)) return bounds.toAABB();
        }
        return super.getRenderBoundingBox(door);
    }

    @Override
    public boolean shouldRender(ConfigurableDoorBlockEntity door, Vec3 cameraPosition) {
        ClientSubLevel body = owner(door);
        if (body == null) return super.shouldRender(door, cameraPosition);

        Frustum cameraFrustum = Minecraft.getInstance().levelRenderer.getFrustum();
        Frustum pass = hasIris ? IrisPass.frustum(cameraFrustum) : cameraFrustum;
        return VISIBILITY.isVisible(pass, body, body.getPlot().getBoundingBox());
    }

    private static final class IrisPass {
        static Frustum frustum(Frustum cameraFrustum) {
            return net.irisshaders.iris.api.v0.IrisApi.getInstance().isRenderingShadowPass()
                ? net.irisshaders.iris.shadows.ShadowRenderer.FRUSTUM : cameraFrustum;
        }
    }
}
