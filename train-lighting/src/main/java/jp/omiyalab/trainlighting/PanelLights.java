package jp.omiyalab.trainlighting;

import com.shanhaii.dashpanels.reverser.content.*;
import jp.omiyalab.trainlighting.mixin.StatusLamp;
import jp.omiyalab.trainlighting.mixin.EndOfTrainLamp;
import org.joml.Matrix4f;
import com.shanhaii.dashpanels.reverser.content.client.IncandescentLamps;
import com.shanhaii.dashpanels.reverser.content.client.ModuleTransformGizmo;
import moth.boxxed.panels.api.module.Module;
import moth.boxxed.panels.api.module.config.ModuleConfigValue;
import moth.boxxed.panels.api.panel.AbstractPanelBlockEntity;
import moth.boxxed.panels.content.modules.IndicatorBulbModule;
import moth.boxxed.panels.content.modules.SevenSegmentModule;
import net.minecraft.client.Minecraft;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.phys.Vec3;
import java.lang.reflect.Field;

final class PanelLights {
    // DashPanels can reconstruct the Module from synced NBT while retaining this named socket.
    private record RoundLampKey(AbstractPanelBlockEntity panel,String name) {}
    private static final Field MR_SIGNAL = field(MRIndicatorModule.class, "signal");
    private static final Vec3 STATUS_LENS = new Vec3(.5/16,.035,1./16);
    private static final Vec3 DIAL = new Vec3(1./16,.045,1./16);
    private static final int WARNING_RED = 0xff2114;
    private static final Field ROUND_SIGNAL = field(RoundLightModule.class, "signal");
    private static final Field ROUND_WHITE = field(RoundLightModule.class, "white");
    private static final Field ROUND_COLOR = field(RoundLightModule.class, "lightColor");
    // 108/109 use the same lamp type without the 110 shape, clock and editor API.
    private static final boolean HAS_LAMP_MODES = field(RoundLightModule.class, "rectangle") != null;
    private static final Field ROTOR_COLOR = field(RedRotorLightModule.class, "lightColor");
    private static final Field ROTOR_SIGNAL = field(RedRotorLightModule.class, "signal");
    private static Field field(Class<?> type, String name) {
        try { return type.getField(name); }
        catch (NoSuchFieldException ignored) {
            try { var f = type.getDeclaredField(name); return f.trySetAccessible() ? f : null; }
            catch (NoSuchFieldException absent) { return null; }
        }
    }
    static boolean isPanel(BlockEntity be) { return be instanceof AbstractPanelBlockEntity; }
    static boolean hasBakedStrips(BlockEntity be) {
        for (var entry:((AbstractPanelBlockEntity)be).getModules())
            if (entry.getValue() instanceof RoundLightModule lamp && lamp.getName().startsWith("客室预烘灯")) return true;
        return false;
    }
    static void collect(BlockEntity be, LocalLights.Transform transform, float partial) {
        var panel = (AbstractPanelBlockEntity) be;
        boolean revelation = GaugeBacklight.active();
        boolean acceptsExternal = LocalLights.externalPanelLights(transform);
        float instrumentPower = revelation ? .035f * GaugeBacklight.lampOutput() : .8f;
        float instrumentRadius = revelation ? .95f : 2.25f;
        for (var entry : panel.getModules()) {
            var module = entry.getValue();
            boolean external = acceptsExternal && ExternalLightSettings.enabled(module);
            int rgb;
            float brightness, radius;
            Vec3 center;
            try {
                if (module instanceof IndicatorBulbModule bulb) {
                    rgb = ((IndicatorBulbModule) ModuleTransformGizmo.previewTransform(bulb)).color.getTextureDiffuseColor();
                    brightness = instrumentPower * IncandescentLamps.sample(bulb,0,bulb.lit); radius = instrumentRadius;
                    center = new Vec3(.06,.05,.09);
                } else if (module instanceof SevenSegmentModule digits) {
                    if (!external || digits.display.isBlank()) continue;
                    rgb = digits.color.getTextColor();
                    brightness = instrumentPower;
                    radius = instrumentRadius;
                    center = new Vec3(3./16,.035,2./16);
                } else if (module instanceof RoundLightModule round && ROUND_SIGNAL != null) {
                    collectRoundLamp(new RoundLampKey(panel,entry.getKey()),round,transform,partial,revelation,external);
                    continue;
                } else if (module instanceof com.shanhaii.dashpanels.reverser.content.ElectronicDisplayModule screen) {
                    if (!screen.emissiveRenderConfig().get()) continue;
                    double w = screen.widthConfig().get()/16, h = screen.heightConfig().get()/16;
                    var colors = DisplayEmission.colors(screen,partial);
                    var pose = PanelGeometry.model(module);
                    for (int i=0; i<colors.length; i++) {
                        if (colors[i] == 0) continue;
                        var point = new Vec3((.25+.5*(i&1))*w,.035,(.25+.5*(i>>1))*h);
                        emit(panel,transform,partial,pose,point,colors[i],(float)Math.min(1,w*h)*.25f,4,new Vec3(0,1,0),0,external);
                    }
                    continue;
                } else if (module instanceof StatusLamp lamp) {
                    rgb = WARNING_RED; center = STATUS_LENS; radius = instrumentRadius;
                    brightness = instrumentPower * IncandescentLamps.sample(module,0,lamp.omiyaLampLit());
                } else if (module instanceof MRIndicatorModule && MR_SIGNAL != null) {
                    rgb = WARNING_RED; center = STATUS_LENS; radius = instrumentRadius;
                    brightness = instrumentPower * IncandescentLamps.sample(module,0,MR_SIGNAL.getDouble(module)>0);
                } else if (module instanceof TrainControlModule controller) {
                    var pose = PanelGeometry.model(module);
                    int state = controller.status();
                    for (int channel=0; channel<3; channel++) {
                        boolean on = switch (channel) {
                            case 0 -> state==TrainControlModule.CONFLICT || state==TrainControlModule.ISOLATED;
                            case 1 -> state==TrainControlModule.RECEIVING || state==TrainControlModule.ISOLATED;
                            default -> state==TrainControlModule.TRANSMITTING;
                        };
                        var point = new Vec3(.625/16,1.1/16,(3.025-channel)/16);
                        int color = channel==0 ? WARNING_RED : channel==1 ? 0xffce13 : 0x35ed49;
                        emit(panel,transform,partial,pose,point,color,instrumentPower * IncandescentLamps.sample(module,channel,on),instrumentRadius,null,-1,external);
                    }
                    continue;
                } else if (module instanceof SpeedometerModule || module instanceof DualSpeedometerModule
                        || module instanceof DualPressureMeterModule || module instanceof DualIndicatorModule
                        || module instanceof EndOfTrainLamp) {
                    if (module instanceof EndOfTrainLamp eot) {
                        emit(panel,transform,partial,PanelGeometry.model(module),new Vec3(3.5/16,.04,1./16),
                                eot.omiyaLampColor(),.8f,2,null,-1,external);
                    }
                    center = DIAL;
                    rgb = revelation ? 0xffbe84 : 0xf9f9ed;
                    brightness = instrumentPower;
                    radius = instrumentRadius;
                } else if (module instanceof RedRotorLightModule && ROTOR_SIGNAL != null) {
                    rgb = lampRgb(selectedColor(module, ROTOR_COLOR, DyeColor.RED), true);
                    var preview = (RedRotorLightModule)ModuleTransformGizmo.previewTransform(module);
                    var settings = (RoundLampSettings)(Object)preview;
                    float rangeScale = (float)settings.omiyaLightBrightness();
                    double halfAngle = settings.omiyaBeamAngle();
                    float glow = IncandescentLamps.sample(module,0,ROTOR_SIGNAL.getDouble(module)>0);
                    brightness = glow * rangeScale;
                    if (halfAngle <= 0 || glow <= .001f || brightness*.5f <= .001f) continue;
                    center = new Vec3(.125,.1875,.125);
                    // Use the same client world and partial tick as RedRotorLightModule.render.
                    double ticks = (double)net.minecraft.client.Minecraft.getInstance().level.getGameTime() + partial;
                    var direction = RotorPhase.direction(preview, ticks);
                    var pose = PanelGeometry.model(preview);
                    var origin = PanelGeometry.point(pose,center);
                    var local = origin.add(Vec3.atLowerCornerOf(panel.getBlockPos()));
                    var axis = PanelGeometry.point(pose,center.add(direction)).subtract(origin).normalize();
                    LocalLights.addRotorLamp(transform,local,partial,rgb,brightness,axis,cosineCutoff(halfAngle),rangeScale,external);
                    continue;
                } else continue;
            } catch (IllegalAccessException ignored) { continue; }

            emit(panel,transform,partial,PanelGeometry.model(module),center,rgb,brightness,radius,null,-1,external);
        }
    }

