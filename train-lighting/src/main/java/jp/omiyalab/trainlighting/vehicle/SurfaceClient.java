package jp.omiyalab.trainlighting.vehicle;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.sublevel.ClientSubLevel;
import java.util.*;
import moe.plushie.armourers_workshop.compat.client.renderer.AbstractRenderPipeline;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.*;
import net.minecraft.client.gui.screens.options.OptionsScreen;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.client.event.*;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.network.PacketDistributor;
import org.joml.Quaternionf;

public final class SurfaceClient {
    private static final Map<SurfaceState,ChalkTiles> cache=new IdentityHashMap<>();
    private static BlockPos writing;
    private static boolean pressed,sampling;
    private static long frame;
    private static final org.joml.Vector3f position=new org.joml.Vector3f();
    private static final boolean IRIS=net.neoforged.fml.ModList.get().isLoaded("iris");

    public static boolean isRevelation() {
        if (!IRIS || !net.irisshaders.iris.api.v0.IrisApi.getInstance().isShaderPackInUse()) return false;
        String name=net.irisshaders.iris.Iris.getCurrentPackName();
        return name!=null && name.startsWith("Revelation-dev-AW-train");
    }

    public static void register() {
        SurfaceScreen.load();
        moe.plushie.armourers_workshop.core.client.bake.BakedGeometryFace.partMask=SurfaceMaterial::mask;
        var bus=NeoForge.EVENT_BUS;
        bus.addListener(SurfaceClient::options);
        bus.addListener(SurfaceClient::input);
        bus.addListener(SurfaceClient::tick);
        bus.addListener(SurfaceClient::render);
        bus.addListener(EventPriority.LOWEST, SurfaceClient::worldGlass);
        bus.addListener((RenderFrameEvent.Post event) -> AbstractRenderPipeline.discardWorldGlass());
        bus.addListener(SurfaceClient::logout);
    }

    private static void worldGlass(RenderLevelStageEvent event) {
        var stage = event.getStage();
        if (stage != RenderLevelStageEvent.Stage.AFTER_CUTOUT_BLOCKS &&
                stage != RenderLevelStageEvent.Stage.AFTER_PARTICLES) return;
        if (IRIS && net.irisshaders.iris.api.v0.IrisApi.getInstance().isRenderingShadowPass()) return;
        if (stage == RenderLevelStageEvent.Stage.AFTER_CUTOUT_BLOCKS) {
            // Fabulous composites separate particle and terrain depths. Keep its native sheet path.
            if (!Minecraft.useShaderTransparency() && (!IRIS || isRevelation() ||
                    !net.irisshaders.iris.api.v0.IrisApi.getInstance().isShaderPackInUse())) {
                AbstractRenderPipeline.beginWorldGlass();
            }
        } else {
            // RailX flushes at AFTER_BLOCK_ENTITIES, legacy DP crew at AFTER_PARTICLES.
            // REV already completed this queue before Iris switched framebuffers.
            AbstractRenderPipeline.finishWorldGlass();
        }
    }

    private static void options(ScreenEvent.Init.Post event) {
        if (!(event.getScreen() instanceof OptionsScreen screen)) return;
        int w=62;
        for (int row=0;row<screen.height-16;row++) {
            int y=1+(row/2)*2;
            int x=row%2==0?screen.width-w-4:4;
            int top=y;
            if (screen.children().stream().anyMatch(c->c instanceof AbstractWidget a && a.visible
                    && a.getRight()>x && a.getX()<x+w && a.getBottom()>top && a.getY()<top+15)) continue;
            event.addListener(Button.builder(Component.literal("车体表面"),b->
                    Minecraft.getInstance().setScreen(new SurfaceScreen(screen,ItemStack.EMPTY)))
                    .bounds(x,y,w,15).build());
            return;
        }
    }

