package jp.omiyalab.trainlighting.mixin;

import com.llamalad7.mixinextras.sugar.Local;
import jp.omiyalab.trainlighting.compat.WorkshopGlowInput;
import moe.plushie.armourers_workshop.core.block.SkinnableBlock;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Pseudo
@Mixin(targets = "com.moulberry.axiom.capabilities.Tinker", remap = false)
abstract class AxiomWorkshopGlow {
    // Inspect the proposed edit before Axiom predicts the change or sends it to the server.
    @Inject(method = "performUseItemOn", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/multiplayer/ClientLevel;getBlockStatePredictionHandler()Lnet/minecraft/client/multiplayer/prediction/BlockStatePredictionHandler;"),
            cancellable = true)
    private static void omiya$checkGlowInput(LocalPlayer player, InteractionHand hand, BlockHitResult hit,
            CallbackInfoReturnable<InteractionResult> result, @Local(ordinal = 0) BlockState edited,
            @Local(ordinal = 1) BlockState original) {
        if (original.getBlock() instanceof SkinnableBlock && edited.is(original.getBlock())
                && !edited.getValue(SkinnableBlock.LIT).equals(original.getValue(SkinnableBlock.LIT))
                && !WorkshopGlowInput.matches(player, hand)) {
            result.setReturnValue(InteractionResult.PASS);
        }
    }
}