    private static void collectRoundLamp(RoundLampKey key,RoundLightModule round,LocalLights.Transform transform,
                                         float partial,boolean revelation,boolean external) throws IllegalAccessException {
        var preview = (RoundLightModule) ModuleTransformGizmo.previewTransform(round);
        var settings = (RoundLampSettings)(Object)preview;
        float rangeScale = (float)settings.omiyaLightBrightness();
        double halfAngle = settings.omiyaBeamAngle();
        boolean powered = ROUND_SIGNAL.getDouble(round)>0;
        if (round.getName().startsWith("客室预烘灯") && transform.bodyId()!=null) {
            if (powered) BodyDraw.litCabins.add(OcclusionBodies.id(transform));
            if (LocalLights.projectedCar(transform)) {
                var point=PanelGeometry.point(PanelGeometry.model(preview),new Vec3(1.25/16,.28/16,.75/16));
                LocalLights.poweredStrip(transform,point.add(Vec3.atLowerCornerOf(key.panel().getBlockPos())),
                        powered ? rangeScale : 0);
            }
            return;
        }
        double hz = HAS_LAMP_MODES ? preview.flashHz() : 0;
        var client = Minecraft.getInstance();
        boolean sizePreview = HAS_LAMP_MODES && client.screen instanceof ModuleTransformGizmo.Editor editor
                && editor.sorr$previewLampSize(preview);
        float brightness;
        if (sizePreview) brightness = 1f;
        else if (hz > 0) {
            double ticks = client.level == null ? partial : (double)client.level.getGameTime() + partial;
            brightness = powered && RoundLightModule.flashOn(ticks, hz) ? 1f : 0f;
        } else brightness = IncandescentLamps.sample(round,0,powered);
        // A dark half-cycle still owns its fixed map and spatial slot. Only its intensity changes.
        if (halfAngle <= 0 || brightness <= .001f && !(hz > 0 && powered)) {
            LocalLights.touchRoundLamp(key);
            return;
        }
        DyeColor legacyColor = ROUND_WHITE != null && ROUND_WHITE.getBoolean(round) ? DyeColor.WHITE : DyeColor.RED;
        int rgb = lampRgb(selectedColor(round, ROUND_COLOR, legacyColor), false);
        boolean rectangle = HAS_LAMP_MODES && preview.rectangular();
        float diameter = (float)preview.diameter();
        float halfLength = rectangle ? (float)preview.lengthMeters()*.5f : 1.45f/16*diameter;
        float halfWidth = rectangle ? (float)preview.widthMeters()*.5f : halfLength;
        // Match the old disk's size response using the rectangle's geometric mean span.
        float size = rectangle ? (float)Math.sqrt(halfLength*halfWidth)/(1.45f/16) : diameter;
        float output = (float)Math.sqrt(size) * rangeScale;
        brightness *= output;
        float radius = 8f * output;
        // Keep a long strip's emitters near its visible plane.
        double lift = rectangle ? Math.min(.002,Math.min(halfLength,halfWidth)*.5) : halfLength*.5;
        var center = new Vec3(1.25/16,.28/16 + lift,.75/16);
        var pose = PanelGeometry.model(preview);
        var origin = PanelGeometry.point(pose,center);
        var x = PanelGeometry.point(pose,center.add(1,0,0)).subtract(origin);
        var z = PanelGeometry.point(pose,center.add(0,0,1)).subtract(origin);
        var normal = PanelGeometry.point(pose,center.add(0,1,0)).subtract(origin).normalize();
        var local = origin.add(Vec3.atLowerCornerOf(key.panel().getBlockPos()));
        if (LocalLights.projectedCar(transform) && !rectangle && Math.abs(normal.y)<.6) {
            // Wall-mounted end lamps use their real emission axis. A stock round
            // lamp spans 110 degrees and otherwise lights its own nose from behind.
            float range=Math.min(48f,2.25f*radius);
            LocalLights.projectGround(transform,local,partial,rgb,brightness,range,normal,-5f);
            return;
        }
        var saved = (RoundLampSettings)(Object)round;
        boolean previewRange = preview != round && (settings.omiyaLightBrightness()!=saved.omiyaLightBrightness()
                || HAS_LAMP_MODES && rectangle!=round.rectangular()
                || (rectangle ? preview.lengthMeters()!=round.lengthMeters() || preview.widthMeters()!=round.widthMeters()
                              : preview.diameter()!=round.diameter()));
        if (rectangle) {
            LocalLights.addRectLamp(key,transform,local,partial,rgb,brightness,radius,normal,x.normalize(),
                    halfLength*(float)x.length(),halfWidth*(float)z.length(),cosineCutoff(halfAngle),rangeScale,previewRange,revelation,external);
        } else {
            float scaledLens = halfLength*(float)Math.sqrt(x.cross(z).length());
            LocalLights.addRoundLamp(key,transform,local,partial,rgb,brightness,radius,normal,x.normalize(),
                    scaledLens,cosineCutoff(halfAngle),rangeScale,previewRange,revelation,external);
        }
    }

