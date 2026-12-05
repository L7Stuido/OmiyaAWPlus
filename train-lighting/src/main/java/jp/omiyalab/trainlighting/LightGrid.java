package jp.omiyalab.trainlighting;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Conservative 16-block cells indexing the existing light slots, in their original order. */
final class LightGrid implements AutoCloseable {
    static final float[] EMPTY = {};
    private static final int CELL = 16, LARGE = Integer.MIN_VALUE;
    private int[] bounds = {};
    private float[] previousSpheres = {};
    private int lastCapacity = -1;
    private float[] ready = EMPTY;
    private CompletableFuture<float[]> pending;
    private ExecutorService worker;
    private boolean dirty;

    float[] update(List<LocalLights.Slot> lights, int count, int maxTexels) {
        return update(lights,lights,count,maxTexels);
    }

    float[] update(List<LocalLights.Slot> lights, List<LocalLights.Slot> local, int count, int maxTexels) {
        // Cells and receiver coordinates are relative to the same stable table origin.
        if (count < 64 || count > (1 << 20) || maxTexels < 16) {
            if (bounds.length != 0) close();
            return EMPTY;
        }
        boolean resized = bounds.length != 6 * count;
        boolean changed = lastCapacity != maxTexels || resized;
        if (resized) {
            bounds = new int[6 * count];
            previousSpheres = new float[4 * count];
        }
        lastCapacity = maxTexels;
        for (int i = 0; i < count; i++) {
            var p = lights.get(i).position();
            int k = i * 6;
            // Round outwards on both sides of a cell boundary.
            float reach=p.w;
            var encoded=local.get(i);
            // Moving lamps have live world-space group bounds in LightTable. Their group
            // remains in the directory as the vehicle travels through the static cells.
            if (encoded.body()>=0) {
                if (bounds[k]!=LARGE) {
                    bounds[k]=LARGE;
                    Arrays.fill(bounds,k+1,k+6,0);
                    changed=true;
                }
                previousSpheres[4*i+3]=Float.NaN;
                continue;
            }
            int sphere = 4 * i;
            if (!resized && previousSpheres[sphere] == p.x && previousSpheres[sphere+1] == p.y
                    && previousSpheres[sphere+2] == p.z && previousSpheres[sphere+3] == reach) continue;
            previousSpheres[sphere] = p.x;
            previousSpheres[sphere+1] = p.y;
            previousSpheres[sphere+2] = p.z;
            previousSpheres[sphere+3] = reach;
            int x0 = cell(Math.nextDown(p.x - reach)), x1 = cell(Math.nextUp(p.x + reach));
            int y0 = cell(Math.nextDown(p.y - reach)), y1 = cell(Math.nextUp(p.y + reach));
            int z0 = cell(Math.nextDown(p.z - reach)), z1 = cell(Math.nextUp(p.z + reach));
            if (!Float.isFinite(p.x+p.y+p.z+reach) || p.w < 0 || x0 < -8000000 || y0 < -8000000 || z0 < -8000000 ||
                    x1 > 8000000 || y1 > 8000000 || z1 > 8000000 ||
                    (long)x1-x0 > 7 || (long)y1-y0 > 7 || (long)z1-z0 > 7 ||
                    (long)(x1-x0+1)*(y1-y0+1)*(z1-z0+1) > 64) {
                x0 = LARGE; x1 = y0 = y1 = z0 = z1 = 0;
            }
            if (bounds[k] != x0 || bounds[k+1] != y0 || bounds[k+2] != z0 ||
                    bounds[k+3] != x1 || bounds[k+4] != y1 || bounds[k+5] != z1) {
                bounds[k] = x0; bounds[k+1] = y0; bounds[k+2] = z0;
                bounds[k+3] = x1; bounds[k+4] = y1; bounds[k+5] = z1;
                changed = true;
            }
        }
        if (changed) { dirty = true; ready = EMPTY; }
        if (pending != null && pending.isDone()) {
            if (!dirty) ready = pending.join();
            pending = null;
        }
        if (pending == null && dirty) {
            if (worker == null) worker = Executors.newSingleThreadExecutor(r -> {
                var thread = new Thread(r, "Omiya light cells");
                thread.setDaemon(true);
                return thread;
            });
            int[] snapshot = bounds.clone();
            pending = CompletableFuture.supplyAsync(() -> build(snapshot, maxTexels), worker);
            dirty = false;
        }
        return ready;
    }

    private static int cell(float coord) { return (int)Math.floor(coord / CELL); }

    private record Cell(int x, int y, int z) {
        int bucket(int mask) { return ((x * 73856093) ^ (y * 19349663) ^ (z * 83492791)) & mask; }
    }

    private static final class Groups {
        int[] groups = new int[4], masks = new int[4];
        int count;
        // Lights are visited in slot order, so a group can only extend the last entry.
        boolean add(int lamp) {
            int group = lamp / 16;
            boolean append = count == 0 || groups[count-1] != group;
            if (append) {
                if (count == groups.length) {
                    groups = Arrays.copyOf(groups, count * 2);
                    masks = Arrays.copyOf(masks, count * 2);
                }
                groups[count++] = group;
            }
            masks[count-1] |= 1 << (lamp & 15);
            return append;
        }
        int write(float[] table, int cursor) {
            for (int i = 0; i < count; i++) {
                table[4*cursor] = groups[i]; table[4*cursor+1] = masks[i];
                table[4*cursor+2] = count;
                cursor++;
            }
            return cursor;
        }
    }

    static float[] build(int[] bounds, int available) {
        // Budget this optional accelerator independently of the full lamp table.
        int budget = Math.min(available, 1 << 19);
        var cells = new HashMap<Cell,Groups>();
        var global = new Groups();
        int entries = 0;
        for (int k = 0; k < bounds.length; k += 6) {
            if ((k & 255) == 0 && Thread.currentThread().isInterrupted()) return EMPTY;
            if (bounds[k] == LARGE) {
                if (global.add(k / 6)) entries++;
                continue;
            }
            for (int z=bounds[k+2]; z<=bounds[k+5]; z++)
                for (int y=bounds[k+1]; y<=bounds[k+4]; y++)
                    for (int x=bounds[k]; x<=bounds[k+3]; x++) {
                        var groups = cells.computeIfAbsent(new Cell(x,y,z), key -> new Groups());
                        if (groups.add(k / 6)) entries++;
                    }
            if (cells.size() * 2L + entries + 1 > budget) return EMPTY;
        }
        if (cells.isEmpty()) return EMPTY;
        int buckets = Integer.highestOneBit(2 * cells.size() - 1) * 2;
        int total = 1 + buckets + entries;
        if (total > budget) return EMPTY;
        float[] table = new float[4 * total];
        int mask = buckets - 1;
        int cursor = buckets + 1;
        table[0] = mask; table[1] = cursor; table[2] = global.count;
        cursor = global.write(table,cursor);
        for (var entry : cells.entrySet()) {
            var c = entry.getKey();
            int bucket = c.bucket(mask);
            while (table[(1+bucket)*4+3] != 0) bucket = (bucket + 1) & mask;
            int pos = (1 + bucket) * 4;
            table[pos] = c.x; table[pos+1] = c.y; table[pos+2] = c.z; table[pos+3] = cursor;
            cursor = entry.getValue().write(table,cursor);
        }
        return table;
    }

    @Override public void close() {
        if (worker != null) worker.shutdownNow();
        worker = null; pending = null; ready = EMPTY; bounds = new int[0]; dirty = false; lastCapacity = -1;
        previousSpheres = new float[0];
    }
}

