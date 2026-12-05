package jp.omiyalab.trainlighting;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.UUID;

/** Draws and light updates may occur in either order. Retain IDs while either one sees the body. */
final class OcclusionBodies {
    private static final class Entry {
        final int id;
        int used;
        Entry(int id) { this.id=id; }
    }
    private static final HashMap<Object,Entry> ids=new HashMap<>();
    private static final ArrayDeque<Integer> free=new ArrayDeque<>();
    private static int frame, next=1;

    static void beginFrame() {
        if ((++frame & 127)!=0) return;
        ids.values().removeIf(entry -> {
            if (frame-entry.used<=2) return false;
            free.add(entry.id);
            return true;
        });
    }

    static int id(LocalLights.Transform mount) {
        if (mount==null || mount==LocalLights.WORLD) return 0;
        UUID body=mount.bodyId();
        return id(body==null ? mount : body);
    }

    static int id(Object body) {
        if (body==null) return 0;
        var entry=ids.get(body);
        if (entry==null) {
            entry=new Entry(free.isEmpty() ? next++ : free.removeLast());
            ids.put(body,entry);
        }
        entry.used=frame;
        return entry.id;
    }
}
