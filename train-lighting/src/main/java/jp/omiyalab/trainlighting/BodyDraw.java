package jp.omiyalab.trainlighting;

import net.irisshaders.iris.gl.uniform.DynamicUniformHolder;
import net.irisshaders.iris.layer.BufferSourceWrapper;
import net.irisshaders.iris.layer.OuterWrappedRenderType;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.client.renderer.RenderType;
import java.util.ArrayDeque;
import java.util.LinkedHashMap;
import java.util.UUID;
import jp.omiyalab.trainlighting.mixin.IrisBufferLayers;

/** The source of a queued object and the source of the active draw are independent. Render thread only. */
public final class BodyDraw {
    private static int submitting, drawing;
    static final it.unimi.dsi.fastutil.ints.IntOpenHashSet litCabins=new it.unimi.dsi.fastutil.ints.IntOpenHashSet();
    public static boolean cabinLit() { return drawing!=0 && litCabins.contains(drawing); }
    private static Runnable changed,climateChanged,windChanged;
    private static long weather;

    public static long weather(long next) {
        long old=weather;
        weather=next;
        if ((int)old!=(int)next && climateChanged!=null) climateChanged.run();
        if (old>>>32!=next>>>32 && windChanged!=null) windChanged.run();
        return old;
    }
    private record Batch(RenderType type,int owner) {}
    private static final LinkedHashMap<Batch,RenderType> bodyTypes = new LinkedHashMap<>(64,.75f,true);
    private static final ArrayDeque<Integer> outerDraws = new ArrayDeque<>();

    public static boolean active() { return LocalLights.drawOwners(); }
    public static boolean independent() { return LocalLights.independentDrawOwners(); }
    public static boolean submitting() { return submitting != 0; }
    public static int submittedOwner() { return submitting; }
    public static int owner(UUID uuid) { return OcclusionBodies.id(uuid); }
    public static int submit(int owner) {
        int previous=submitting;
        submitting=owner;
        return previous;
    }
    public static void register(DynamicUniformHolder uniforms) {
        uniforms.uniform1i("omiyaClimate", () -> (int)weather, listener -> climateChanged=listener);
        uniforms.uniform1i("omiyaWindSnow", () -> (int)(weather>>>32), listener -> windChanged=listener);
        uniforms.uniform1i("omiyaBodyDraw", () -> drawing, listener -> changed = listener);
    }
    public static int overrideDraw(int owner) {
        int old=drawing;
        drawing=owner;
        if (old!=owner && changed!=null) changed.run();
        return old;
    }

    /** Keep Iris's nested entity/material shards intact. Different draws can share the same buffer source. */
    public static MultiBufferSource buffers(MultiBufferSource original,int owner) {
        // Iris applies wrapExactlyOnce as buffers are requested. Place the marker downstream
        // of its existing entity layers so their unwrap cannot strip the physical origin.
        if (original instanceof BufferSourceWrapper wrapped && wrapped instanceof IrisBufferLayers layers)
            return new BufferSourceWrapper(buffers(wrapped.getOriginal(),owner),layers.omiya$typeChanger());
        return new BufferSourceWrapper(original, type -> type(type,owner));
    }
    private static RenderType type(RenderType type,int owner) {
        var key=new Batch(type,owner);
        var wrapped=bodyTypes.get(key);
        if (wrapped==null) {
            if (bodyTypes.size()>=256) bodyTypes.pollFirstEntry();
            var marker=new RenderStateShard("omiya:body",() -> outerDraws.push(overrideDraw(owner)),
                    () -> overrideDraw(outerDraws.pop())) {};
            wrapped=new OuterWrappedRenderType("omiya:body",type,marker);
            bodyTypes.put(key,wrapped);
        }
        return wrapped;
    }
}
