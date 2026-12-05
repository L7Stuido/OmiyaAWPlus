package jp.omiyalab.trainlighting;

import org.joml.Vector3f;
import org.joml.Vector3i;
import org.joml.Vector3ic;

/** A box of transparent shell voxels around a rigidly mounted light, in shell texture coordinates. */
record LampClearance(Vector3f low, Vector3f high) {
    static final LampClearance NONE = new LampClearance(new Vector3f(), new Vector3f());

    static LampClearance find(byte[] cells, int nx, int ny, int nz, Vector3ic seed) {
        var size = new Vector3i(nx, ny, nz);
        var lo = new Vector3i(seed);
        var hi = new Vector3i(seed);
        if (!empty(cells, size, lo, hi)) return NONE;
        int stopped = 0;
        while (stopped != 63) {
            for (int face = 0; face < 6; face++) {
                int bit = 1 << face;
                if ((stopped & bit) != 0) continue;
                int axis = face / 2;
                boolean upper = (face & 1) != 0;
                int edge = upper ? hi.get(axis) + 1 : lo.get(axis) - 1;
                var planeLo = new Vector3i(lo).setComponent(axis, edge);
                var planeHi = new Vector3i(hi).setComponent(axis, edge);
                if (empty(cells, size, planeLo, planeHi)) (upper ? hi : lo).setComponent(axis, edge);
                else stopped |= bit;
            }
        }
        // The transverse linear filter can read half a cell beyond the actual ray.
        // A full empty voxel also covers floating point and DDA entry bias.
        if (hi.x-lo.x < 3 || hi.y-lo.y < 3 || hi.z-lo.z < 3) return NONE;
        var dims = new Vector3f(nx,ny,nz);
        return new LampClearance(new Vector3f(lo).add(1,1,1).div(dims), new Vector3f(hi).div(dims));
    }

    private static boolean empty(byte[] cells, Vector3ic size, Vector3ic lo, Vector3ic hi) {
        if (lo.x()<0 || lo.y()<0 || lo.z()<0 || hi.x()>=size.x() || hi.y()>=size.y() || hi.z()>=size.z()) return false;
        for (int z=lo.z(); z<=hi.z(); z++) for (int y=lo.y(); y<=hi.y(); y++) {
            int row=size.x()*(y+size.y()*z);
            for (int x=lo.x(); x<=hi.x(); x++) if (cells[row+x]!=0) return false;
        }
        return true;
    }
}
