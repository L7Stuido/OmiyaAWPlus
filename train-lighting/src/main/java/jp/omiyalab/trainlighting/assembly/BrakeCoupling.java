package jp.omiyalab.trainlighting.assembly;

import cn.wanggong.railbrakes.SimurailCouplerLinkManager;
import cn.wanggong.railbrakes.blockentity.BpConnectorBlockEntity;
import dev.rew1nd.sableschematicapi.api.blueprint.BlueprintBlockRef;
import dev.rew1nd.sableschematicapi.api.blueprint.BlueprintPlaceSession;
import dev.rew1nd.sableschematicapi.api.blueprint.BlueprintSaveSession;
import dev.rew1nd.sableschematicapi.api.blueprint.SableBlueprintEvent;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;

/** Rebind the local BP connector to its mechanical coupler after Sable assigns the new body ID. */
public final class BrakeCoupling implements SableBlueprintEvent {
    static final ResourceLocation ID = ResourceLocation.parse("omiya_train_lighting:brake_couplings");

    @Override public ResourceLocation id() { return ID; }

    /** Only migrate an old mounting pattern if its other end still identifies this body. */
    public static boolean recover(net.minecraft.world.level.block.entity.BlockEntity root, CompoundTag mounts) {
        var level = root.getLevel();
        var origin = root.getBlockPos();
        var body = dev.ryanhcode.sable.Sable.HELPER.getContaining(level,origin);
        if (body == null) return false;
        var pairs = mounts.getList("BrakePairs",Tag.TAG_COMPOUND);
        if (pairs.isEmpty()) {
            var front = origin.offset(0,0,-11);
            boolean known = false;
            for (int z : new int[]{-11,-9}) {
                var pos = origin.offset(1,0,z);
                if (level.hasChunkAt(pos) && level.getBlockEntity(pos) instanceof BpConnectorBlockEntity bp
                        && bp.simurailCouplingEnabled() && bp.simurailCouplerReference() != null
                        && front.equals(bp.simurailCouplerReference().pos())
                        && body.getUniqueId().equals(bp.simurailCouplerReference().subLevelId())) known = true;
            }
            if (!known) return false;
            add(pairs,0,new BlockPos(1,0,11),new BlockPos(0,0,11),true);
        }
        boolean complete = true;
        for (var entry : pairs) {
            var pair = (CompoundTag)entry;
            var connector = origin.offset(BlockPos.of(pair.getLong("connector")));
            var hook = origin.offset(BlockPos.of(pair.getLong("hook")));
            if (!level.hasChunkAt(connector) || !level.hasChunkAt(hook)
                    || body != dev.ryanhcode.sable.Sable.HELPER.getContaining(level,connector)
                    || body != dev.ryanhcode.sable.Sable.HELPER.getContaining(level,hook)
                    || !(level.getBlockEntity(connector) instanceof BpConnectorBlockEntity bp) || bp.isRemoved()
                    || !SimurailCouplerLinkManager.isSimurailCoupler(level.getBlockEntity(hook))) {
                complete = false;
                continue;
            }
            if (bp.simurailCouplerReference() != null) continue;
            bp.setSimurailCouplerReference(new BpConnectorBlockEntity.SimurailCouplerReference(hook,body.getUniqueId()));
            bp.setSimurailCouplingEnabled(pair.getBoolean("enabled"));
        }
        return complete;
    }

    static void add(ListTag pairs, int body, BlockPos connector, BlockPos hook, boolean enabled) {
        var pair = new CompoundTag();
        pair.putInt("body",body);
        pair.putLong("connector",connector.asLong());
        pair.putLong("hook",hook.asLong());
        pair.putBoolean("enabled",enabled);
        pairs.add(pair);
    }

    @Override public void onSaveAfterBlocks(BlueprintSaveSession session, CompoundTag data) {
        var pairs = new ListTag();
        for (var block : session.savedBlocks().blocks()) {
            if (!(block.blockEntity() instanceof BpConnectorBlockEntity bp)) continue;
            var hook = bp.simurailCouplerReference();
            if (hook == null) continue;
            var target = session.blockRef(hook.pos()).orElse(null);
            if (target != null && target.subLevelId() == block.ref().subLevelId())
                add(pairs,target.subLevelId(),block.ref().localPos(),target.localPos(),bp.simurailCouplingEnabled());
        }
        if (!pairs.isEmpty()) data.put("pairs",pairs);
    }

    @Override public void onPlaceAfterBlocks(BlueprintPlaceSession session, CompoundTag data) {
        for (var entry : data.getList("pairs", Tag.TAG_COMPOUND)) {
            var pair = (CompoundTag)entry;
            int body = pair.getInt("body");
            var connector = session.mapPlacedBlock(new BlueprintBlockRef(body,BlockPos.of(pair.getLong("connector"))));
            var hook = session.mapPlacedBlock(new BlueprintBlockRef(body,BlockPos.of(pair.getLong("hook"))));
            if (connector == null || hook == null || session.placedSubLevel(body) == null) continue;
            if (!(session.level().getBlockEntity(connector) instanceof BpConnectorBlockEntity bp)) continue;
            if (!SimurailCouplerLinkManager.isSimurailCoupler(session.level().getBlockEntity(hook))) continue;
            var id = session.placedSubLevel(body).getUniqueId();
            bp.setSimurailCouplerReference(new BpConnectorBlockEntity.SimurailCouplerReference(hook,id));
            bp.setSimurailCouplingEnabled(pair.getBoolean("enabled"));
        }
    }
}
