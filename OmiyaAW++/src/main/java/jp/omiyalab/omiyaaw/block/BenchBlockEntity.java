package jp.omiyalab.omiyaaw.block;

import jp.omiyalab.omiyaaw.skin.SkinDocument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

public final class BenchBlockEntity extends BlockEntity {
    public BenchBlockEntity(BlockPos pos, BlockState state) {
        super(OmiyaAWContent.BENCH_BE.get(), pos, state);
    }

    public ItemStack saveFrom(SkinDocument document) {
        if (document == null || !document.hasModel() || !document.validForNetwork()) return ItemStack.EMPTY;
        ItemStack stack = new ItemStack(OmiyaAWContent.PLACED_MODEL_ITEM.get());
        CompoundTag be = new CompoundTag();
        be.putString("id", "omiyaaw:placed_model");
        be.put("SkinDocument", document.save());
        stack.set(net.minecraft.core.component.DataComponents.BLOCK_ENTITY_DATA,
            net.minecraft.world.item.component.CustomData.of(be));
        return stack;
    }

    public void onBlueprintRestored() {
        if (level instanceof ServerLevel server) {
            server.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), 3);
        }
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider provider) {
        super.saveAdditional(tag, provider);
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider provider) {
        super.loadAdditional(tag, provider);
    }

    @Override
    public CompoundTag getUpdateTag(HolderLookup.Provider provider) {
        return new CompoundTag();
    }

    @Override
    public Packet<ClientGamePacketListener> getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }

    @Override
    public void handleUpdateTag(CompoundTag tag, HolderLookup.Provider provider) {
    }

    @Override
    public void onDataPacket(Connection connection, ClientboundBlockEntityDataPacket packet,
                             HolderLookup.Provider provider) {
    }
}
