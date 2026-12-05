package jp.omiyalab.trainlighting;

import java.nio.FloatBuffer;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.WeakHashMap;
import moe.plushie.armourers_workshop.core.blockentity.SkinnableBlockEntity;
import moe.plushie.armourers_workshop.core.client.bake.SkinBakery;
import moe.plushie.armourers_workshop.core.data.ticket.TicketManager;
import moe.plushie.armourers_workshop.core.math.OpenPoseStack;
import moe.plushie.armourers_workshop.core.skin.Skin;
import moe.plushie.armourers_workshop.core.skin.part.SkinPart;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.joml.Matrix4f;

public final class CabinMount {
    record Profile(Matrix4f dzMount, java.util.concurrent.CompletableFuture<ShellVolume> volume) {}
    private static final Map<Skin,Optional<Profile>> mounts = new WeakHashMap<>();
    private static final java.util.concurrent.ExecutorService baker = java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
        var t = new Thread(r,"Omiya shell bake"); t.setDaemon(true); return t;
    });

    public static boolean isShell(BlockEntity entity) {
        return resolve(entity) != null;
    }

    static Profile resolve(BlockEntity be) {
        if (!(be instanceof SkinnableBlockEntity block) || !block.isParent()) return null;
        var baked = SkinBakery.getInstance().loadSkin(TicketManager.RENDERER.get(block.getSkin()));
        if (baked == null) return null;
        return mounts.computeIfAbsent(baked.skin(), skin -> {
            var pose = new OpenPoseStack();
            pose.scale(-1f/16, -1f/16, 1f/16);
            var dz = findBody(skin.parts(),pose);
            // Older embedded models can lose the file name but retain their authored
            // BODY_SHELL group. The lamp group can be a sibling of that whole tree.
            boolean named = ShellNames.matches(skin.customName()) || hasBodyShellGroup(skin.parts());
            if (dz==null && !named && !hasShell(skin.parts())) return Optional.empty();
            var task=java.util.concurrent.CompletableFuture.supplyAsync(()->{
                try { return ShellVolume.bake(skin,named,dz); }
                catch(Exception ex) { com.mojang.logging.LogUtils.getLogger().warn("Cannot bake shell {}",skin.customName(),ex); return null; }
            },baker);
            return Optional.of(new Profile(dz,task));
        }).orElse(null);
    }

    private static boolean hasShell(List<SkinPart> parts) {
        return parts.stream().anyMatch(p->ShellNames.applies(p) || hasShell(p.children()));
    }
    static boolean hasBodyShellGroup(List<SkinPart> parts) {
        for(var part:parts) {
            var name=part.name();
            if(name!=null && name.toLowerCase(java.util.Locale.ROOT).contains("body_shell")) return true;
            if(hasBodyShellGroup(part.children())) return true;
        }
        return false;
    }
    static boolean isDzBody(SkinPart part) {
        return "主车体".equals(part.name())
                && part.children().stream().anyMatch(c -> "车身 · 外壳与涂装".equals(c.name()))
                && part.children().stream().anyMatch(c -> "客室 · 高靠背座席与窗帘".equals(c.name()));
    }

    private static Matrix4f findBody(List<SkinPart> parts, OpenPoseStack pose) {
        for (var part : parts) {
            pose.pushPose();
            part.transform().apply(pose);
            try {
                if (isDzBody(part)) {
                    pose.scale(-16, -16, 16);
                    pose.translate(0, .5f, 0);
                    var data = FloatBuffer.allocate(16);
                    pose.last().pose().store(data);
                    var result = new Matrix4f().set(data.array());
                    return Math.abs(result.determinant()) > 1e-6f ? result : null;
                }
                var child = findBody(part.children(), pose);
                if (child != null) return child;
            } finally {
                pose.popPose();
            }
        }
        return null;
    }
}
