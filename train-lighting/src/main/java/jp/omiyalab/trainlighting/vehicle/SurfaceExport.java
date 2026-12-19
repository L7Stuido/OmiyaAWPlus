package jp.omiyalab.trainlighting.vehicle;

import java.io.*;
import net.minecraft.nbt.*;

/** Operate exclusively on the outgoing copy, including when exporting an existing blueprint. */
public final class SurfaceExport {
    public static volatile boolean blueprint=true,pack=true;
    public static byte[] filter(byte[] original,boolean keep) throws IOException {
        if (keep) return original;
        var root=NbtIo.readCompressed(new ByteArrayInputStream(original),NbtAccounter.create(128L<<20));
        if (!strip(root)) return original;
        var out=new ByteArrayOutputStream();
        NbtIo.writeCompressed(root,out);
        return out.toByteArray();
    }

    private static boolean strip(Tag value) {
        boolean changed=false;
        if (value instanceof CompoundTag tag) {
            if (tag.contains(SurfaceState.KEY,Tag.TAG_COMPOUND)) {
                var surface=tag.getCompound(SurfaceState.KEY);
                if (surface.contains("Chalk")) {
                    changed=true;
                    surface.remove("Chalk");
                    if (surface.isEmpty()) tag.remove(SurfaceState.KEY);
                }
            }
            for (String key:tag.getAllKeys()) changed|=strip(tag.get(key));
        } else if (value instanceof ListTag list && (list.getElementType()==Tag.TAG_COMPOUND || list.getElementType()==Tag.TAG_LIST)) {
            for (var item:list) changed|=strip(item);
        }
        return changed;
    }
}
