package jp.omiyalab.omiyadoors.compat.create;

import com.simibubi.create.content.contraptions.behaviour.MovementContext;
import com.simibubi.create.content.contraptions.AbstractContraptionEntity;
import com.mojang.blaze3d.vertex.PoseStack;
import jp.omiyalab.omiyadoors.client.lighting.DoorLightingScene;
import net.minecraft.util.Mth;
import org.joml.Matrix4d;
import jp.omiyalab.omiyadoors.block.ConfigurableDoorBlockEntity;
import jp.omiyalab.omiyadoors.client.sound.DoorMotionSounds;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;

@OnlyIn(Dist.CLIENT)
public final class CreateDoorClient {
    private CreateDoorClient() {}

    /** Reuse the model transform from Create's ContraptionMatrices.setup, keeping the
     * interpolated entity translation in double precision for remote vehicles. */
    public static Matrix4d worldFromLocal(AbstractContraptionEntity body,float partial) {
        var local=new PoseStack();
        body.applyLocalTransforms(local,partial);
        return new Matrix4d().translation(Mth.lerp(partial,body.xOld,body.getX()),
                Mth.lerp(partial,body.yOld,body.getY()),Mth.lerp(partial,body.zOld,body.getZ()))
                .mul(local.last().pose());
    }

    public static void tick(MovementContext context, boolean open) {
        Anim anim = context.temporaryData instanceof Anim existing ? existing : new Anim();
        context.temporaryData = anim;
        ConfigurableDoorBlockEntity door = context.contraption.getBlockEntityClientSide(context.localPos)
            instanceof ConfigurableDoorBlockEntity found ? found : null;
        if (door != null && context.contraption.entity != null)
            DoorLightingScene.mounted(door,context.contraption.entity);
        int duration = Math.max(1, door == null ? 20 : door.definition().durationTicks());
        long time = context.world.getGameTime();

        boolean continuous = anim.initialized && (time == anim.lastTick || time == anim.lastTick + 1);
        anim.lastTick = time;
        if (!continuous) {
            anim.open = open;
            anim.from = open ? 1.0F : 0.0F;
            anim.start = time;
            anim.initialized = true;
            if (door != null) door.forceMountedAnimation(open, anim.from, time);
        } else if (anim.open != open) {
            anim.from = progress(anim, time, duration);
            anim.start = time;
            anim.open = open;
            if (door != null) {
                door.playLocal(open);
                DoorMotionSounds.start(context.world, door, open, anim.from, time, () ->
                    context.contraption.entity != null && !context.contraption.entity.isRemoved()
                        && context.contraption.getBlockEntityClientSide(context.localPos) == door
                        ? context.position : null);
            }
        } else if (door != null && door.targetOpen() != open) {
            door.playLocal(open);
        }
    }

    private static float progress(Anim anim, long time, int duration) {
        double elapsed = Math.max(0.0D, time - anim.start);
        double fraction = Math.min(1.0D, elapsed / (double) duration);
        double value = anim.open
            ? anim.from + (1.0D - anim.from) * fraction
            : anim.from * (1.0D - fraction);
        return (float) Math.max(0.0D, Math.min(1.0D, value));
    }

    private static final class Anim {
        private boolean initialized;
        private boolean open;
        private float from;
        private long start;
        private long lastTick;
    }
}
