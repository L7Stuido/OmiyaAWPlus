package jp.omiyalab.trainlighting;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.*;
import javax.imageio.ImageIO;
import moe.plushie.armourers_workshop.core.math.OpenPoseStack;
import moe.plushie.armourers_workshop.core.skin.Skin;
import moe.plushie.armourers_workshop.core.skin.geometry.SkinGeometryFace;
import moe.plushie.armourers_workshop.core.skin.part.SkinPart;
import moe.plushie.armourers_workshop.core.skin.texture.SkinTextureData;
import moe.plushie.armourers_workshop.core.skin.texture.SkinPaintTypes;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.opengl.*;
import org.lwjgl.system.MemoryUtil;

/** A rest-pose optical volume fitted to the actual saved mesh, in block-relative coordinates. */
final class ShellVolume {
    private record Vertex(float x,float y,float z,float u,float v) {}
    private record Triangle(Vertex a,Vertex b,Vertex c,SkinTextureData image,int alpha,Vector3f normal) {}
    record Panel(int axis,Vector3f lo,Vector3f hi,double area) {}
    List<Panel> lightPanels=List.of();
    private final Vector3f origin, extent;
    private final int nx,ny,nz;
    private final float rate;
    private final byte[] cells;
    private byte[] occupiedBricks;
    private byte[] occupiedBricks16;
    private byte[] occupiedBricks32;
    final Matrix4f blockToGrid, fieldToBlock;
    final Vector3f fieldScale;
    private final Matrix4f fieldToVoxel;
    byte[] fixedField;
    // Static hull transmission is shared by every placement. Only door transmission
    // varies per instance. Store just probes reached by each authored lamp.
    final List<CabinField.ModelLamp> modelLamps=new ArrayList<>();
    float[] unboundedField;

    private ShellVolume(Vector3f lo,Vector3f hi,Matrix4f dzMount) {
        var span=new Vector3f(hi).sub(lo).max(new Vector3f(.01f));
        // Keep the pixel-sized bars of ordinary rolling stock. Bound very large imports.
        float longest=Math.max(span.x,Math.max(span.y,span.z));
        rate=Math.min(24f,Math.min(380f/longest,(float)Math.cbrt(6_000_000.0/(span.x*span.y*span.z))));
        origin=new Vector3f(lo).sub(1/rate,1/rate,1/rate);
        nx=(int)Math.ceil(span.x*rate)+3;
        ny=(int)Math.ceil(span.y*rate)+3;
        nz=(int)Math.ceil(span.z*rate)+3;
        cells=new byte[nx*ny*nz];
        extent=new Vector3f(nx,ny,nz).div(rate);
        blockToGrid=new Matrix4f().scaling(1/extent.x,1/extent.y,1/extent.z).translate(-origin.x,-origin.y,-origin.z);
        // Keep working space around smaller cars for light falling on nearby ground.
        fieldToBlock=dzMount!=null ? new Matrix4f(dzMount) :
                new Matrix4f().translation((lo.x+hi.x)*.5f,lo.y,(lo.z+hi.z)*.5f)
                .scale(Math.max(1,span.x/3.1f),Math.max(1,span.y/3.6f),Math.max(1,span.z/13f)).translate(0,.5f,0);
        fieldScale=fieldToBlock.getScale(new Vector3f());
        fieldToVoxel=new Matrix4f().scaling(rate).translate(-origin.x,-origin.y,-origin.z).mul(fieldToBlock);
    }

