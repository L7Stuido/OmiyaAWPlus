package jp.omiyalab.trainlighting;

import java.io.IOException;
import java.util.zip.GZIPInputStream;
import java.util.Map;
import net.minecraft.world.phys.Vec3;

/** One rigid body's field. The grid axes and byte order match bake_dz38.py. */
final class CabinField {
    static final int X = 20, Y = 14, Z = 40, SIZE = X*Y*Z;
    static final Vec3 LOW = new Vec3(-5, -2, -10);
    private static final byte[] DATA = readBake();
    record Source(Vec3 point, float radius, Vec3 direction) {
        Source(Vec3 point, float radius) { this(point, radius, Vec3.ZERO); }
    }
    record Light(float red, float green, float blue) {
        static final Light DARK = new Light(0,0,0);
        Light(int rgb,int power) {
            this(linear(rgb>>16)*(power/255f),linear(rgb>>8)*(power/255f),linear(rgb)*(power/255f));
        }
        Light plus(Light other) {
            return new Light(red+other.red,green+other.green,blue+other.blue);
        }
    }
    static final class ModelLamp {
        final Source source;
        final int[] probes;
        final float[] weights;
        final float red,green,blue;
        ModelLamp(Source source,Light light,float[] baked) {
            this.source=source;
            red=light.red;
            green=light.green;
            blue=light.blue;
            int count=0;
            for(int i=0;i<SIZE;i++) if(reached(baked,i)) count++;
            probes=new int[count]; weights=new float[count*3];
            for(int i=0,j=0;i<SIZE;i++) {
                if(!reached(baked,i)) continue;
                probes[j]=i;
                for(int a=0;a<3;a++) weights[j*3+a]=baked[i+2*a*SIZE]-baked[i+(2*a+1)*SIZE];
                j++;
            }
        }
        private static boolean reached(float[] values,int i) {
            for(int a=0;a<6;a++) if(values[i+SIZE*a]>0) return true;
            return false;
        }
    }
    private final Map<Source, float[]> transport = new java.util.LinkedHashMap<>(16,.75f,true);
    private Map<Source, Light> last;
    private byte[] pixels;
    private static final byte[] DARK = new byte[SIZE*18];

    private static byte[] readBake() {
        try (var in = new GZIPInputStream(CabinField.class.getResourceAsStream("/dz38-light-field.gz"))) {
            byte[] bytes = in.readAllBytes();
            if (bytes.length != SIZE*(18+64)) throw new IOException("DZ38 field size mismatch");
            return bytes;
        } catch (IOException e) {
            throw new IllegalStateException("Cannot load DZ38 lighting", e);
        }
    }

