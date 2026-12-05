package jp.omiyalab.omiyadoors.animation;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/** Size-bounded transport for an imported Ogg Vorbis file. */
public final class SoundPayload {
    public static final int MAX_COMPRESSED_BYTES = 384 * 1024;
    public static final int MAX_OGG_BYTES = 2 * 1024 * 1024;
    private static final byte[] OGG_MAGIC = {'O', 'g', 'g', 'S'};

    private SoundPayload() {}

    public static byte[] compress(byte[] ogg) throws IOException {
        if (ogg == null || ogg.length == 0) return new byte[0];
        if (ogg.length > MAX_OGG_BYTES) throw new IOException("ogg is larger than 2 MiB");
        validateOgg(ogg);
        ByteArrayOutputStream output = new ByteArrayOutputStream(Math.min(ogg.length, 64 * 1024));
        try (GZIPOutputStream gzip = new GZIPOutputStream(output)) {
            gzip.write(ogg);
        }
        byte[] compressed = output.toByteArray();
        if (compressed.length > MAX_COMPRESSED_BYTES) throw new IOException("compressed ogg is larger than 384 KiB");
        return compressed;
    }

    public static byte[] decompress(byte[] compressed) throws IOException {
        if (compressed == null || compressed.length == 0) return new byte[0];
        if (compressed.length > MAX_COMPRESSED_BYTES) throw new IOException("compressed ogg exceeds limit");
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try (GZIPInputStream gzip = new GZIPInputStream(new ByteArrayInputStream(compressed))) {
            byte[] buffer = new byte[8192];
            int read;
            while ((read = gzip.read(buffer)) >= 0) {
                if (read == 0) continue;
                if (output.size() + read > MAX_OGG_BYTES) throw new IOException("ogg expands beyond 2 MiB");
                output.write(buffer, 0, read);
            }
        }
        byte[] ogg = output.toByteArray();
        validateOgg(ogg);
        return ogg;
    }

    public static boolean isValid(byte[] compressed) {
        try {
            decompress(compressed);
            return true;
        } catch (IOException | RuntimeException ignored) {
            return false;
        }
    }

    public static boolean isOggFile(byte[] ogg) {
        return ogg != null && ogg.length >= 4 && Arrays.equals(Arrays.copyOf(ogg, 4), OGG_MAGIC);
    }

    private static void validateOgg(byte[] ogg) throws IOException {
        if (!isOggFile(ogg)) throw new IOException("not an Ogg Vorbis file");
    }
}