    static ShellVolume bake(Skin skin,boolean named,Matrix4f dzMount) throws IOException {
        var triangles=new ArrayList<Triangle>();
        var lo=new Vector3f(Float.POSITIVE_INFINITY);
        var hi=new Vector3f(Float.NEGATIVE_INFINITY);
        var moving=new HashSet<String>();
        skin.animations().forEach(a -> a.animators().forEach(t -> { if(!t.keyframes().isEmpty()) moving.add(t.bone()); }));
        var pose=new OpenPoseStack();
        pose.scale(-1f/16,-1f/16,1f/16);
        collect(skin.parts(),pose,named,moving,triangles,lo,hi);
        if(triangles.isEmpty()) return null;
        var volume=new ShellVolume(lo,hi,dzMount);
        volume.lightPanels=lightPanels(triangles);
        var images=new IdentityHashMap<SkinTextureData,BufferedImage>();
        var materials=new IdentityHashMap<SkinTextureData,Emission>();
        var inverse=volume.fieldToBlock.invert(new Matrix4f());
        var patches=new LinkedHashMap<EmitterCell,EmitterPatch>();
        for(var t:triangles) {
            var image=decode(t.image,images);
            volume.raster(t,image);
            if(image==null) continue;
            if(!materials.containsKey(t.image))
                materials.put(t.image,emission(t.image,image,images,dzMount==null));
            var material=materials.get(t.image);
            if(material!=null) volume.collectLight(t,material,patches);
        }
        volume.occupiedBricks=volume.buildOccupiedBricks();
        volume.occupiedBricks16=coarsenOccupiedBricks(volume.occupiedBricks,Math.max(1,volume.nx>>3),
                Math.max(1,volume.ny>>3),Math.max(1,volume.nz>>3));
        volume.occupiedBricks32=coarsenOccupiedBricks(volume.occupiedBricks16,Math.max(1,volume.nx>>4),
                Math.max(1,volume.ny>>4),Math.max(1,volume.nz>>4));
        var emitters=new LinkedHashMap<CabinField.Source,CabinField.Light>();
        for(var patch:patches.values()) patch.addTo(emitters,inverse,volume.rate);
        volume.fixedField=CabinField.fixedLights(volume,emitters,dzMount!=null);
        if(Boolean.getBoolean("omiya.lightTrace")) System.out.println("[omiya.shell] "+skin.customName()+" triangles="+triangles.size()+" grid="+volume.nx+"x"+volume.ny+"x"+volume.nz+" bounds="+lo+".."+hi);
        return volume;
    }

    private static BufferedImage decode(SkinTextureData data,Map<SkinTextureData,BufferedImage> images) throws IOException {
        if(data==null || data.bytes().length==0) return null;
        if(!images.containsKey(data)) images.put(data,ImageIO.read(new ByteArrayInputStream(data.bytes())));
        return images.get(data);
    }

    private static void collect(List<SkinPart> parts,OpenPoseStack pose,boolean inherited,Set<String> moving,
                                List<Triangle> output,Vector3f lo,Vector3f hi) {
        for(var part:parts) {
            if(moving.contains(part.name())) continue;
            boolean selected=inherited || ShellNames.applies(part) || CabinMount.isDzBody(part);
            pose.pushPose();
            part.transform().apply(pose);
            if(selected) for(var geometry:part.geometries()) for(var face:geometry.faces()) {
                if(face.isVisible()) append(face,pose,output,lo,hi);
            }
            collect(part.children(),pose,selected,moving,output,lo,hi);
            pose.popPose();
        }
    }

    private static void append(SkinGeometryFace face,OpenPoseStack pose,List<Triangle> output,Vector3f lo,Vector3f hi) {
        pose.pushPose();
        face.transform().apply(pose);
        var tex=face.texturePos();
        Vertex first=null,previous=null;
        for(var v:face.vertices()) {
            if(v.color().paintType()==SkinPaintTypes.NONE) continue;
            var pos=v.position().transforming(pose.last().pose());
            var point=new Vector3f(pos.x(),pos.y(),pos.z());
            if(!point.isFinite()) break;
            lo.min(point); hi.max(point);
            var uv=v.textureCoords();
            var next=new Vertex(pos.x(),pos.y(),pos.z(),uv.x()/tex.totalWidth(),uv.y()/tex.totalHeight());
            if(previous!=null) {
                var n=v.normal().transforming(pose.last().normal());
                var normal=new Vector3f(n.x(),n.y(),n.z());
                if(normal.lengthSquared()>1e-10f) normal.normalize();
                output.add(new Triangle(first,previous,next,tex.data(),v.color().alpha(),normal));
            }
            if(first==null) first=next;
            else previous=next;
        }
        pose.popPose();
    }

    private static List<Panel> lightPanels(List<Triangle> triangles) {
        var panels=new HashMap<Long,Panel>();
        for (var t:triangles) {
            var a=new Vector3f(t.a.x,t.a.y,t.a.z);
            var b=new Vector3f(t.b.x,t.b.y,t.b.z);
            var c=new Vector3f(t.c.x,t.c.y,t.c.z);
            var lo=new Vector3f(a).min(b).min(c);
            var hi=new Vector3f(a).max(b).max(c);
            int axis=new Vector3f(hi).sub(lo).minComponent();
            if (hi.get(axis)-lo.get(axis)>.0001f) continue;
            double area=.5*b.sub(a).cross(c.sub(a)).length();
            if (area<.0001) continue;
            long key=((long)Math.round(lo.get(axis)*4096)<<2)|axis;
            var p=panels.get(key);
            if (p!=null) { lo.min(p.lo); hi.max(p.hi); area+=p.area; }
            panels.put(key,new Panel(axis,lo,hi,area));
        }
        return panels.values().stream().sorted(Comparator.comparingDouble(Panel::area).reversed()).limit(96).toList();
    }