    private static void input(InputEvent.InteractionKeyMappingTriggered event) {
        var mc=Minecraft.getInstance();
        if (!event.isUseItem() || mc.player==null || mc.screen!=null) return;
        var stack=mc.player.getMainHandItem();
        if (!SurfaceTools.tool(stack)) return;
        event.setCanceled(true);
        event.setSwingHand(false);
        if (net.minecraft.client.gui.screens.Screen.hasControlDown() && stack.is(SurfaceTools.CHALK.get())) {
            sampling=true;
            pressed=true;
        } else if (mc.player.isShiftKeyDown() && !stack.is(SurfaceTools.CLEAR.get())) {
            mc.setScreen(new SurfaceScreen(null,stack));
            writing=null;
        } else pressed=true;
    }

    private static void tick(ClientTickEvent.Post event) {
        var mc=Minecraft.getInstance();
        boolean active=pressed || mc.options.keyUse.isDown();
        boolean sample=sampling;
        pressed=sampling=false;
        if (!active || mc.screen!=null || mc.player==null || mc.isPaused()
                || !SurfaceTools.tool(mc.player.getMainHandItem())) {
            writing=null;
            return;
        }
        if (!sample && (!SurfaceScreen.enabled[0] || !SurfaceScreen.enabled[1])) {
            mc.player.displayClientMessage(Component.literal("请在选项 → 车体表面中开启粉笔字迹"),true);
            writing=null;
            return;
        }
        if (writing!=null && mc.player.getMainHandItem().is(SurfaceTools.CLEAR.get())) return;
        var eye=mc.player.getEyePosition();
        var end=eye.add(mc.player.getLookAngle().scale(mc.player.blockInteractionRange()));
        SurfaceState.Hit best=null;
        for (var owner:SurfaceState.CLIENT) {
            var hit=SurfaceState.of(owner).pick(mc.player,eye,end,VehicleDoorSync.animationTick(mc.level));
            if (hit!=null && (best==null || hit.t()<best.t())) best=hit;
        }
        if (best==null) { writing=null; return; }
        var pos=best.state().owner.getBlockPos();
        if (sample || net.minecraft.client.gui.screens.Screen.hasControlDown() && mc.player.getMainHandItem().is(SurfaceTools.CHALK.get())) {
            if (writing==null && sample)
                moe.plushie.armourers_workshop.core.skin.door.IntegratedDoorSample.request(pos);
            writing=pos;
            return;
        }
        PacketDistributor.sendToServer(new SurfaceTools.Use(pos,!pos.equals(writing),0,0));
        writing=pos;
    }

    private static void logout(ClientPlayerNetworkEvent.LoggingOut event) {
        release();
        SurfaceState.CLIENT.clear();
        writing=null;
        pressed=false;
    }

    static void settingsChanged() {
        if (!SurfaceScreen.enabled[0]) {
            release();
            for (var owner:SurfaceState.CLIENT) SurfaceState.of(owner).releaseGeometry();
            SurfaceGeometry.discardUnused();
        }
    }

    private static void release() {
        cache.values().forEach(ChalkTiles::close);
        cache.clear();
        WeatherLayer.release();
    }

