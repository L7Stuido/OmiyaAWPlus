package jp.omiyalab.omiyadoors.block;

import jp.omiyalab.omiyadoors.animation.DoorDefinition;
import jp.omiyalab.omiyadoors.asset.DoorAssetStore;
import jp.omiyalab.omiyadoors.network.DoorNetwork;
import jp.omiyalab.omiyadoors.network.PlayDoorSoundPayload;
import jp.omiyalab.omiyadoors.network.TimedDoorSoundPayload;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.registration.NetworkRegistry;

public final class ConfigurableDoorBlockEntity extends BlockEntity {
    private DoorDefinition definition = DoorDefinition.DEFAULT;
    private boolean targetOpen;
    private boolean powered;
    private float transitionFrom;
    private long transitionStart;
    private long clientStartNanos;
    private boolean clientClock;
    private boolean clockInitialized;

    public ConfigurableDoorBlockEntity(BlockPos pos, BlockState state) {
        super(OmiyaDoorContent.CONFIGURABLE_DOOR_BE.get(), pos, state);
    }

    public DoorDefinition definition() {
        return definition;
    }

    public boolean targetOpen() {
        return targetOpen;
    }

    public boolean powered() {
        return powered;
    }

    public double linearProgress(float partialTick) {
        if (!clockInitialized) return transitionFrom;
        double elapsed;
        if (clientClock) {
            elapsed = Math.max(0.0D, (System.nanoTime() - clientStartNanos) / 50_000_000.0D);
        } else if (level == null) {
            return transitionFrom;
        } else {
            elapsed = Math.max(0.0D, (level.getGameTime() - transitionStart) + (double) partialTick);
        }
        double fraction = Math.min(1.0D, elapsed / definition.durationTicks());
        double value = targetOpen
            ? transitionFrom + (1.0D - transitionFrom) * fraction
            : transitionFrom * (1.0D - fraction);
        return Math.max(0.0D, Math.min(1.0D, value));
    }

    public double easedProgress(float partialTick) {
        return linearProgress(partialTick);
    }

    public void toggleManual() {
        if (level == null || level.isClientSide || !definition.activationMode().allowsManual()) return;
        if (definition.activationMode().usesRedstone() && powered) return;
        setTargetOpen(!targetOpen);
    }

    public void onRedstoneChanged() {
        if (!(level instanceof ServerLevel)) return;
        boolean nowPowered = level.hasNeighborSignal(worldPosition);
        if (nowPowered == powered && clockInitialized) return;
        powered = nowPowered;
        if (definition.activationMode().usesRedstone()) {
            setTargetOpen(definition.invertedRedstone() != nowPowered);
        } else {
            setChanged();
        }
    }

    public void setDefinition(DoorDefinition value) {
        if (!(level instanceof ServerLevel) || value == null || !value.validForNetwork()) return;
        float current = (float) linearProgress(0.0F);
        DoorAssetStore.put(value);
        definition = DoorAssetStore.hydrate(value);
        transitionFrom = current;
        transitionStart = level.getGameTime();
        clockInitialized = true;
        powered = level.hasNeighborSignal(worldPosition);
        if (definition.activationMode().usesRedstone()) {
            targetOpen = definition.invertedRedstone() != powered;
        }
        syncDefinitionToClients();
        syncOpenBlockState(targetOpen);
    }

    public void replaceDefinition(DoorDefinition value) {
        if (value == null) return;
        DoorAssetStore.put(definition);
        DoorAssetStore.put(value);
        definition = DoorAssetStore.hydrate(value);
    }

    public void applyMountedTarget(boolean open) {
        if (targetOpen == open && clockInitialized) return;
        playLocal(open);
    }

    public void playLocal(boolean open) {
        float from = (float) linearProgress(0.0F);
        if (level != null && level.isClientSide) {
            targetOpen = open;
            transitionFrom = from;
            clientStartNanos = System.nanoTime();
            clientClock = true;
            clockInitialized = true;
            return;
        }
        forceMountedAnimation(open, from, level == null ? 0L : level.getGameTime());
    }

    public void forceMountedAnimation(boolean open, float from, long start) {
        targetOpen = open;
        transitionFrom = Math.max(0.0F, Math.min(1.0F, from));
        transitionStart = start;
        clientClock = false;
        clockInitialized = true;
    }

    public static void serverTick(Level level, BlockPos pos, BlockState state, ConfigurableDoorBlockEntity door) {
        if (level.isClientSide) return;
        if (!door.clockInitialized) {
            door.transitionStart = level.getGameTime();
            door.clockInitialized = true;
            door.onRedstoneChanged();
        }
        boolean nowPowered = level.hasNeighborSignal(pos);
        if (nowPowered != door.powered) door.onRedstoneChanged();
        double elapsed = level.getGameTime() - door.transitionStart;
        if (elapsed >= door.definition.durationTicks() && door.transitionFrom != (door.targetOpen ? 1.0F : 0.0F)) {
            door.transitionFrom = door.targetOpen ? 1.0F : 0.0F;
            door.transitionStart = level.getGameTime();
            door.setChanged();
        }
    }

    private void setTargetOpen(boolean open) {
        if (level == null || targetOpen == open) return;
        transitionFrom = (float) linearProgress(0.0F);
        transitionStart = level.getGameTime();
        clockInitialized = true;
        targetOpen = open;
        setChanged();
        syncOpenBlockState(open);
        if (level instanceof ServerLevel server) {
            var timed = new TimedDoorSoundPayload(worldPosition, open, transitionStart, transitionFrom);
            var legacy = new PlayDoorSoundPayload(worldPosition, open);
            for (var player : server.getChunkSource().chunkMap.getPlayers(new ChunkPos(worldPosition), false)) {
                PacketDistributor.sendToPlayer(player,
                    NetworkRegistry.hasChannel(player.connection, TimedDoorSoundPayload.TYPE.id()) ? timed : legacy);
            }
        }
    }