    private static int pixel(BufferedImage image,float u,float v) {
        int x=Math.floorMod((int)Math.floor(u*image.getWidth()),image.getWidth());
        int y=Math.floorMod((int)Math.floor(v*image.getHeight()),image.getHeight());
        return image.getRGB(x,y);
    }

    private record Emission(BufferedImage colour,BufferedImage specular) {}

    private static Emission emission(SkinTextureData texture,BufferedImage albedo,
                                     Map<SkinTextureData,BufferedImage> images,boolean readSpecular) throws IOException {
        if(texture.properties().isEmissive()) return new Emission(albedo,null);
        BufferedImage specular=null;
        for(var variant:texture.variants()) {
            var properties=variant.properties();
            if(properties.isNormal()) continue;
            if(properties.isSpecular()) {
                if(readSpecular) specular=decode(variant,images);
            } else if(properties.isEmissive()) {
                var glow=decode(variant,images);
                if(glow!=null) return new Emission(glow,null);
            }
        }
        return specular==null ? null : new Emission(albedo,specular);
    }

    private record EmitterCell(int x,int y,int z,int side) {}
    private static final class EmitterPatch {
        double area,x,y,z,r,g,b;
        final Vector3f normal=new Vector3f();

        void add(float px,float py,float pz,Vector3f n,int rgb,float weight) {
            area+=weight;
            x+=px*weight; y+=py*weight; z+=pz*weight;
            normal.fma(weight,n);
            r+=((rgb>>16)&255)*weight; g+=((rgb>>8)&255)*weight; b+=(rgb&255)*weight;
        }

        void addTo(Map<CabinField.Source,CabinField.Light> lamps,Matrix4f inverse,float rate) {
            if(area<=0 || normal.lengthSquared()<1e-20f) return;
            normal.normalize();
            // Keep the source on the emitting side of its own rasterised sheet.
            var point=new Vector3f((float)(x/area),(float)(y/area),(float)(z/area)).fma(1.8f/rate,normal);
            inverse.transformPosition(point);
            var n=inverse.transformDirection(new Vector3f(normal)).normalize();
            int rgb=((int)Math.round(r/area)<<16)|((int)Math.round(g/area)<<8)|(int)Math.round(b/area);
            lamps.put(new CabinField.Source(new Vec3(point),5f,new Vec3(n)),
                    new CabinField.Light(rgb,(int)Math.round(255*Math.min(1,area*12))));
        }
    }

    private void collectLight(Triangle t,Emission material,Map<EmitterCell,EmitterPatch> patches) {
        var ab=new Vector3f(t.b.x-t.a.x,t.b.y-t.a.y,t.b.z-t.a.z);
        var ac=new Vector3f(t.c.x-t.a.x,t.c.y-t.a.y,t.c.z-t.a.z);
        double area=.5*ab.cross(ac,new Vector3f()).length();
        if(area<1e-10 || !t.normal.isFinite()) return;
        float span=Math.max(length(t.b,t.c),Math.max(ab.length(),ac.length()));
        float uSpan=Math.max(Math.abs(t.b.u-t.a.u),Math.abs(t.c.u-t.a.u))*material.colour.getWidth();
        float vSpan=Math.max(Math.abs(t.b.v-t.a.v),Math.abs(t.c.v-t.a.v))*material.colour.getHeight();
        int rows=Math.clamp((int)Math.ceil(Math.max(span*8,Math.max(uSpan,vSpan))),1,128);
        float unitArea=(float)(area/(rows*rows));
        int axis=t.normal.maxComponent();
        int side=axis*2+(t.normal.get(axis)<0?1:0);
        for(int row=0;row<rows;row++) for(int col=0;col<rows-row;col++) {
            // Centroids of both orientations of equal-area subtriangles.
            for(int half=0;half<(col+row==rows-1?1:2);half++) {
                float offset=(half+1)/3f;
                float u=(col+offset)/rows,v=(row+offset)/rows,w=1-u-v;
                float tu=w*t.a.u+u*t.b.u+v*t.c.u,tv=w*t.a.v+u*t.b.v+v*t.c.v;
                int colour=pixel(material.colour,tu,tv);
                int alpha=colour>>>24;
                int power=material.specular==null?255:pixel(material.specular,tu,tv)>>>24;
                if(material.specular!=null && power==255) continue;
                if(alpha==0 || (colour&0xffffff)==0 || power==0) continue;
                float x=t.a.x+u*ab.x+v*ac.x,y=t.a.y+u*ab.y+v*ac.y,z=t.a.z+u*ab.z+v*ac.z;
                var key=new EmitterCell((int)Math.floor(x*2),(int)Math.floor(y*2),(int)Math.floor(z*2),side);
                patches.computeIfAbsent(key,ignored->new EmitterPatch())
                        .add(x,y,z,t.normal,colour,unitArea*(alpha/255f)*(power/255f)*(t.alpha/255f));
            }
        }
    }

