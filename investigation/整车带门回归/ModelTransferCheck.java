package moe.plushie.armourers_workshop.omiya.transfer;

import io.netty.buffer.Unpooled;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import moe.plushie.armourers_workshop.api.core.IResultHandler;
import moe.plushie.armourers_workshop.core.skin.Skin;
import moe.plushie.armourers_workshop.core.skin.SkinLoader;
import moe.plushie.armourers_workshop.core.skin.serializer.SkinSerializer;
import moe.plushie.armourers_workshop.core.skin.serializer.importer.blockbench.BlockBenchExporter;
import moe.plushie.armourers_workshop.core.skin.serializer.importer.blockbench.BlockBenchPackReader;
import moe.plushie.armourers_workshop.library.data.LibraryColorCheck;
import net.minecraft.core.BlockPos;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.BusBuilder;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.loading.FMLLoader;
import java.lang.invoke.MethodHandles;
import moe.plushie.armourers_workshop.builder.client.gui.advancedbuilder.document.DocumentImporter;
import moe.plushie.armourers_workshop.core.skin.SkinTypes;
import moe.plushie.armourers_workshop.core.skin.door.IntegratedDoorCatalog;
import moe.plushie.armourers_workshop.core.skin.door.IntegratedDoorSnapshot;
import moe.plushie.armourers_workshop.core.skin.property.SkinProperty;
import moe.plushie.armourers_workshop.core.skin.serializer.document.SkinDocument;
import moe.plushie.armourers_workshop.core.skin.serializer.document.SkinDocumentExporter;
import moe.plushie.armourers_workshop.core.skin.serializer.document.SkinDocumentImporter;
import moe.plushie.armourers_workshop.core.skin.serializer.document.SkinDocumentTypes;
import moe.plushie.armourers_workshop.core.utils.OpenGameProfile;

public final class ModelTransferCheck {
    private static void require(boolean test, String name) {
        if (!test) throw new AssertionError(name);
    }

    private static ModelFrame wire(ModelFrame original) {
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
        try {
            ModelFrame.CODEC.encode(buffer, original);
            var frame = ModelFrame.CODEC.decode(buffer);
            require(!buffer.isReadable(), "trailing wire bytes");
            return frame;
        } finally { buffer.release(); }
    }

    @SuppressWarnings("unchecked")
    private static AtomicReference<Skin> waitFor(String key) throws Exception {
        var field = SkinLoader.class.getDeclaredField("waiting");
        field.setAccessible(true);
        var callbacks = (Map<String, IResultHandler<Skin>>) field.get(SkinLoader.getInstance());
        var result = new AtomicReference<Skin>();
        callbacks.put(key, (skin, error) -> result.set(skin));
        return result;
    }

    private static void checkConnectionIsolation(Skin model, byte[] bytes, byte[] digest) throws Exception {
        var callbacks = new LinkedBlockingQueue<Runnable>();
        var replies = new ArrayDeque<ModelFrame>();
        var first = new ModelTransfers.Peer(null, callbacks::add, replies::add);
        var second = new ModelTransfers.Peer(null, callbacks::add, replies::add);
        UUID sameId = UUID.randomUUID();
        String firstKey = "db:first";
        String secondKey = "db:second";
        waitFor(firstKey);
        waitFor(secondKey);
        first.accept(wire(new ModelFrame(ModelFrame.Kind.OPEN, sameId, bytes.length, BlockPos.ZERO, firstKey, digest)));
        second.accept(wire(new ModelFrame(ModelFrame.Kind.OPEN, sameId, bytes.length, BlockPos.ZERO, secondKey, digest)));
        if (first.jobs.isEmpty() || second.jobs.isEmpty()) throw new AssertionError("independent connections rejected");
        first.accept(wire(new ModelFrame(ModelFrame.Kind.DATA, sameId, 0, BlockPos.ZERO, "",
                java.util.Arrays.copyOf(bytes, ModelFrame.CHUNK))));
        first.send(BlockPos.ZERO, "in-flight", model);
        first.close();
        require(first.jobs.isEmpty() && !SkinLoader.getInstance().isWaitingFor(firstKey), "disconnect releases incoming and outgoing");
        callbacks.poll(30, TimeUnit.SECONDS).run();
        require(replies.stream().noneMatch(frame -> frame.kind() == ModelFrame.Kind.OPEN), "disconnected encoder completion suppressed");
        var live = second.jobs.get(sameId);
        require(live != null && live.progress == 0 && SkinLoader.getInstance().isWaitingFor(secondKey), "remaining connection unaffected");
        live.activity -= ModelTransfers.TIMEOUT + TimeUnit.SECONDS.toNanos(1);
        second.tick();
        require(second.jobs.isEmpty() && replies.getLast().kind() == ModelFrame.Kind.CANCEL
                && !SkinLoader.getInstance().isWaitingFor(secondKey), "idle timeout releases waiter");
    }

