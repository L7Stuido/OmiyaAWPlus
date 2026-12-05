package jp.omiyalab.trainlighting.mixin;

import jp.omiyalab.trainlighting.CabinMount;
import moe.plushie.armourers_workshop.api.client.IBlockEntityRenderer;
import moe.plushie.armourers_workshop.compat.client.renderer.blockentity.AbstractBlockEntityRenderer;
import moe.plushie.armourers_workshop.core.client.render.SkinnableBlockRenderer;
import moe.plushie.armourers_workshop.core.client.render.state.SkinnableRenderState;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(value=SkinnableBlockRenderer.class, remap=false)
abstract class ShellRenderDistance extends AbstractBlockEntityRenderer<BlockEntity, SkinnableRenderState> {
    protected ShellRenderDistance(IBlockEntityRenderer.Context context) {
        super(context);
    }

    /** Keep shell and exterior lamp rendering alive for every loaded chunk. */
    @Override
    protected int abi$getViewDistance() {
        return 4096;
    }

    @Override
    public boolean shouldRender(BlockEntity block, Vec3 camera) {
        return super.shouldRender(block, camera) || CabinMount.isShell(block);
    }
}