    private void raster(Triangle t,BufferedImage image) {
        // Walk half-voxel rows along the short altitude and sample the full span.
        // Each row interpolates the original face UV before sampling the texture.
        Vertex a=t.a,b=t.b,c=t.c;
        if(length(b,c)>length(a,b)) { Vertex tmp=a;a=c;c=tmp; }
        if(length(a,c)>length(a,b)) { Vertex tmp=b;b=c;c=tmp; }
        var ab=new Vector3f(b.x-a.x,b.y-a.y,b.z-a.z);
        var ac=new Vector3f(c.x-a.x,c.y-a.y,c.z-a.z);
        float width=ab.length();
        if(width<1e-7f) return;
        int rows=Math.max(1,(int)Math.ceil(ab.cross(ac,new Vector3f()).length()/width*rate*2));
        for(int j=0;j<=rows;j++) {
            float v=(float)j/rows;
            int steps=Math.max(1,(int)Math.ceil(width*(1-v)*rate*2));
            for(int i=0;i<=steps;i++) {
                float u=(1-v)*i/steps,w=1-u-v;
                int x=(int)((w*a.x+u*b.x+v*c.x-origin.x)*rate);
                int y=(int)((w*a.y+u*b.y+v*c.y-origin.y)*rate);
                int z=(int)((w*a.z+u*b.z+v*c.z-origin.z)*rate);
                int alpha=t.alpha;
                if(image!=null) alpha=alpha*(pixel(image,w*a.u+u*b.u+v*c.u,w*a.v+u*b.v+v*c.v)>>>24)/255;
                int idx=x+nx*(y+ny*z);
                if(alpha>(cells[idx]&255)) cells[idx]=(byte)alpha;
            }
        }
    }
    private static float length(Vertex a,Vertex b) {
        return org.joml.Vector3f.distance(a.x,a.y,a.z,b.x,b.y,b.z);
    }

    // Walk every crossed voxel, including a thin sheet which would fit between two ray samples.
    double transmission(Vec3 source,double dx,double dy,double dz,double distance,boolean surfaceEmitter) {
        var a=fieldToVoxel.transformPosition(source.toVector3f());
        var v=fieldToVoxel.transformDirection(new Vector3f((float)dx,(float)dy,(float)dz));
        // Model emitters have already been lifted off the emitting triangle.
        // The destination is a volume probe, so keep nearby thin partitions.
        if(distance<=1e-7) return 1;
        double start=surfaceEmitter?0:Math.min(.001/distance,1);
        double stop=1-Math.min(.001/distance,1);
        if(start>=stop) return 1;
        a.fma((float)start,v);
        int x=(int)Math.floor(a.x),y=(int)Math.floor(a.y),z=(int)Math.floor(a.z);
        int sx=(int)Math.signum(v.x),sy=(int)Math.signum(v.y),sz=(int)Math.signum(v.z);
        double tx=firstBoundary(a.x,x,sx,v.x),ty=firstBoundary(a.y,y,sy,v.y),tz=firstBoundary(a.z,z,sz,v.z);
        double stepX=1./Math.abs(v.x),stepY=1./Math.abs(v.y),stepZ=1./Math.abs(v.z);
        double visibility=1;
        int previous=0;
        while(true) {
            int alpha=x<0||y<0||z<0||x>=nx||y>=ny||z>=nz?0:cells[x+nx*(y+ny*z)]&255;
            if(alpha==255) return 0;
            if(alpha>previous) visibility*=(255.-alpha)/(255.-previous);
            previous=alpha;
            double next=Math.min(tx,Math.min(ty,tz));
            if(next>=stop-start) return visibility;
            if(tx<=next) { x+=sx; tx+=stepX; }
            if(ty<=next) { y+=sy; ty+=stepY; }
            if(tz<=next) { z+=sz; tz+=stepZ; }
        }
    }