    private void syncOpenBlockState(boolean open) {
        if (!(level instanceof ServerLevel)) return;
        BlockState state = getBlockState();
        if (!state.hasProperty(ConfigurableDoorBlock.OPEN) || state.getValue(ConfigurableDoorBlock.OPEN) == open) return;
        level.setBlock(worldPosition, state.setValue(ConfigurableDoorBlock.OPEN, open), Block.UPDATE_CLIENTS);
    }

    private void syncDefinitionToClients() {
        setChanged();
        if (level != null) {
            BlockState state = getBlockState();
            level.sendBlockUpdated(worldPosition, state, state, Block.UPDATE_CLIENTS);
        }
    }

    @Override
    public void onLoad() {
        super.onLoad();
        if (level != null && !clockInitialized) {
            transitionStart = level.getGameTime();
            clockInitialized = true;
        }
        DoorAssetStore.put(definition);
        definition = DoorAssetStore.hydrate(definition);
        if (level instanceof ServerLevel) syncOpenBlockState(targetOpen);
        else {
            hydrateClientAssets();
            if (level != null && level.isClientSide) jp.omiyalab.omiyadoors.client.lighting.DoorLightingScene.loaded(this);
        }
    }

    @Override public void setRemoved() {
        if (level != null && level.isClientSide) jp.omiyalab.omiyadoors.client.lighting.DoorLightingScene.removed(this);
        super.setRemoved();
    }
    @Override public void onChunkUnloaded() {
        if (level != null && level.isClientSide) jp.omiyalab.omiyadoors.client.lighting.DoorLightingScene.removed(this);
        super.onChunkUnloaded();
    }

    public void onBlueprintRestored() {
        if (level == null) return;
        transitionStart = level.getGameTime();
        clockInitialized = true;
        DoorAssetStore.put(definition);
        definition = DoorAssetStore.hydrate(definition);
        setChanged();
        if (level instanceof ServerLevel) syncOpenBlockState(targetOpen);
        else hydrateClientAssets();
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider provider) {
        super.saveAdditional(tag, provider);
        tag.put("DoorDefinition", definition.save());
        saveSyncState(tag);
        tag.putFloat("Progress", (float) linearProgress(0.0F));
    }

    private CompoundTag saveSyncState(CompoundTag tag) {
        tag.putBoolean("TargetOpen", targetOpen);
        tag.putBoolean("Powered", powered);
        tag.putFloat("TransitionFrom", transitionFrom);
        tag.putLong("TransitionStart", transitionStart);
        return tag;
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider provider) {
        super.loadAdditional(tag, provider);
        if (tag.contains("DoorDefinition")) {
            DoorAssetStore.put(definition);
            definition = DoorDefinition.load(tag.getCompound("DoorDefinition"));
            DoorAssetStore.put(definition);
            definition = DoorAssetStore.hydrate(definition);
        }
        if (tag.contains("TargetOpen")) targetOpen = tag.getBoolean("TargetOpen");
        if (tag.contains("Powered")) powered = tag.getBoolean("Powered");
        if (tag.contains("TransitionStart")) {
            transitionFrom = Math.max(0.0F, Math.min(1.0F, tag.getFloat("TransitionFrom")));
            transitionStart = tag.getLong("TransitionStart");
            clientClock = false;
        } else if (tag.contains("Progress")) {
            transitionFrom = Math.max(0.0F, Math.min(1.0F, tag.getFloat("Progress")));
            transitionStart = level == null ? 0L : level.getGameTime();
            clientClock = false;
        }
        clockInitialized = true;
        if (level != null && level.isClientSide) hydrateClientAssets();
    }

    @Override
    public CompoundTag getUpdateTag(HolderLookup.Provider provider) {
        CompoundTag tag = new CompoundTag();
        tag.put("DoorDefinition", definition.saveCompact());
        saveSyncState(tag);
        return tag;
    }

    @Override
    public Packet<ClientGamePacketListener> getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }

    private void hydrateClientAssets() {
        DoorNetwork.runClient("hydrate", ConfigurableDoorBlockEntity.class, this);
    }

    @Override
    public void handleUpdateTag(CompoundTag tag, HolderLookup.Provider provider) {
        loadAdditional(tag, provider);
    }

    @Override
    public void onDataPacket(Connection connection, ClientboundBlockEntityDataPacket packet,
                             HolderLookup.Provider provider) {
        CompoundTag tag = packet.getTag();
        if (tag == null) return;
        if (tag.contains("DoorDefinition")) {
            loadAdditional(tag, provider);
            return;
        }
        if (tag.contains("Powered")) powered = tag.getBoolean("Powered");
        if (!tag.contains("TargetOpen")) return;
        boolean open = tag.getBoolean("TargetOpen");
        if (level != null && level.isClientSide) {
            if (open != targetOpen || !clockInitialized || !clientClock) playLocal(open);
        } else {
            targetOpen = open;
            if (tag.contains("TransitionStart")) {
                transitionFrom = Math.max(0.0F, Math.min(1.0F, tag.getFloat("TransitionFrom")));
                transitionStart = tag.getLong("TransitionStart");
                clockInitialized = true;
            }
        }
    }
}
