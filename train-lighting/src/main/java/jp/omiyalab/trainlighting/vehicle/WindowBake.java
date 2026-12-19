package jp.omiyalab.trainlighting.vehicle;

import moe.plushie.armourers_workshop.core.math.OpenPoseStack;
import moe.plushie.armourers_workshop.core.math.OpenVector3f;
import moe.plushie.armourers_workshop.core.skin.texture.SkinPaintTypes;
import moe.plushie.armourers_workshop.core.skin.texture.SkinTextureData;
import net.minecraft.world.phys.Vec3;

import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.IdentityHashMap;
import java.util.List;

/** Closed, body-local side elevations. Z runs along the rails, Y down from the lights. */
public final class WindowBake {
    public static final int LENGTH=384, WIDTH=32, HEIGHT=16;
    private static final int COLS=LENGTH*3, ROWS=192;
    private final byte[][] glass = new byte[2][COLS*ROWS];
    private final float[][] depth = new float[2][COLS*ROWS];
    private final float[][] opaque = new float[2][COLS*ROWS];
    private final double[] sides = new double[2];
    private final double extent;
    private final List<Vec3> lights;
    private record Point(double x,double row,double col,double u,double v) {}

    public WindowBake(VehicleDoorModel model, OpenVector3f rotation, Vec3 origin, double extent, List<Vec3> lights) {
        this.extent=extent;
        this.lights=lights;
        var images = new IdentityHashMap<SkinTextureData,VehicleDoorShadows.Alpha>();
        for (var parts : List.of(model.shellParts(), model.opticalParts())) {
            for (var part:parts) {
                var matrix=model.transform(part,0,false,rotation).last().pose();
                for (var geometry:part.chain().getLast().part().geometries()) for (var face:geometry.faces()) {
                    if (!face.isVisible()) continue;
                    var tex=face.texturePos();
                    var pose=new OpenPoseStack();
                    face.transform().apply(pose);
                    Point first=null,previous=null;
                    for (var vertex:face.vertices()) {
                        if (vertex.color().paintType()==SkinPaintTypes.NONE) continue;
                        var p=vertex.position().transforming(pose.last().pose()).transforming(matrix);
                        var uv=vertex.textureCoords();
                        var point=new Point(p.x()+origin.x, -(p.y()+origin.y)*ROWS/4.,
                                ((p.z()+origin.z)/extent+1)*COLS*.5,
                                uv.x()/tex.totalWidth(),uv.y()/tex.totalHeight());
                        if (previous!=null) raster(first,previous,point,vertex.color().alpha(),
                                images.computeIfAbsent(tex.data(),VehicleDoorShadows::alpha));
                        if (first==null) first=point;
                        else previous=point;
                    }
                }
            }
        }
        for (int side=0;side<2;side++) {
            int pixels=0;
            for (int i=0;i<glass[side].length;i++) {
                if (depth[side][i]>0 && opaque[side][i]<depth[side][i]-.16) {
                    sides[side]+=depth[side][i];
                    pixels++;
                } else glass[side][i]=0;
            }
            if (pixels>128) sides[side]/=pixels;
            else sides[side]=0;
        }
    }

    private void raster(Point a,Point b,Point c,int opacity,VehicleDoorShadows.Alpha image) {
        double dz1=b.col-a.col,dy1=b.row-a.row,dz2=c.col-a.col,dy2=c.row-a.row;
        double det=dz1*dy2-dz2*dy1;
        if (Math.abs(det)<1e-6) return;
        int left=Math.max(0,(int)Math.min(a.col,Math.min(b.col,c.col)));
        int right=Math.min(COLS-1,(int)Math.max(a.col,Math.max(b.col,c.col)));
        int top=Math.max(0,(int)Math.min(a.row,Math.min(b.row,c.row)));
        int bottom=Math.min(ROWS-1,(int)Math.max(a.row,Math.max(b.row,c.row)));
        for (int row=top;row<=bottom;row++) for (int col=left;col<=right;col++) {
            double z=col+.5-a.col,y=row+.5-a.row;
            double f=(z*dy2-y*dz2)/det,g=(y*dz1-z*dy1)/det;
            if (f<0 || g<0 || f+g>1) continue;
            double x=a.x+f*(b.x-a.x)+g*(c.x-a.x);
            float d=(float)Math.abs(x);
            if (d<.7 || d>3.5) continue;
            int alpha=opacity;
            if (image.pixels()!=null) {
                int u=Math.clamp((int)((a.u+f*(b.u-a.u)+g*(c.u-a.u))*image.width()),0,image.width()-1);
                int v=Math.clamp((int)((a.v+f*(b.v-a.v)+g*(c.v-a.v))*image.height()),0,image.height()-1);
                alpha=opacity*(image.pixels()[v*image.width()+u]&255)/255;
            }
            int side=x<0?0:1,i=row*COLS+col;
            if (alpha>=248) opaque[side][i]=Math.max(d,opaque[side][i]);
            else if (alpha>0 && d>depth[side][i]) {
                depth[side][i]=d;
                glass[side][i]=(byte)(255-alpha);
            }
        }
    }

    public boolean usable() { return sides[0]>0 || sides[1]>0; }

    public String digest() {
        try {
            var digest=MessageDigest.getInstance("SHA-256");
            var params=ByteBuffer.allocate(24*(1+lights.size()));
            params.putDouble(extent).putDouble(sides[0]).putDouble(sides[1]);
            for (var lamp:lights) params.putDouble(lamp.x).putDouble(lamp.y).putDouble(lamp.z);
            digest.update(params.array());
            digest.update(glass[0]);
            return HexFormat.of().formatHex(digest.digest(glass[1]));
        } catch (NoSuchAlgorithmException e) { throw new AssertionError(e); }
    }

    // One trilinear lookup at runtime. Each ray goes through the closed glazing
    // plane, with opaque frames in front of or immediately behind a pane winning.
    public byte[] volume() {
        byte[] out=new byte[LENGTH*WIDTH*HEIGHT*2];
        for (int side=0;side<2;side++) {
            double wall=sides[side];
            if (wall==0) continue;
            for (int h=1;h<HEIGHT;h++) for (int w=0;w<WIDTH;w++) {
                double x=1.+6.*w/(WIDTH-1),drop=6.*h/(HEIGHT-1);
                if (x<=wall || w==WIDTH-1) continue;
                double reach=Math.min(1,(x-wall)*2)*Math.min(1,(7-x)*.65);
                for (int j=0;j<LENGTH;j++) {
                    double z=(2.*j/(LENGTH-1)-1)*extent;
                    double light=0;
                    for (var lamp:lights) {
                        double dz=z-lamp.z;
                        if (Math.abs(dz)>4.5) continue;
                        double lx=side==0?-lamp.x:lamp.x;
                        if (lx>=wall) continue;
                        double t=(wall-lx)/(x-lx);
                        double y=(drop+lamp.y)*t-lamp.y;
                        int row=(int)(y*ROWS/4.);
                        int col=(int)(((lamp.z+t*dz)/extent+1)*COLS*.5);
                        if (row<0 || row>=ROWS || col<0 || col>=COLS) continue;
                        double energy=(glass[side][row*COLS+col]&255)/255.;
                        double falloff=1+.14*(x-lx)*(x-lx)+.42*dz*dz+.07*drop*drop;
                        light+=energy*6/(falloff*falloff);
                    }
                    int index=((side*HEIGHT+h)*WIDTH+w)*LENGTH+j;
                    out[index]=(byte)Math.round(255*reach*(1-Math.exp(-light)));
                }
            }
        }
        return out;
    }
}