    private static double firstBoundary(float at,int cell,int step,float delta) {
        return step==0?Double.POSITIVE_INFINITY:((step>0?cell+1:cell)-at)/delta;
    }

    // Direction is expressed per block travelled in the lamp's local frame.
    // Emit all increases in opacity, including the distance to the first solid.
    void depthEvents(Vector3f originUV,Vector3f dirUV,float radius,int receiverBias,FixedLampBake.Events events) {
        double lo=.008,hi=Math.min(radius,events.solid);
        for(int a=0;a<3;a++) {
            float origin=originUV.get(a), direction=dirUV.get(a);
            if(Math.abs(direction)<1e-12) {
                if(origin<0 || origin>=1) return;
                continue;
            }
            double t0=-origin/direction,t1=(1-origin)/direction;
            lo=Math.max(lo,Math.min(t0,t1));
            hi=Math.min(hi,Math.max(t0,t1));
        }
        if(lo>=hi) return;
        double t=lo;
        double start=Math.min((lo+hi)*.5,lo+1e-6);
        double x0=(originUV.x+dirUV.x*start)*nx, y0=(originUV.y+dirUV.y*start)*ny, z0=(originUV.z+dirUV.z*start)*nz;
        int x=Math.clamp((int)Math.floor(x0),0,nx-1),y=Math.clamp((int)Math.floor(y0),0,ny-1),z=Math.clamp((int)Math.floor(z0),0,nz-1);
        double vx=dirUV.x*nx,vy=dirUV.y*ny,vz=dirUV.z*nz;
        int sx=(int)Math.signum(vx),sy=(int)Math.signum(vy),sz=(int)Math.signum(vz);
        double stepX=1/Math.abs(vx),stepY=1/Math.abs(vy),stepZ=1/Math.abs(vz);
        double tx=sx==0?Double.POSITIVE_INFINITY:start+((sx>0?x+1:x)-x0)/vx;
        double ty=sy==0?Double.POSITIVE_INFINITY:start+((sy>0?y+1:y)-y0)/vy;
        double tz=sz==0?Double.POSITIVE_INFINITY:start+((sz>0?z+1:z)-z0)/vz;
        int previous=0;
        while(x>=0&&x<nx&&y>=0&&y<ny&&z>=0&&z<nz) {
            int alpha=cells[x+nx*(y+ny*z)]&255;
            if(alpha==255) {
                events.stop((float)t,receiverBias);
                return;
            }
            if(alpha>previous) {
                float weight=(255-alpha)/(255f-previous);
                events.filter((float)t,weight,weight,weight);
            }
            previous=alpha;
            t=Math.min(tx,Math.min(ty,tz));
            if(t>=hi) return;
            if(tx<=t) { x+=sx; tx+=stepX; }
            if(ty<=t) { y+=sy; ty+=stepY; }
            if(tz<=t) { z+=sz; tz+=stepZ; }
        }
    }
    // A voxel mask starts at the front of the rasterized cell, up to one
    // cell before the actual receiving face. Encode that scale in world blocks.
    int receiverBias(Matrix4f lampToGrid) {
        Matrix4f inverse=lampToGrid.invertAffine(new Matrix4f());
        var edge=inverse.getScale(new Vector3f());
        float width=Math.max(edge.x/nx,Math.max(edge.y/ny,edge.z/nz));
        return Math.clamp(Math.round(1024*Math.min(.16f,1.02f*width)),0,255);
    }
    org.joml.Vector3i clearanceSeed(Vec3 local) {
        var p=fieldToVoxel.transformPosition(local.toVector3f());
        return new org.joml.Vector3i((int)Math.floor(p.x),(int)Math.floor(p.y),(int)Math.floor(p.z));
    }

    LampClearance clearance(org.joml.Vector3i seed) {
        return LampClearance.find(cells,nx,ny,nz,seed);
    }