    private static void checkWorkshopProduct(File source) throws Exception {
        var importer = new DocumentImporter(source, SkinTypes.BLOCK);
        var read = DocumentImporter.class.getDeclaredMethod("readSkinFromFile", File.class);
        var apply = DocumentImporter.class.getDeclaredMethod("apply", Skin.class);
        read.setAccessible(true);
        apply.setAccessible(true);
        Skin original = (Skin) apply.invoke(importer, read.invoke(importer, source));
        var before = IntegratedDoorCatalog.from(original);
        require(before.size() >= 3, "source catalog");
        var loader = SkinLoader.getInstance();
        String sourceId = "db:builder_document_fixture";
        loader.addSkin(sourceId, original);
        loader.start();
        var document = new SkinDocument();
        document.setType(SkinDocumentTypes.BLOCK);
        new SkinDocumentImporter(document).execute(sourceId, original);
        var config = new net.minecraft.nbt.CompoundTag();
        config.putString("door", before.getFirst().id());
        config.putString("title", "已配置的客门");
        var configured = IntegratedDoorSnapshot.copyWithConfig(original, config.toString());
        var fresh = new SkinDocument();
        fresh.setType(SkinDocumentTypes.BLOCK);
        new SkinDocumentImporter(fresh).execute(sourceId, configured);
        require(IntegratedDoorSnapshot.readTag(fresh.properties()).equals(config), "library defaults in a new builder");
        document.put(SkinProperty.normal(IntegratedDoorCatalog.CONFIG, ""),
                IntegratedDoorSnapshot.encodedConfig(config.toString()));
        var product = new SkinDocumentExporter(document).execute(null, new OpenGameProfile(null, "fixture"));
        byte[] data = ModelBytes.encode(product, ModelTransfers.limit());
        var reloaded = ModelBytes.decode(data, ModelBytes.digest(data));
        require(reloaded.type() == SkinTypes.BLOCK, "placeable block type");
        require(reloaded.animations().size() == original.animations().size(), "exported animation count");
        require(IntegratedDoorCatalog.from(reloaded).equals(before), "exported catalog, roles, names and node UUIDs");
        require(IntegratedDoorSnapshot.readTag(reloaded.properties()).equals(config), "exported builder door configuration");
        System.out.println("Server workshop product: placeable block, " + before.size() + " door bindings, "
                + reloaded.animations().size() + " clips and edited configuration survived document slices, export and v20");
    }

