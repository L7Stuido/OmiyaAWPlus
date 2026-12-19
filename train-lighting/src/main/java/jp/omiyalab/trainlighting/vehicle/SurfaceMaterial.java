package jp.omiyalab.trainlighting.vehicle;

import java.util.*;
import moe.plushie.armourers_workshop.core.skin.Skin;
import moe.plushie.armourers_workshop.core.skin.SkinTypes;
import moe.plushie.armourers_workshop.core.skin.part.SkinPart;
import moe.plushie.armourers_workshop.core.skin.geometry.SkinGeometryFace;
import moe.plushie.armourers_workshop.core.skin.geometry.cube.SkinCubeFace;
import moe.plushie.armourers_workshop.core.skin.geometry.mesh.SkinMeshFace;
import moe.plushie.armourers_workshop.core.math.OpenVector3f;
import moe.plushie.armourers_workshop.core.math.OpenRectangle3f;
import moe.plushie.armourers_workshop.core.math.OpenTransform3f;
import net.minecraft.client.Minecraft;
import moe.plushie.armourers_workshop.core.blockentity.SkinnableBlockEntity;

/** Rest-space deposits are shared by all instances. Only the amounts vary at draw time. */
public final class SurfaceMaterial {
    // The v20 decoder recreates both faces and bounds between classification and culling.
    // Opposite doors can have identical local boxes in different parts.
    private record Box(SkinPart part, OpenRectangle3f bounds, OpenTransform3f transform) {
        Box(SkinPart part, SkinCubeFace face) { this(part,face.boundingBox(),face.transform()); }
    }
    // v20 can rebuild a mesh while culling. Face ids start at zero in every mesh.
    private record Polygon(SkinPart part, OpenTransform3f transform, OpenVector3f a, OpenVector3f b,
                           OpenVector3f c, OpenVector3f d) {
        static Polygon of(SkinPart part, SkinMeshFace face) {
            var v=face.vertices();
            return new Polygon(part,face.transform(),v.get(0).position(),v.get(1).position(),v.get(2).position(),
                    v.size()==4 ? v.get(3).position() : null);
        }
    }
    private record Masks(Map<Box,int[]> boxes, Map<Polygon,Integer> polygons, Map<SkinGeometryFace,Integer> faces) {}
    private static final ThreadLocal<Masks> BAKING=new ThreadLocal<>();
    public static long submitting;

    public static void begin(Skin skin) {
        if (skin.type()!=SkinTypes.BLOCK) return;
        var sources=new ArrayList<SkinGeometryFace>();
        var geometry=new SurfaceGeometry(skin,sources);
        var masks=geometry.cabinLight;
        for (var surface:WeatherLayer.classify(geometry)) {
            int snow=Math.clamp(Math.round(15*surface.snow()),0,31);
            int dust=Math.clamp(Math.round(31*surface.dirt()),0,31);
            // Two seven-bit fields keep both signed UV2 shorts positive.
            // Marker, snow channel, snow weight and dust weight use 1+3+5+5 bits.
            int bits=8192 | surface.channel()<<10 | snow<<5 | dust;
            var face=sources.get(surface.face().id());
            masks.put(face,(masks.getOrDefault(face,0)&255) | (bits&127)<<8 | (bits>>7)<<24);
        }
        var boxes=new HashMap<Box,int[]>();
        var polygons=new HashMap<Polygon,Integer>();
        masks.forEach((face,value)->{
            var part=geometry.faceParts.get(face);
            if (face instanceof SkinCubeFace cube)
                boxes.computeIfAbsent(new Box(part,cube), ignored -> new int[6])[cube.direction().ordinal()]=value;
            if (face instanceof SkinMeshFace mesh) polygons.put(Polygon.of(part,mesh),value);
        });
        BAKING.set(new Masks(boxes,polygons,masks));
    }

    public static void end() { BAKING.remove(); }

    static int mask(SkinPart part, SkinGeometryFace face) {
        var masks=BAKING.get();
        if (masks==null) return 0;
        Integer direct=masks.faces.get(face);
        if (direct!=null) return direct;
        if (face instanceof SkinMeshFace mesh) return masks.polygons.getOrDefault(Polygon.of(part,mesh),0);
        if (face instanceof SkinCubeFace cube) {
            var values=masks.boxes.get(new Box(part,cube));
            if (values!=null) return values[cube.direction().ordinal()];
        }
        return 0;
    }

    public interface RenderState {
        long omiya$weather();
        int omiya$owner();
    }

    public static long amounts(SkinnableBlockEntity owner) {
        var mc=Minecraft.getInstance();
        if (!SurfaceScreen.enabled[0] || mc.level==null || !owner.isParent()) return 0;
        var state=SurfaceState.of(owner);
        if (!WeatherLayer.visible(state.weather) || !state.nearby(mc.gameRenderer.getMainCamera().getPosition(),SurfaceScreen.distance)) return 0;
        if (!SurfaceClient.isRevelation()) return 0;
        long bits=0;
        for (int i=0;i<8;i++) {
            int setting=i==SurfaceWeather.DIRT ? 3 : i==SurfaceWeather.WET ? 4 : 2;
            if (SurfaceScreen.enabled[setting]) bits|=((state.weather.amounts[i]*255L+5000)/10000)<<(i*8);
        }
        return bits;
    }
}