    boolean coversProbeFootprint(Vec3 source,float radius,LampClearance empty) {
        if (empty==LampClearance.NONE) return false;
        var p=fieldToVoxel.transformPosition(source.toVector3f());
        for (int axis=0;axis<3;axis++) {
            int cellsOnAxis=axis==0?nx:(axis==1?ny:nz);
            // The furthest trilinear neighbour is one probe pitch along each
            // axis. Include the normal displacement applied when reading the field.
            float reach=(radius+.14f+.5f*fieldScale.get(axis))*rate;
            float coordinate=p.get(axis);
            if (coordinate-reach<empty.low().get(axis)*cellsOnAxis ||
                    coordinate+reach>empty.high().get(axis)*cellsOnAxis) return false;
        }
        return true;
    }

    // Level 3 of the same 3D texture describes 8³ base cells per brick.
    // Mark neighbouring bricks when their linear-filter footprint can see a cell.
    // An odd trailing partial brick is traversed at base resolution by the shader.
    private byte[] buildOccupiedBricks() {
        int bx=Math.max(1,nx>>3), by=Math.max(1,ny>>3), bz=Math.max(1,nz>>3);
        byte[] occupied=new byte[bx*by*bz];
        if(nx<8 || ny<8 || nz<8) return occupied;
        for(int z=0;z<nz;z++) for(int y=0;y<ny;y++) for(int x=0;x<nx;x++) {
            if(cells[x+nx*(y+ny*z)]==0) continue;
            if(x==0 || x==nx-1 || y==0 || y==ny-1 || z==0 || z==nz-1) {
                // The existing shell sampler repeats at its boundaries. Keep the
                // same opposite-edge contributions when linear filtering a ray.
                for(int dz=-1;dz<=1;dz++) for(int dy=-1;dy<=1;dy++) for(int dx=-1;dx<=1;dx++) {
                    int i=Math.floorMod(x+dx,nx)>>3;
                    int j=Math.floorMod(y+dy,ny)>>3;
                    int k=Math.floorMod(z+dz,nz)>>3;
                    if(i<bx && j<by && k<bz) occupied[i+bx*(j+by*k)]=(byte)255;
                }
                continue;
            }
            for(int k=Math.max(0,(z-1)>>3);k<=Math.min(bz-1,(z+1)>>3);k++)
                for(int j=Math.max(0,(y-1)>>3);j<=Math.min(by-1,(y+1)>>3);j++)
                    for(int i=Math.max(0,(x-1)>>3);i<=Math.min(bx-1,(x+1)>>3);i++)
                        occupied[i+bx*(j+by*k)]=(byte)255;
        }
        // Higher mip levels can map a partial final brick into an otherwise
        // valid coarse cell. Keep those edge bricks occupied at every distance.
        if(nx%8!=0) for(int z=0;z<bz;z++) for(int y=0;y<by;y++) occupied[(bx-1)+bx*(y+by*z)]=(byte)255;
        if(ny%8!=0) for(int z=0;z<bz;z++) for(int x=0;x<bx;x++) occupied[x+bx*((by-1)+by*z)]=(byte)255;
        if(nz%8!=0) for(int y=0;y<by;y++) for(int x=0;x<bx;x++) occupied[x+bx*(y+by*(bz-1))]=(byte)255;
        return occupied;
    }

    private static byte[] coarsenOccupiedBricks(byte[] source,int width,int height,int depth) {
        int nextWidth=Math.max(1,width>>1),nextHeight=Math.max(1,height>>1),nextDepth=Math.max(1,depth>>1);
        byte[] result=new byte[nextWidth*nextHeight*nextDepth];
        for(int z=0;z<nextDepth;z++) for(int y=0;y<nextHeight;y++) for(int x=0;x<nextWidth;x++) {
            int destination=x+nextWidth*(y+nextHeight*z);
            int sourceEndX=x==nextWidth-1?width:Math.min(width,2*x+2);
            int sourceEndY=y==nextHeight-1?height:Math.min(height,2*y+2);
            int sourceEndZ=z==nextDepth-1?depth:Math.min(depth,2*z+2);
            for(int sourceZ=2*z;sourceZ<sourceEndZ && result[destination]==0;sourceZ++)
                for(int sourceY=2*y;sourceY<sourceEndY && result[destination]==0;sourceY++)
                    for(int sourceX=2*x;sourceX<sourceEndX;sourceX++) {
                        if(source[sourceX+width*(sourceY+height*sourceZ)]!=0) {
                            result[destination]=(byte)255;
                            break;
                        }
                    }
        }
        return result;
    }

