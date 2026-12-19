package jp.omiyalab.trainlighting.vehicle;

import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Sparse half-block pages in a surface plane. Texels are clipped to the actual triangle. */
final class ChalkTiles implements AutoCloseable {
    private int size;
    private double scale;
    record Page(SurfaceGeometry.Region region,Vec3 normal,int height,int x,int y) {}
    static final class Tile {
        final DynamicTexture texture;
        final ResourceLocation name;
        final Vec3 origin,u,v;
        boolean dirty;
        int count;
        Tile(Vec3 origin,Vec3 u,Vec3 v,int size) {
            this.origin=origin;
            this.u=u;
            this.v=v;
            texture=new DynamicTexture(size,size,true);
            name=Minecraft.getInstance().getTextureManager().register("omiya_chalk",texture);
        }
        void close() { Minecraft.getInstance().getTextureManager().release(name); }
    }
    final Map<Page,Tile> tiles=new HashMap<>();
    int applied,generation=-1;
    long lastDraw;

    void update(SurfaceState state,SurfaceGeometry model) {
        int resolution=SurfaceScreen.distance<=24 ? 128 : 256;
        if (generation!=state.generation || size!=resolution) {
            size=resolution;
            scale=2.*size;
            close();
            generation=state.generation;
        }
        if (applied==state.strokes.size()) return;
        int stop=Math.min(state.strokes.size(),applied+32);
        while (applied<stop) {
            var stamp=state.strokes.get(applied++);
            if (stamp.face()<0 || stamp.face()>=model.faces.size()) continue;
            var target=model.faces.get(stamp.face());
            double radius=Math.max(.85/scale,Math.abs(stamp.width())*.0005);
            var area=new AABB(stamp.from(),stamp.to()).inflate(radius+.001);
            target.region().root.visit(area,face->{
                if ((face.flags()&SurfaceGeometry.DENY)!=0 || face.normal().dot(target.normal())<.93) return;
                if (Math.abs(face.a().subtract(stamp.to()).dot(face.normal()))>.002) return;
                paint(face,stamp,radius);
            });
        }
        tiles.values().removeIf(tile->{
            if (tile.count==0) { tile.close(); return true; }
            if (tile.dirty) { tile.texture.upload(); tile.dirty=false; }
            return false;
        });
    }

    private void paint(SurfaceGeometry.Face face,SurfaceState.Stroke stroke,double radius) {
        var n=face.normal();
        var u=n.cross(Math.abs(n.y)<.9 ? new Vec3(0,1,0) : new Vec3(1,0,0)).normalize();
        var v=n.cross(u);
        var a=face.a(); var b=face.b(); var c=face.c();
        double ax=a.dot(u),ay=a.dot(v);
        double bx=b.dot(u)-ax,by=b.dot(v)-ay,cx=c.dot(u)-ax,cy=c.dot(v)-ay;
        double det=bx*cy-by*cx;
        double sx=stroke.from().dot(u),sy=stroke.from().dot(v);
        double ex=stroke.to().dot(u),ey=stroke.to().dot(v);
        double dx=ex-sx,dy=ey-sy,len=Math.max(1e-12,dx*dx+dy*dy);
        int minX=(int)Math.floor(Math.max(Math.min(sx,ex)-radius,ax+Math.min(0,Math.min(bx,cx)))*scale);
        int maxX=(int)Math.ceil(Math.min(Math.max(sx,ex)+radius,ax+Math.max(0,Math.max(bx,cx)))*scale);
        int minY=(int)Math.floor(Math.max(Math.min(sy,ey)-radius,ay+Math.min(0,Math.min(by,cy)))*scale);
        int maxY=(int)Math.ceil(Math.min(Math.max(sy,ey)+radius,ay+Math.max(0,Math.max(by,cy)))*scale);
        int h=(int)Math.round(a.dot(n)*65536);
        int argb=stroke.color();
        int rgb=((argb&255)<<16)|(argb&0xff00)|((argb>>>16)&255);
        for (int i=Math.floorDiv(minX,size);i<=Math.floorDiv(maxX,size);i++) {
            for (int j=Math.floorDiv(minY,size);j<=Math.floorDiv(maxY,size);j++) {
                var key=new Page(face.region(),n,h,i,j);
                var tile=tiles.get(key);
                if (tile==null && argb==0) continue;
                for (int y=Math.max(minY,j*size);y<Math.min(maxY,(j+1)*size);y++) {
                    double py=(y+.5)/scale;
                    for (int x=Math.max(minX,i*size);x<Math.min(maxX,(i+1)*size);x++) {
                        double px=(x+.5)/scale;
                        double t=Math.clamp(((px-sx)*dx+(py-sy)*dy)/len,0,1);
                        double rx=px-sx-dx*t,ry=py-sy-dy*t;
                        double d=rx*rx+ry*ry;
                        if (d>radius*radius) continue;
                        double s=((px-ax)*cy-(py-ay)*cx)/det;
                        double r=((py-ay)*bx-(px-ax)*by)/det;
                        if (s<0 || r<0 || s+r>1) continue;
                        if (tile==null) {
                            if (tiles.size()>=256) return;
                            var origin=n.scale(a.dot(n)).add(u.scale(i*.5)).add(v.scale(j*.5));
                            tile=new Tile(origin,u.scale(.5),v.scale(.5),size);
                            tiles.put(key,tile);
                        }
                        int tx=x&(size-1),ty=y&(size-1);
                        var img=tile.texture.getPixels();
                        int old=img.getPixelRGBA(tx,ty);
                        int alpha=argb>>>24;
                        if (stroke.width()>0) {
                            int noise=((x*73428767)^(y*912931)) * 0x9e3779b9;
                            alpha=(int)(alpha*(.57+.43*(noise>>>24)/255.)*Math.min(1,(radius-Math.sqrt(d))*scale));
                        }
                        int value=alpha==0 ? 0 : rgb|(alpha<<24);
                        if (old==value) continue;
                        img.setPixelRGBA(tx,ty,value);
                        if (old==0) tile.count++;
                        if (value==0) tile.count--;
                        tile.dirty=true;
                    }
                }
            }
        }
    }

    public void close() {
        tiles.values().forEach(Tile::close);
        tiles.clear();
        applied=0;
    }
}
