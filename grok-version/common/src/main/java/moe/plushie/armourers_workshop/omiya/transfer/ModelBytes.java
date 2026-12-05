package moe.plushie.armourers_workshop.omiya.transfer;

import moe.plushie.armourers_workshop.core.skin.Skin;
import moe.plushie.armourers_workshop.core.skin.serializer.SkinSerializer;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

final class ModelBytes {
    private ModelBytes() {}

    static byte[] encode(Skin skin, int limit) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        // The negotiated Minecraft connection handles transport compression.
        try (OutputStream bounded = new OutputStream() {
            @Override public void write(int value) throws IOException {
                if (bytes.size() == limit) throw new IOException("模型超过服务器传输大小限制");
                bytes.write(value);
            }
            @Override public void write(byte[] part, int start, int length) throws IOException {
                if (length > limit - bytes.size()) throw new IOException("模型超过服务器传输大小限制");
                bytes.write(part, start, length);
            }
        }) {
            SkinSerializer.writeToStream(skin, null, bounded);
        }
        return bytes.toByteArray();
    }

    static byte[] digest(byte[] bytes) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(bytes);
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }

    static Skin decode(byte[] bytes, byte[] digest) throws IOException {
        if (digest.length != 32 || !MessageDigest.isEqual(digest(bytes), digest)) throw new IOException("模型校验失败");
        return SkinSerializer.readFromStream(null, new ByteArrayInputStream(bytes));
    }

    /** A duplicate window is harmless. Gaps are recovered from the last confirmed offset. */
    static final class Receiver {
        final byte[] bytes;
        int received;
        Receiver(int size) { bytes = new byte[size]; }
        boolean append(int offset, byte[] chunk) {
            if (offset != received || chunk.length == 0 || chunk.length != Math.min(ModelFrame.CHUNK, bytes.length - received)) return false;
            System.arraycopy(chunk, 0, bytes, received, chunk.length);
            received += chunk.length;
            return true;
        }
    }
}
