package jp.omiyalab.trainlighting;

import jp.omiyalab.omiyadoors.client.lighting.DoorLighting.Vertex;
import org.joml.Vector3f;
import java.util.Arrays;

/** Conservative projected triangle lists in the moving leaf's own coordinates. */
final class DoorShadowGrid {
    static final int SIDE=16, LIMIT=12;
    final int axis;
    final Vector3f lo,hi;
    final int[][] cells=new int[SIDE*SIDE][];
    boolean solidBox;

    private DoorShadowGrid(Vector3f lo,Vector3f hi,int axis) {
        this.lo=lo; this.hi=hi; this.axis=axis;
    }

    static DoorShadowGrid build(DoorMeshIndex mesh) {
        if (mesh.triangles.length<=8) return null;
        var lo=new Vector3f(Float.POSITIVE_INFINITY);
        var hi=new Vector3f(Float.NEGATIVE_INFINITY);
        for (var branch:mesh.branches) { lo.min(branch.lo); hi.max(branch.hi); }
        var span=new Vector3f(hi).sub(lo);
        int axis=span.minComponent();
        if (span.get(axis)>.001f && isClosedOpaqueBox(mesh,lo,hi)) {
            var box=new DoorShadowGrid(lo,hi,axis);
            box.solidBox=true;
            return box;
        }
        // Small textured meshes already fit in a few BVH leaves.
        if (mesh.triangles.length<=96) return null;
        // Pad both ends of the slab for planar meshes and rounded ray intersections.
        lo.sub(.0002f,.0002f,.0002f); hi.add(.0002f,.0002f,.0002f);
        span.set(hi).sub(lo);
        int u=(axis+1)%3,v=(axis+2)%3;
        if (span.get(axis)>.6f*Math.min(span.get(u),span.get(v))) return null;
        var grid=new DoorShadowGrid(lo,hi,axis);
        int[][] candidates=new int[SIDE*SIDE][LIMIT];
        int[] counts=new int[candidates.length];
        for (int i=0;i<mesh.triangles.length;i++) {
            var t=mesh.triangles[i];
            int x0=SIDE-1,x1=0,y0=SIDE-1,y1=0;
            for (Vertex p:new Vertex[]{t.a(),t.b(),t.c()}) {
                var pos=new Vector3f(p.x(),p.y(),p.z()).sub(lo).div(span).mul(SIDE);
                x0=Math.min(x0,(int)Math.floor(pos.get(u)-.001f));
                x1=Math.max(x1,(int)Math.floor(pos.get(u)+.001f));
                y0=Math.min(y0,(int)Math.floor(pos.get(v)-.001f));
                y1=Math.max(y1,(int)Math.floor(pos.get(v)+.001f));
            }
            // Each entry covers its cell and its +X/+Y neighbours.
            for (int y=Math.max(0,y0-1);y<=Math.min(SIDE-1,y1);y++)
                for (int x=Math.max(0,x0-1);x<=Math.min(SIDE-1,x1);x++) {
                    int at=x+y*SIDE,n=counts[at];
                    if (n<LIMIT) candidates[at][n]=i;
                    if (n<=LIMIT) counts[at]++;
                }
        }
        int usable=0;
        for (int i=0;i<counts.length;i++) {
            if (counts[i]>LIMIT) continue;
            grid.cells[i]=Arrays.copyOf(candidates[i],counts[i]);
            usable++;
        }
        return usable>=SIDE*SIDE/4 ? grid : null;
    }

    private static boolean isClosedOpaqueBox(DoorMeshIndex mesh,Vector3f lo,Vector3f hi) {
        if (mesh.triangles.length!=12) return false;
        int[] masks=new int[6],counts=new int[6];
        for (var tri:mesh.triangles) {
            if (tri.material().alpha()!=null) return false;
            int corners=0;
            for (var p:new Vertex[]{tri.a(),tri.b(),tri.c()}) {
                int corner=0;
                for(int i=0;i<3;i++) {
                    float v=i==0?p.x():i==1?p.y():p.z();
                    if (v==hi.get(i)) corner|=1<<i;
                    else if(v!=lo.get(i)) return false;
                }
                corners|=1<<corner;
            }
            if(Integer.bitCount(corners)!=3) return false;
            int[] faces={0x55,0xaa,0x33,0xcc,0x0f,0xf0};
            int face=0;
            while(face<6 && (corners&faces[face])!=corners) face++;
            if(face==6 || ++counts[face]>2) return false;
            if(masks[face]!=0) {
                int shared=masks[face]&corners;
                // The triangles must meet on a diagonal, not along an outer edge.
                if(Integer.bitCount(shared)!=2 || Integer.bitCount(Integer.numberOfTrailingZeros(shared)
                        ^(31-Integer.numberOfLeadingZeros(shared)))!=2) return false;
            }
            masks[face]=corners;
        }
        return true;
    }

    void store(DoorTable table,int triangleStart) {
        int address=table.texels(), list=address+2+cells.length;
        table.vec(lo.x,lo.y,lo.z,axis);
        table.vec(hi.x,hi.y,hi.z,SIDE);
        if(solidBox) return;
        for (int[] cell:cells) {
            table.put(list,cell==null ? -1 : cell.length,0,0);
            if (cell!=null) list+=(cell.length+3)/4;
        }
        for (int[] cell:cells) {
            if (cell==null) continue;
            for (int j=0;j<cell.length;j+=4)
                table.put(triangleStart+4*cell[j],j+1<cell.length ? triangleStart+4*cell[j+1] : 0,
                          j+2<cell.length ? triangleStart+4*cell[j+2] : 0,j+3<cell.length ? triangleStart+4*cell[j+3] : 0);
        }
    }
}
