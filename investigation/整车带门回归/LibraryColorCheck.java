package moe.plushie.armourers_workshop.library.data;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.ArrayList;
import java.util.List;
import io.netty.buffer.Unpooled;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import moe.plushie.armourers_workshop.compat.core.data.AbstractFriendlyByteBuf;
import moe.plushie.armourers_workshop.core.data.DataDomain;
import moe.plushie.armourers_workshop.core.skin.serializer.SkinFileHeader;
import moe.plushie.armourers_workshop.library.network.UpdateLibraryFilesPacket;

public final class LibraryColorCheck {
    public static void verify(Path folder, SkinFileHeader original, byte[] bytes) throws Exception {
        var file = folder.resolve("车厢.armour");
        Files.write(file, bytes);
        var originalHeaderValues = original.properties().getPropertiesList();
        LibraryEntryColor.write(file.toFile(), "#285ca0");
        var first = LibraryEntryColor.header(file.toFile(), original);
        if (!Integer.valueOf(0x285ca0).equals(first.properties().get(LibraryEntryColor.KEY))) throw new AssertionError("entry color");
        if (!originalHeaderValues.equals(original.properties().getPropertiesList())) throw new AssertionError("shared header modified");
        if (!Arrays.equals(bytes, Files.readAllBytes(file))) throw new AssertionError("skin rewritten by color change");
        verifyDirectoryPacket(first);
        var renamed = folder.resolve("新车厢.armour");
        Files.move(file, renamed);
        LibraryEntryColor.move(file.toFile(), renamed.toFile());
        if (!Integer.valueOf(0x285ca0).equals(LibraryEntryColor.header(renamed.toFile(), original).properties().get(LibraryEntryColor.KEY))) throw new AssertionError("color after rename");
        LibraryEntryColor.write(renamed.toFile(), "-");
        if (LibraryEntryColor.header(renamed.toFile(), original) != original) throw new AssertionError("reset");
        System.out.println("Library color: persisted, directory packet decoded independently by two viewers, renamed, reset; skin bytes unchanged");
    }

    private static void verifyDirectoryPacket(SkinFileHeader header) throws Exception {
        var file = new SkinLibraryFile(DataDomain.DEDICATED_SERVER, "车厢", "/车厢.armour", header);
        var packet = new UpdateLibraryFilesPacket(new ArrayList<>(List.of(file)), new ArrayList<>(), SkinLibrarySetting.DEFAULT);
        var buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
        try {
            var wrapped = AbstractFriendlyByteBuf.wrap(buf);
            packet.encode(wrapped);
            var field = UpdateLibraryFilesPacket.class.getDeclaredField("publicFiles");
            field.setAccessible(true);
            for (int viewer = 0; viewer < 2; viewer++) {
                buf.readerIndex(0);
                var view = (List<?>) field.get(new UpdateLibraryFilesPacket(wrapped));
                var item = (SkinLibraryFile) view.getFirst();
                if (view.size() != 1 || !file.path().equals(item.path()) || buf.isReadable()
                        || !Integer.valueOf(0x285ca0).equals(item.skinProperties().get(LibraryEntryColor.KEY))) {
                    throw new AssertionError("directory wire color for viewer " + viewer);
                }
            }
        } finally {
            buf.release();
        }
    }
}
