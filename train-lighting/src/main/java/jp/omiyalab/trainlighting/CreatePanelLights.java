package jp.omiyalab.trainlighting;

import com.simibubi.create.content.contraptions.AbstractContraptionEntity;
import jp.omiyalab.omiyadoors.block.ConfigurableDoorBlockEntity;
import jp.omiyalab.omiyadoors.client.lighting.DoorLightingScene;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import net.neoforged.fml.ModList;
import org.joml.Matrix4d;
import org.joml.Vector3d;

/** Mounted blocks, including their material block entities, live in Create's local render world. */
final class CreatePanelLights {
    private static final boolean HAS_PANELS = ModList.get().isLoaded("dashpanels") && ModList.get().isLoaded("reverser_addon");
    private static final boolean HAS_DOORS = ModList.get().isLoaded("omiyadoors");
    private static final java.util.ArrayList<AbstractContraptionEntity> bodies=new java.util.ArrayList<>();

    static void selectWorldLights(WorldBlockLights lights) {
        for (var body:bodies) {
            if (body.isRemoved()) continue;
            var b=body.getBoundingBox();
            lights.includeWorld(b.minX,b.minY,b.minZ,b.maxX,b.maxY,b.maxZ);
        }
    }

    static void collect(ClientLevel level) {
        bodies.clear();
        for (var entity:level.entitiesForRendering()) {
            if (!(entity instanceof AbstractContraptionEntity body) || body.isRemoved()) continue;
            var train=body.getContraption();
            if (train==null) continue;
            bodies.add(body);
            var transform=new LocalLights.Transform() {
                public java.util.UUID bodyId() { return body.getUUID(); }
                private long tick=Long.MIN_VALUE;
                private float time;
                private Matrix4d matrix;
                public Vec3 point(Vec3 p,float partial) {
                    if (matrix==null || time!=partial || tick!=level.getGameTime()) {
                        var local = new PoseStack();
                        body.applyLocalTransforms(local, partial);
                        matrix = new Matrix4d().translation(Mth.lerp(partial, body.xOld, body.getX()),
                                Mth.lerp(partial, body.yOld, body.getY()), Mth.lerp(partial, body.zOld, body.getZ()))
                                .mul(local.last().pose());
                        time=partial;
                        tick=level.getGameTime();
                    }
                    var v=matrix.transformPosition(new Vector3d(p.x,p.y,p.z));
                    return new Vec3(v.x,v.y,v.z);
                }
            };
            var client = train.getOrCreateClientContraptionLazy();
            net.minecraft.world.level.BlockGetter view = client.getRenderLevel();
            LocalLights.watchOpticalView(view,transform);
            for (var entry : train.getBlocks().values()) {
                var pos = entry.pos();
                LocalLights.trackOptics(view, pos, transform);
                if (entry.state().hasBlockEntity()) LocalLights.trackCabin(view.getBlockEntity(pos), transform);
            }
            for (var be:client.renderedBlockEntityView) {
                if (HAS_PANELS && PanelLights.isPanel(be)) LocalLights.trackPanel(be,transform);
                if (HAS_DOORS && be instanceof ConfigurableDoorBlockEntity door) DoorLightingScene.mounted(door,body);
            }
        }
    }
}
