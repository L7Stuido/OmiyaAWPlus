package moe.plushie.armourers_workshop.builder.network;

import io.netty.buffer.ByteBufInputStream;
import io.netty.buffer.ByteBufOutputStream;
import moe.plushie.armourers_workshop.api.network.IFriendlyByteBuf;
import moe.plushie.armourers_workshop.api.network.IServerPacketHandler;
import moe.plushie.armourers_workshop.builder.blockentity.AdvancedBuilderBlockEntity;
import moe.plushie.armourers_workshop.builder.menu.AdvancedBuilderMenu;
import moe.plushie.armourers_workshop.core.network.CustomPacket;
import moe.plushie.armourers_workshop.core.skin.Skin;
import moe.plushie.armourers_workshop.core.skin.SkinLoader;
import moe.plushie.armourers_workshop.core.skin.serializer.SkinSerializer;
import moe.plushie.armourers_workshop.core.skin.serializer.document.SkinDocumentNode;
import moe.plushie.armourers_workshop.init.ModLog;
import moe.plushie.armourers_workshop.init.ModPermissions;
import moe.plushie.armourers_workshop.library.data.SkinLibraryManager;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;

import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

public class AdvancedImportPacket extends CustomPacket {

    private final BlockPos pos;
    private final Skin skin;
    private final String target;

    public AdvancedImportPacket(AdvancedBuilderBlockEntity blockEntity, Skin skin, String target) {
        this.pos = blockEntity.getBlockPos();
        this.skin = skin;
        this.target = target;
    }

    public AdvancedImportPacket(IFriendlyByteBuf buffer) {
        this.pos = buffer.readBlockPos();
        this.target = buffer.readUtf();
        this.skin = decodeSkin(buffer);
    }

    @Override
    public void encode(IFriendlyByteBuf buffer) {
        buffer.writeBlockPos(pos);
        buffer.writeUtf(target);
        encodeSkin(buffer);
    }

    @Override
    public void accept(IServerPacketHandler packetHandler, ServerPlayer player) {
        try {
            commit(player, pos, target, skin);
        } catch (java.io.IOException rejected) {
            ModLog.info("Rejected skin import from {}: {}", player.getScoreboardName(), rejected.getMessage());
        }
    }

    public boolean sendWithProgress() {
        return moe.plushie.armourers_workshop.omiya.transfer.ModelTransferClient.upload(pos, target, skin);
    }

    public static boolean canReceive(ServerPlayer player, BlockPos pos, String target) {
        return player.containerMenu instanceof AdvancedBuilderMenu menu
            && menu.getBlockEntity() != null && !menu.getBlockEntity().isRemoved()
            && menu.getBlockEntity().getLevel() == player.level()
            && menu.getBlockEntity().getBlockPos().equals(pos) && menu.stillValid(player)
            && SkinLibraryManager.getServer().shouldUploadFile(player)
            && ModPermissions.ADVANCED_SKIN_BUILDER_SKIN_IMPORT.accept(player)
            && (target.isEmpty() || menu.document().nodeById(target) != null);
    }

    public static void commit(ServerPlayer player, BlockPos pos, String target, Skin skin) throws java.io.IOException {
        if (!canReceive(player, pos, target)) throw new java.io.IOException("建造台、节点或权限已变更");
        if (skin == null || !skin.settings().isEditable()) throw new java.io.IOException("该模型不允许编辑");
        var builder = ((AdvancedBuilderMenu) player.containerMenu).getBlockEntity();
        String identifier = SkinLoader.getInstance().saveSkin("", skin);
        if (identifier.isEmpty()) throw new java.io.IOException("服务器保存模型失败");
        if (target.isEmpty()) builder.importToDocument(identifier, skin);
        else builder.importToNode(identifier, skin, builder.document().nodeById(target));
    }

    private void encodeSkin(IFriendlyByteBuf buffer) {
        try (var outputStream = new GZIPOutputStream(new ByteBufOutputStream(buffer.asByteBuf()))) {
            SkinSerializer.writeToStream(skin, null, outputStream);
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    private Skin decodeSkin(IFriendlyByteBuf buffer) {
        try (var inputStream = new GZIPInputStream(new ByteBufInputStream(buffer.asByteBuf()))) {
            return SkinSerializer.readFromStream(null, inputStream);
        } catch (Exception e) {
            e.printStackTrace();
            return null;
        }
    }
}