    int upload() {
        int previous=GL11.glGetInteger(GL12.GL_TEXTURE_BINDING_3D),align=GL11.glGetInteger(GL11.GL_UNPACK_ALIGNMENT);
        int id=GL11.glGenTextures();
        var data=MemoryUtil.memAlloc(cells.length);
        try {
            data.put(cells).flip();
            GL11.glBindTexture(GL12.GL_TEXTURE_3D,id);
            GL11.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT,1);
            GL11.glTexParameteri(GL12.GL_TEXTURE_3D,GL11.GL_TEXTURE_MIN_FILTER,GL11.GL_LINEAR);
            GL11.glTexParameteri(GL12.GL_TEXTURE_3D,GL11.GL_TEXTURE_MAG_FILTER,GL11.GL_LINEAR);
            GL12.glTexImage3D(GL12.GL_TEXTURE_3D,0,GL30.GL_R8,nx,ny,nz,0,GL11.GL_RED,GL11.GL_UNSIGNED_BYTE,data);
            if(occupiedBricks!=null && nx>=8 && ny>=8 && nz>=8) {
                // Coarse levels conservatively OR the occupied 8-cell bricks.
                GL11.glTexParameteri(GL12.GL_TEXTURE_3D,GL11.GL_TEXTURE_MIN_FILTER,GL11.GL_LINEAR_MIPMAP_NEAREST);
                GL11.glTexParameteri(GL12.GL_TEXTURE_3D,GL12.GL_TEXTURE_MAX_LEVEL,5);
                GL11.glTexParameterf(GL12.GL_TEXTURE_3D,GL12.GL_TEXTURE_MAX_LOD,5f);
                for(int level=1;level<3;level++)
                    GL12.glTexImage3D(GL12.GL_TEXTURE_3D,level,GL30.GL_R8,nx>>level,ny>>level,nz>>level,0,
                            GL11.GL_RED,GL11.GL_UNSIGNED_BYTE,0L);
                data.clear().put(occupiedBricks).flip();
                GL12.glTexImage3D(GL12.GL_TEXTURE_3D,3,GL30.GL_R8,nx>>3,ny>>3,nz>>3,0,GL11.GL_RED,GL11.GL_UNSIGNED_BYTE,data);
                byte[] level4=coarsenOccupiedBricks(occupiedBricks,nx>>3,ny>>3,nz>>3);
                data.clear().put(level4).flip();
                GL12.glTexImage3D(GL12.GL_TEXTURE_3D,4,GL30.GL_R8,Math.max(1,nx>>4),Math.max(1,ny>>4),Math.max(1,nz>>4),
                        0,GL11.GL_RED,GL11.GL_UNSIGNED_BYTE,data);
                byte[] level5=coarsenOccupiedBricks(level4,Math.max(1,nx>>4),Math.max(1,ny>>4),Math.max(1,nz>>4));
                data.clear().put(level5).flip();
                GL12.glTexImage3D(GL12.GL_TEXTURE_3D,5,GL30.GL_R8,Math.max(1,nx>>5),Math.max(1,ny>>5),Math.max(1,nz>>5),
                        0,GL11.GL_RED,GL11.GL_UNSIGNED_BYTE,data);
            }
            return id;
        } finally {
            GL11.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT,align);
            GL11.glBindTexture(GL12.GL_TEXTURE_3D,previous);
            MemoryUtil.memFree(data);
        }
    }

    void appendDimensions(DoorTable table) { table.put(nx,ny,nz,0); }

    void appendPacked(DoorTable table) {
        for (int i=0;i<cells.length;i+=16) table.put(word(i),word(i+4),word(i+8),word(i+12));
        appendPacked(table,occupiedBricks);
        appendPacked(table,occupiedBricks16);
        appendPacked(table,occupiedBricks32);
    }

    private static void appendPacked(DoorTable table,byte[] values) {
        for(int i=0;i<values.length;i+=16)
            table.put(word(values,i),word(values,i+4),word(values,i+8),word(values,i+12));
    }

    private static int word(byte[] values,int offset) {
        int value=0;
        for(int j=0;j<4 && offset+j<values.length;j++) value|=(values[offset+j]&255)<<(8*j);
        return value;
    }

    private int word(int offset) {
        int value=0;
        for (int j=0;j<4 && offset+j<cells.length;j++) value|=(cells[offset+j]&255)<<(8*j);
        return value;
    }
}