    private static float cosineCutoff(double halfAngle) {
        return Math.min(Math.nextDown(1f), (float)Math.cos(Math.toRadians(halfAngle)));
    }

    private static DyeColor selectedColor(Module module, Field color, DyeColor fallback) throws IllegalAccessException {
        // The colour-enabled 108 owns this option before the config screen is first opened.
        if (color != null && color.get(ModuleTransformGizmo.previewTransform(module)) instanceof ModuleConfigValue<?, ?> option
                && option.get() instanceof DyeColor dye) return dye;
        return fallback;
    }

    private static int lampRgb(DyeColor dye, boolean rotor) {
        if (dye == DyeColor.RED) return rotor ? 0xff1c09 : 0xff190c;
        if (!rotor && dye == DyeColor.WHITE) return 0xffeacc;
        return dye.getTextureDiffuseColor();
    }

    private static void emit(AbstractPanelBlockEntity panel, LocalLights.Transform transform, float partial,
                             Matrix4f pose, Vec3 center, int rgb, float brightness, float radius, Vec3 direction,float cone,boolean external) {
        if (brightness <= .001f) return;
        var origin = PanelGeometry.point(pose, center);
        if (direction != null) direction = PanelGeometry.point(pose,center.add(direction)).subtract(origin).normalize();
        var local = origin.add(Vec3.atLowerCornerOf(panel.getBlockPos()));
        LocalLights.addPanelLight(transform,local,partial,rgb,brightness,radius,direction,cone,external);
    }
}