    private static void render(RenderLevelStageEvent event) {
        if (event.getStage()!=RenderLevelStageEvent.Stage.AFTER_BLOCK_ENTITIES) return;
        if (!SurfaceScreen.enabled[0]) {
            release();
            return;
        }
        if (!SurfaceScreen.enabled[2] && !SurfaceScreen.enabled[3] && !SurfaceScreen.enabled[4]) WeatherLayer.release();
        var mc=Minecraft.getInstance();
        if (SurfaceState.CLIENT.isEmpty() && cache.isEmpty()) return;
        var camera=event.getCamera().getPosition();
        float partial=event.getPartialTick().getGameTimeDeltaPartialTick(false);
        double now=VehicleDoorSync.animationTick(mc.level)+partial;
        frame++;
        boolean revelation=isRevelation();
        for (var owner:SurfaceState.CLIENT) {
            if (owner.isRemoved() || owner.getLevel()!=mc.level) continue;
            var state=SurfaceState.of(owner);
            boolean chalk=SurfaceScreen.enabled[1] && !state.strokes.isEmpty();
            boolean weather=!revelation && WeatherLayer.visible(state.weather);
            if (!(chalk || weather) || !state.nearby(camera,SurfaceScreen.distance)) continue;
            var geometry=state.geometry();
            if (geometry==null) continue;
            var poses=event.getPoseStack();
            var sub=SurfaceState.SABLE ? Sable.HELPER.getContaining(mc.level,owner.getBlockPos()) : null;
            var body=sub instanceof ClientSubLevel client ? client.renderPose(partial) : null;
            var anchor=state.anchor();
            var delta=(body==null ? anchor : body.transformPosition(anchor)).subtract(camera);
            poses.pushPose();
            poses.translate(delta.x,delta.y,delta.z);
            if (body!=null) {
                poses.mulPose(new Quaternionf(body.orientation()));
                poses.scale((float)body.scale().x(),(float)body.scale().y(),(float)body.scale().z());
            }
            var rotation=state.rotation();
            var buffers=mc.renderBuffers().bufferSource();
            Vec3 localEye=(body==null ? camera : body.transformPositionInverse(camera)).subtract(anchor);
            if (weather) WeatherLayer.draw(state,geometry,poses,localEye,now);
            if (!chalk) {
                poses.popPose();
                continue;
            }
            var pages=cache.computeIfAbsent(state,key->new ChalkTiles());
            pages.lastDraw=frame;
            pages.update(state,geometry);
            var matrices=new IdentityHashMap<SurfaceGeometry.Region,moe.plushie.armourers_workshop.core.math.OpenMatrix4f>();
            for (var entry:pages.tiles.entrySet()) {
                var tile=entry.getValue();
                var matrix=matrices.computeIfAbsent(entry.getKey().region(),region->{
                    var transform=rotation.copy();
                    var motion=region.motion(state.car(),now);
                    if (motion!=null) transform.multiply(motion);
                    return transform;
                });
                var a=SurfaceGeometry.apply(matrix,tile.origin);
                var u=SurfaceGeometry.apply(matrix,tile.origin.add(tile.u)).subtract(a);
                var v=SurfaceGeometry.apply(matrix,tile.origin.add(tile.v)).subtract(a);
                var center=a.add(u.add(v).scale(.5));
                if (localEye.distanceToSqr(center)>SurfaceScreen.distance*SurfaceScreen.distance) continue;
                var n=u.cross(v).normalize();
                if (n.dot(localEye.subtract(a))<0) n=n.scale(-1);
                a=a.add(n.scale(.00065));
                int light=LevelRenderer.getLightColor(mc.level,BlockPos.containing(state.world(anchor.add(center).add(n.scale(.02)))));
                var type=RenderType.entityTranslucent(tile.name);
                var buffer=buffers.getBuffer(type);
                vertex(buffer,poses.last(),a,n,0,0,light);
                vertex(buffer,poses.last(),a.add(u),n,1,0,light);
                vertex(buffer,poses.last(),a.add(u).add(v),n,1,1,light);
                vertex(buffer,poses.last(),a.add(v),n,0,1,light);
                buffers.endBatch(type);
            }
            poses.popPose();
        }
        cache.entrySet().removeIf(entry->{
            if (entry.getValue().lastDraw==frame) return false;
            entry.getValue().close();
            return true;
        });
    }

    static VertexConsumer point(VertexConsumer buffer,PoseStack.Pose pose,Vec3 p) {
        position.set((float)p.x,(float)p.y,(float)p.z).mulPosition(pose.pose());
        return buffer.addVertex(position.x,position.y,position.z);
    }

    private static void vertex(VertexConsumer buffer,PoseStack.Pose pose,Vec3 p,Vec3 n,float u,float v,int light) {
        point(buffer,pose,p).setColor(-1).setUv(u,v)
                .setOverlay(OverlayTexture.NO_OVERLAY).setLight(light).setNormal(pose,(float)n.x,(float)n.y,(float)n.z);
    }
}