    private ShellVolume volume;
    private byte[] doorField;
    private java.util.List<DoorOcclusion.FieldPose> previousDoors=java.util.List.of();
    private java.util.List<StainedGlass.FieldPart> previousGlass=java.util.List.of();
    void configure(ShellVolume value) {
        volume=value; last=null; transport.clear();
        doorField=null; previousDoors=java.util.List.of(); previousGlass=java.util.List.of();
    }
    void updateDoors(java.util.List<DoorOcclusion.FieldPose> doors,java.util.List<StainedGlass.FieldPart> glass) {
        if(DoorOcclusion.samePoses(previousDoors,doors) && StainedGlass.same(previousGlass,glass)) return;
        previousDoors=doors;
        previousGlass=glass;
        last=null;
        doorField=null;
        if(doors.isEmpty() && glass.isEmpty()) return;
        float[] mixed=null;
        var ray=new org.joml.Vector3f();
        var origin=new org.joml.Vector3f();
        var delta=new org.joml.Vector3f();
        var transmission=new org.joml.Vector3f();
        for(var lamp:volume.modelLamps) {
            var blockers=DoorOcclusion.blockers(doors,lamp.source.point,lamp.source.radius,volume.fieldScale);
            var filters=StainedGlass.near(glass,lamp.source.point,lamp.source.radius,volume.fieldScale);
            if(blockers.isEmpty() && filters.isEmpty()) continue;
            for(int j=0;j<lamp.probes.length;j++) {
                int i=lamp.probes[j];
                ray.set((float)(LOW.x+(i%X)*.5+.25-lamp.source.point.x),
                        (float)(LOW.y+(i/X%Y)*.5+.25-lamp.source.point.y),
                        (float)(LOW.z+(i/X/Y)*.5+.25-lamp.source.point.z));
                float open=blockers.isEmpty()?1:DoorOcclusion.fieldTransmission(blockers,ray,volume.fieldScale,origin,delta);
                transmission.set(open);
                if(open>0 && !filters.isEmpty()) {
                    var scale=volume.fieldScale;
                    float length=org.joml.Vector3f.length(ray.x*scale.x,ray.y*scale.y,ray.z*scale.z);
                    StainedGlass.transmit(filters,ray,length,delta,transmission);
                }
                if(transmission.x>=1 && transmission.y>=1 && transmission.z>=1) continue;
                if(mixed==null) mixed=volume.unboundedField.clone();
                for(int axis=0;axis<3;axis++) {
                    float w=lamp.weights[3*j+axis];
                    int k=3*(i+(axis*2+(w<0?1:0))*SIZE);
                    float amount=Math.abs(w);
                    mixed[k]-=lamp.red*amount*(1-transmission.x);
                    mixed[k+1]-=lamp.green*amount*(1-transmission.y);
                    mixed[k+2]-=lamp.blue*amount*(1-transmission.z);
                }
            }
        }
        if(mixed!=null) doorField=encode(mixed);
    }
    private int opacity(double x, double y, double z) {
        int i = (int)Math.floor((x-LOW.x)*8), j = (int)Math.floor((y-LOW.y)*8), k = (int)Math.floor((z-LOW.z)*8);
        if (i<0 || j<0 || k<0 || i>=X*4 || j>=Y*4 || k>=Z*4) return 0;
        return DATA[SIZE*18 + i + X*4*(j+Y*4*k)] & 255;
    }

    private void bake(Source lamp, float[] weights,boolean surfaceEmitter) {
        Vec3 p = lamp.point;
        for (int z=0; z<Z; z++) for (int y=0; y<Y; y++) for (int x=0; x<X; x++) {
            double dx=LOW.x+x*.5+.25-p.x, dy=LOW.y+y*.5+.25-p.y, dz=LOW.z+z*.5+.25-p.z;
            double wx=dx,wy=dy,wz=dz;
            if(volume!=null) {
                wx*=volume.fieldScale.x;
                wy*=volume.fieldScale.y;
                wz*=volume.fieldScale.z;
            }
            double d = Math.sqrt(wx*wx+wy*wy+wz*wz);
            if (d >= lamp.radius) continue;
            double visibility=1;
            if(!lamp.direction.equals(Vec3.ZERO)) {
                double ax=lamp.direction.x,ay=lamp.direction.y,az=lamp.direction.z;
                if(volume!=null) { ax*=volume.fieldScale.x; ay*=volume.fieldScale.y; az*=volume.fieldScale.z; }
                visibility=Math.max(0,(ax*wx+ay*wy+az*wz)/Math.max(.001,d*Math.sqrt(ax*ax+ay*ay+az*az)));
            }
            if (visibility == 0) continue;
            if(volume!=null) {
                visibility*=volume.transmission(p,dx,dy,dz,d,surfaceEmitter);
            } else {
                int previous = 0;
                for (double t=.18; t<d-.19; t+=.09) {
                    int alpha = opacity(p.x+dx*t/d,p.y+dy*t/d,p.z+dz*t/d);
                    if (alpha == 255) { visibility = 0; break; }
                    if (alpha > previous) visibility *= (255.-alpha)/(255.-previous);
                    previous = alpha;
                }
            }
            double falloff = 1-d/lamp.radius;
            int idx = x+X*(y+Y*z);
            double energy = visibility*falloff*falloff/((1+.4*d*d)*Math.max(.001,d));
            weights[idx] = (float)(energy*Math.max(-wx,0));
            weights[idx+SIZE] = (float)(energy*Math.max(wx,0));
            weights[idx+2*SIZE] = (float)(energy*Math.max(-wy,0));
            weights[idx+3*SIZE] = (float)(energy*Math.max(wy,0));
            weights[idx+4*SIZE] = (float)(energy*Math.max(-wz,0));
            weights[idx+5*SIZE] = (float)(energy*Math.max(wz,0));
        }
    }