    public static void main(String[] args) throws Exception {
        MethodHandles.privateLookupIn(FMLLoader.class, MethodHandles.lookup())
            .findStaticVarHandle(FMLLoader.class, "dist", Dist.class).set(Dist.CLIENT);
        var aw = moe.plushie.armourers_workshop.compat.forge.AbstractForgeInitializer.class;
        MethodHandles.privateLookupIn(aw, MethodHandles.lookup()).findStaticVarHandle(aw, "MOD_EVENT_BUS", IEventBus.class)
            .set(BusBuilder.builder().build());
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
        var model = new BlockBenchExporter(new BlockBenchPackReader(new File(args[0])).readPack()).export();
        byte[] expected = ModelBytes.encode(model, ModelTransfers.limit());
        byte[] digest = ModelBytes.digest(expected);
        LibraryColorCheck.verify(Path.of("."), SkinSerializer.readHeaderFromStream(new ByteArrayInputStream(expected)), expected);
        BlockingQueue<Runnable> completions = new LinkedBlockingQueue<>();
        var toReceiver = new ArrayDeque<ModelFrame>();
        var toSender = new ArrayDeque<ModelFrame>();
        var sender = new ModelTransfers.Peer(null, completions::add, toReceiver::add);
        var receiver = new ModelTransfers.Peer(null, completions::add, toSender::add);
        String key = "db:fixture";
        var received = waitFor(key);
        sender.send(BlockPos.ZERO, key, model);
        completions.poll(30, TimeUnit.SECONDS).run();
        var open = wire(toReceiver.remove());
        receiver.accept(open);
        sender.accept(wire(toSender.remove()));
        require(toReceiver.size() == ModelFrame.WINDOW / ModelFrame.CHUNK, "bounded sender window");
        var dropped = toReceiver.remove();
        // A later chunk cannot advance progress over the missing first chunk.
        receiver.accept(wire(toReceiver.peek()));
        var gapAck = wire(toSender.remove());
        require(gapAck.offset() == 0, "gap acknowledgment");
        sender.accept(gapAck);
        // Simulate expiration of the retransmit timer.
        toReceiver.clear();
        sender.jobs.get(open.id()).lastSend -= TimeUnit.SECONDS.toNanos(5);
        sender.tick();
        require(toReceiver.peek().offset() == dropped.offset(), "resume after loss");
        boolean duplicate = true;
        while (!sender.jobs.isEmpty()) {
            while (!toReceiver.isEmpty()) {
                var data = wire(toReceiver.remove());
                receiver.accept(data);
                if (duplicate) { receiver.accept(data); duplicate = false; }
            }
            while (!toSender.isEmpty()) sender.accept(wire(toSender.remove()));
            if (!sender.jobs.isEmpty() && toReceiver.isEmpty()) completions.poll(30, TimeUnit.SECONDS).run();
        }
        var reference = ModelBytes.decode(expected, digest);
        require(received.get() != null && java.util.Arrays.equals(ModelBytes.encode(reference, ModelTransfers.limit()),
                ModelBytes.encode(received.get(), ModelTransfers.limit())), "committed skin matches stand-alone decode");
        require(receiver.jobs.isEmpty(), "released receiver");
        receiver.accept(open);
        require(toSender.remove().kind() == ModelFrame.Kind.DONE, "lost final acknowledgment");
        waitFor(key);
        UUID bad = UUID.randomUUID();
        receiver.accept(wire(new ModelFrame(ModelFrame.Kind.OPEN, bad, expected.length, BlockPos.ZERO, key, new byte[32])));
        while (!toSender.isEmpty()) toSender.remove();
        for (int off = 0; off < expected.length; off += ModelFrame.CHUNK) receiver.accept(wire(new ModelFrame(ModelFrame.Kind.DATA, bad, off, BlockPos.ZERO, "", java.util.Arrays.copyOfRange(expected, off, Math.min(off + ModelFrame.CHUNK, expected.length)))));
        completions.poll(30, TimeUnit.SECONDS).run();
        require(toSender.getLast().kind() == ModelFrame.Kind.FAIL && receiver.jobs.isEmpty(), "corrupt final data discarded");
        waitFor(key);
        receiver.accept(wire(new ModelFrame(ModelFrame.Kind.OPEN, bad, 100, BlockPos.ZERO, key, new byte[32])));
        receiver.cancel(receiver.jobs.get(bad), "fixture");
        require(receiver.jobs.isEmpty() && toSender.getLast().kind() == ModelFrame.Kind.CANCEL, "cancel and release");
        checkConnectionIsolation(model, expected, digest);
        checkWorkshopProduct(new File(args[0]));
        System.out.println("Model transport: " + expected.length + " bytes, window, replay, loss, final ACK, digest, cancellation, timeout, overlapping connection IDs and disconnects passed");
    }
}
