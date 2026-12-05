package moe.plushie.armourers_workshop.library.data;

import moe.plushie.armourers_workshop.core.skin.serializer.SkinFileHeader;
import java.io.File;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Locale;

/** Library presentation metadata is independent of the skin's contents and encryption. */
public final class LibraryEntryColor {
    public static final String KEY = "omiya:library_color";

    private LibraryEntryColor() {
    }

    static Path sidecar(File file) {
        return file.toPath().resolveSibling(file.getName() + ".entry-color");
    }

    public static boolean valid(String value) {
        return value != null && (value.equals("-") || value.matches("#[a-fA-F0-9]{6}"));
    }

    static void write(File file, String value) throws IOException {
        if (!valid(value) || !file.isFile()) throw new IOException("Invalid library entry or color");
        Path target = sidecar(file);
        if ("-".equals(value)) {
            Files.deleteIfExists(target);
            return;
        }
        Path temp = Files.createTempFile(target.getParent(), ".aw-color-", ".tmp");
        try {
            Files.writeString(temp, value.toUpperCase(Locale.ROOT));
            try {
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ignored) {
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    static void move(File oldFile, File newFile) throws IOException {
        if (newFile.isDirectory()) return;
        Path source = sidecar(oldFile);
        Path destination = sidecar(newFile);
        if (Files.isRegularFile(source)) {
            Files.move(source, destination, StandardCopyOption.REPLACE_EXISTING);
        } else {
            Files.deleteIfExists(destination);
        }
    }

    static SkinFileHeader header(File file, SkinFileHeader original) {
        Path sidecar = sidecar(file);
        if (!Files.isRegularFile(sidecar) || original.properties() == null) return original;
        try {
            if (Files.size(sidecar) != 7) return original;
            String value = Files.readString(sidecar);
            if (!valid(value)) return original;
            var properties = original.properties().copy();
            properties.put(KEY, Integer.parseInt(value.substring(1), 16));
            var header = SkinFileHeader.of(original.version(), original.type(), properties);
            header.setLastModified(original.lastModified());
            return header;
        } catch (IOException ignored) {
            return original;
        }
    }
}
