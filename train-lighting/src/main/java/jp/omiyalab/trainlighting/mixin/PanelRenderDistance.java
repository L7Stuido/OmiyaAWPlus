package jp.omiyalab.trainlighting.mixin;

import moth.boxxed.panels.api.panel.AbstractPanelRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(value=AbstractPanelRenderer.class, remap=false)
abstract class PanelRenderDistance implements BlockEntityRenderer<BlockEntity> {
    /**
     * The panel's emissive contribution is collected from loaded chunks and
     * must not be clipped by the renderer's vanilla 64-block default.
     * 4096 blocks is beyond any client-loaded view while keeping the
     * squared-distance calculation in the vanilla int range.
     */
    @Override
    public int getViewDistance() {
        return 4096;
    }

    @Override
    public boolean shouldRender(BlockEntity panel, Vec3 camera) {
        // The level renderer already chose this loaded, visible section (including Sable plots).
        return true;
    }
}