    static float linear(int value) {
        double v = (value & 255) / 255.;
        return (float)(v <= .04045 ? v/12.92 : Math.pow((v+.055)/1.055, 2.4));
    }

    private static void accumulate(float[] mixed, float[] weights, Light light) {
        float r = light.red, g=light.green, b=light.blue;
        for (int i=0; i<weights.length; i++) {
            mixed[i*3] += weights[i]*r;
            mixed[i*3+1] += weights[i]*g;
            mixed[i*3+2] += weights[i]*b;
        }
    }

    // Runs on the shell baker. All instances using this skin share the finished field.
    static byte[] fixedLights(ShellVolume shell, Map<Source, Light> lamps,boolean includeDzBake) {
        if (lamps.isEmpty()) return includeDzBake?DATA:null;
        var field = new CabinField();
        field.volume = shell;
        float[] mixed = new float[SIZE*18];
        float[] weights = new float[SIZE*6];
        for (var lamp : lamps.entrySet()) {
            java.util.Arrays.fill(weights, 0);
            field.bake(lamp.getKey(), weights,true);
            accumulate(mixed, weights, lamp.getValue());
            var modelLamp=new ModelLamp(lamp.getKey(),lamp.getValue(),weights);
            if(modelLamp.probes.length>0) shell.modelLamps.add(modelLamp);
        }
        if(includeDzBake) for(int i=0;i<mixed.length;i++) mixed[i]+=(DATA[i]&255)/255f;
        shell.unboundedField=mixed;
        return encode(mixed);
    }

    private static byte[] encode(float[] mixed) {
        byte[] result = new byte[mixed.length];
        for (int i=0; i<mixed.length; i++)
            result[i]=(byte)Math.clamp(Math.round(255*mixed[i]),0,255);
        return result;
    }

    byte[] update(Map<Source, Light> lamps) {
        if (lamps.equals(last)) return pixels;
        // Preserve the most recent 16 switched-off lamp paths (about 4 MiB per cabin).
        // Active lamps are always retained even when the live set is larger.
        int excess = (int)transport.keySet().stream().filter(key -> !lamps.containsKey(key)).count()-16;
        var stale = transport.keySet().iterator();
        while (excess>0 && stale.hasNext()) {
            if (!lamps.containsKey(stale.next())) {
                stale.remove();
                excess--;
            }
        }
        byte[] base = doorField!=null ? doorField : volume == null ? DATA : volume.fixedField;
        if (lamps.isEmpty()) {
            last = Map.of();
            pixels = base == null ? DARK : base;
            return pixels;
        }
        float[] mixed = new float[SIZE*18];
        for (var entry : lamps.entrySet()) {
            if (entry.getValue().equals(Light.DARK)) continue;
            float[] weights = transport.computeIfAbsent(entry.getKey(), lamp -> {
                float[] result = new float[SIZE*6];
                bake(lamp, result,false);
                return result;
            });
            accumulate(mixed, weights, entry.getValue());
        }
        pixels = new byte[mixed.length];
        for (int i=0; i<mixed.length; i++)
            pixels[i]=(byte)Math.min(255,(base == null ? 0 : base[i] & 255)+Math.round(255*mixed[i]));
        last = Map.copyOf(lamps);
        return pixels;
    }
}
