package jp.omiyalab.omiyaaw.network;

import jp.omiyalab.omiyaaw.OmiyaAW;
import jp.omiyalab.omiyaaw.animation.ModelPayload;
import jp.omiyalab.omiyaaw.block.OmiyaAWContent;
import jp.omiyalab.omiyaaw.block.WorkshopBlockEntity;
import jp.omiyalab.omiyaaw.skin.SkinDocument;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.Tag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.handling.IPayloadContext;

public record ImportDocumentPayload(BlockPos pos, CompoundTag documentTag) implements CustomPacketPayload {
    private static final long MAX_NBT_BYTES = ModelPayload.MAX_COMPRESSED_BYTES + 64L * 1024L;
    public static final Type<ImportDocumentPayload> TYPE = new Type<>(
        ResourceLocation.fromNamespaceAndPath(OmiyaAW.MOD_ID, "import_document"));
    public static final StreamCodec<RegistryFriendlyByteBuf, ImportDocumentPayload> STREAM_CODEC =
        StreamCodec.ofMember(ImportDocumentPayload::write, ImportDocumentPayload::read);

    public ImportDocumentPayload {
        pos = pos == null ? BlockPos.ZERO : pos.immutable();
        documentTag = documentTag == null ? new CompoundTag() : documentTag.copy();
    }

    public ImportDocumentPayload(BlockPos pos, SkinDocument document) {
        this(pos, document == null ? SkinDocument.EMPTY.save() : document.save());
    }

    private void write(RegistryFriendlyByteBuf buffer) {
        buffer.writeBlockPos(pos);
        buffer.writeNbt(documentTag);
    }

    private static ImportDocumentPayload read(RegistryFriendlyByteBuf buffer) {
        BlockPos pos = buffer.readBlockPos();
        Tag tag = buffer.readNbt(NbtAccounter.create(MAX_NBT_BYTES));
        return new ImportDocumentPayload(pos, tag instanceof CompoundTag compound ? compound : new CompoundTag());
    }

    public static void handle(ImportDocumentPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player)) return;
            BlockPos pos = payload.pos;
            if (!player.mayInteract(player.level(), pos)
                || !player.canInteractWithBlock(pos, 1.0D)
                || !player.level().getBlockState(pos).is(OmiyaAWContent.WORKSHOP.get())
                || !(player.level().getBlockEntity(pos) instanceof WorkshopBlockEntity workshop)) {
                player.displayClientMessage(Component.translatable("message.omiyaaw.unavailable"), true);
                return;
            }
            SkinDocument document = SkinDocument.load(payload.documentTag);
            if (!document.validForNetwork() || !document.hasModel()) {
                player.displayClientMessage(Component.translatable("message.omiyaaw.invalid_model"), true);
                return;
            }
            workshop.importDocument(document);
            player.displayClientMessage(Component.translatable("message.omiyaaw.imported", document.name()), true);
        });
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
