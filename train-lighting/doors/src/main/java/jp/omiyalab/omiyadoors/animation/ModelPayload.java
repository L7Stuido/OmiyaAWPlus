package jp.omiyalab.omiyadoors.animation;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/** Size-bounded transport for an imported .bbmodel JSON document. */
public final class ModelPayload {
    public static final int MAX_JSON_BYTES = 50 * 1024 * 1024;
    // Deflate may slightly expand incompressible input.
    public static final int MAX_COMPRESSED_BYTES = MAX_JSON_BYTES + 64 * 1024;

    private ModelPayload() {}

    public static byte[] compress(String json) throws IOException {
        byte[] utf8 = json == null ? new byte[0] : json.getBytes(StandardCharsets.UTF_8);
        if (utf8.length > MAX_JSON_BYTES) throw new IOException("bbmodel JSON is larger than 50 MiB");
        if (utf8.length == 0) return new byte[0];
        validateJson(json);
        ByteArrayOutputStream output = new ByteArrayOutputStream(Math.min(utf8.length, 64 * 1024));
        try (GZIPOutputStream gzip = new GZIPOutputStream(output)) {
            gzip.write(utf8);
        }
        byte[] compressed = output.toByteArray();
        if (compressed.length > MAX_COMPRESSED_BYTES) throw new IOException("compressed bbmodel exceeds limit");
        return compressed;
    }

    public static String decompress(byte[] compressed) throws IOException {
        if (compressed == null || compressed.length == 0) return "";
        if (compressed.length > MAX_COMPRESSED_BYTES) throw new IOException("compressed bbmodel exceeds limit");
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try (GZIPInputStream gzip = new GZIPInputStream(new ByteArrayInputStream(compressed))) {
            byte[] buffer = new byte[8192];
            int read;
            while ((read = gzip.read(buffer)) >= 0) {
                if (read == 0) continue;
                if (output.size() + read > MAX_JSON_BYTES) throw new IOException("bbmodel expands beyond 50 MiB");
                output.write(buffer, 0, read);
            }
        }
        String json = output.toString(StandardCharsets.UTF_8);
        validateJson(json);
        return json;
    }

    public static boolean isValid(byte[] compressed) {
        try {
            decompress(compressed);
            return true;
        } catch (IOException | RuntimeException ignored) {
            return false;
        }
    }

    private static void validateJson(String json) throws IOException {
        try {
            JsonElement root = JsonParser.parseString(json);
            if (!root.isJsonObject()) throw new IOException("bbmodel root must be a JSON object");
        } catch (RuntimeException exception) {
            throw new IOException("invalid bbmodel JSON", exception);
        }
    }
}
