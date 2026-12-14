package jp.omiyalab.trainlighting.mixin;

import jp.omiyalab.trainlighting.vehicle.PlacedDoors;
import jp.omiyalab.trainlighting.vehicle.VehicleDoorSync;
import moe.plushie.armourers_workshop.api.core.IDataSerializer;
import moe.plushie.armourers_workshop.api.core.IDataSerializerKey;
import moe.plushie.armourers_workshop.core.blockentity.SkinnableBlockEntity;
import moe.plushie.armourers_workshop.core.skin.SkinLoader;
import moe.plushie.armourers_workshop.core.utils.ExtraCodecs;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;

@Mixin(value=SkinnableBlockEntity.class,remap=false)
abstract class VehicleDoorParent extends net.minecraft.world.level.block.entity.BlockEntity implements PlacedDoors.Holder {
    private VehicleDoorParent(net.minecraft.world.level.block.entity.BlockEntityType<?> type, BlockPos pos, net.minecraft.world.level.block.state.BlockState state) { super(type,pos,state); }
    @Unique private static final IDataSerializerKey<CompoundTag> omiya$motionKey =
            IDataSerializerKey.create("OmiyaDoorMotion",ExtraCodecs.COMPOUND_TAG,null);
    @Unique private PlacedDoors omiya$vehicle;
    @Unique private boolean omiya$checked;
    @Unique private long omiya$retryAt;
    @Unique private CompoundTag omiya$pending;
    @Unique private long omiya$pendingLocalTick=Long.MIN_VALUE;
    @Unique private long omiya$serverTick=Long.MIN_VALUE, omiya$serverRevision=-1;
    @Unique private String omiya$clientSkin;
    @Unique private boolean omiya$present;
    @Unique private CompoundTag omiya$ports;
    @Unique private boolean omiya$legacyRead;

    @Unique private boolean omiya$indexed;

    @Unique private void omiya$index() {
        var parent = (SkinnableBlockEntity)(Object)this;
        if (!omiya$indexed && omiya$hasDoorCells() && parent.getLevel()!=null && parent.isParent()) {
            omiya$indexed=jp.omiyalab.trainlighting.vehicle.DoorOverlap.register(parent);
        }
    }

    @Unique private void omiya$unindex() {
        if (!omiya$indexed) return;
        jp.omiyalab.trainlighting.vehicle.DoorOverlap.remove((SkinnableBlockEntity)(Object)this);
        omiya$indexed=false;
    }

    public void setRemoved() {
        omiya$unindex();
        super.setRemoved();
    }

    public boolean omiya$hasDoorCells() {
        return omiya$present || omiya$vehicle != null || omiya$pending != null;
    }

    public PlacedDoors omiya$doors() {
        return omiya$resolve(false);
    }

    @Unique private PlacedDoors omiya$resolve(boolean cableQuery) {
        var owner=(SkinnableBlockEntity)(Object)this;
        var level=owner.getLevel();
        if (omiya$checked || level==null || !owner.isParent() || owner.getSkin().isEmpty()) return omiya$vehicle;
        if (!omiya$present && omiya$pending==null && (owner.getProperties()==null ||
                !owner.getProperties().containsKey(moe.plushie.armourers_workshop.core.skin.door.IntegratedDoorCatalog.CONFIG))) {
            omiya$checked=true;
            return null;
        }
        long now=level.getGameTime();
        boolean legacy = cableQuery && !level.isClientSide && omiya$ports == null && !omiya$legacyRead;
        if(!legacy && now<omiya$retryAt && omiya$retryAt-now<100) return null;
        var id=owner.getSkin().identifier();
        var loader=SkinLoader.getInstance();
        var skin=loader.getSkin(id);
        if (skin == null && legacy) {
            omiya$legacyRead = true;
            skin = PlacedDoors.readLegacyDatabaseSkin(id);
        }
        if(skin==null) {
            omiya$retryAt=now+40;
            loader.loadSkin(id,null);
            return null;
        }
        omiya$checked=true;
        omiya$vehicle=PlacedDoors.load(owner,skin);
        if (level.isClientSide) omiya$clientSkin=id;
        if(omiya$vehicle!=null && omiya$pending!=null) {
            var sample=omiya$pending;
            long origin=level.isClientSide ? omiya$pendingLocalTick : now;
            if (level.isClientSide && origin==Long.MIN_VALUE) {
                origin=VehicleDoorSync.animationTick(level);
                if(sample.contains("At")) omiya$serverTick=sample.getLong("At");
                omiya$serverRevision=sample.getCompound("Doors").getLong("OmiyaMotionRevision");
            }
            omiya$vehicle.restoreMotion(sample.getCompound("Doors"),origin);
        }
        omiya$pending=null;
        omiya$pendingLocalTick=Long.MIN_VALUE;
        return omiya$vehicle;
    }

    public void omiya$refreshDoors() {
        omiya$unindex();
        var owner=(SkinnableBlockEntity)(Object)this;
        if(omiya$vehicle!=null && owner.getLevel()!=null) {
            long now=VehicleDoorSync.animationTick(owner.getLevel());
            omiya$pending=omiya$snapshot(now);
            if(owner.getLevel().isClientSide) omiya$pendingLocalTick=now;
        }
        omiya$checked=false; omiya$vehicle=null; omiya$retryAt=0;
        omiya$ports=null;
        omiya$legacyRead=false;
    }

    public void doorConfigurationSaved(moe.plushie.armourers_workshop.core.skin.Skin skin) {
        var previous = omiya$vehicle;
        omiya$refreshDoors();
        var owner = (SkinnableBlockEntity)(Object)this;
        omiya$vehicle = PlacedDoors.load(owner, skin);
        omiya$checked = true;
        if (omiya$vehicle != null && omiya$pending != null) {
            omiya$vehicle.restoreMotion(omiya$pending.getCompound("Doors"), VehicleDoorSync.animationTick(owner.getLevel()));
            omiya$pending = null;
            omiya$pendingLocalTick=Long.MIN_VALUE;
        }
        if (previous != null) previous.withdrawRemovedOutputs(omiya$vehicle);
    }

    public void omiya$receiveMotion(long tick, CompoundTag motion) {
        var level=getLevel();
        if(level==null || !level.isClientSide) return;
        var owner=(SkinnableBlockEntity)(Object)this;
        String skin=owner.getSkin().identifier();
        if(!java.util.Objects.equals(omiya$clientSkin,skin)) {
            omiya$serverTick=Long.MIN_VALUE;
            omiya$serverRevision=-1;
            omiya$clientSkin=skin;
        }
        long revision=motion.contains("OmiyaMotionRevision") ? motion.getLong("OmiyaMotionRevision") : -1;
        if(tick<omiya$serverTick || tick==omiya$serverTick && revision>=0 && revision<omiya$serverRevision) return;
        omiya$serverRevision=tick==omiya$serverTick ? Math.max(revision,omiya$serverRevision) : revision;
        omiya$serverTick=tick;
        long now=VehicleDoorSync.animationTick(level);
        if (omiya$vehicle != null) {
            omiya$vehicle.synchronizeMotion(motion,now);
        } else {
            omiya$present=true;
            if(omiya$pending!=null && tick==omiya$pending.getLong("At")
                    && motion.equals(omiya$pending.getCompound("Doors"))) return;
            omiya$pending=new CompoundTag();
            omiya$pending.putLong("At",tick);
            omiya$pending.put("Doors",motion);
            omiya$pendingLocalTick=now;
        }
    }

    @Unique private CompoundTag omiya$snapshot(long now) {
        var snapshot=new CompoundTag();
        snapshot.put("Doors",omiya$vehicle.motionSample(now));
        snapshot.putLong("At",now);
        return snapshot;
    }

    @Inject(method="abi$readAdditionalData",at=@At("RETURN"))
    private void omiya$read(IDataSerializer serializer, CallbackInfo ci) {
        omiya$ports=serializer.read(PlacedDoors.PORTS);
        var incoming=serializer.read(omiya$motionKey);
        omiya$present=serializer.read(PlacedDoors.PRESENT);
        var owner=(SkinnableBlockEntity)(Object)this;
        if(getLevel()!=null && getLevel().isClientSide && owner.isParent()) {
            String skin=owner.getSkin().identifier();
            if(!java.util.Objects.equals(skin,omiya$clientSkin)) {
                omiya$unindex();
                omiya$clientSkin=skin;
                omiya$vehicle=null;
                omiya$pending=null;
                omiya$pendingLocalTick=Long.MIN_VALUE;
                omiya$serverTick=Long.MIN_VALUE;
                omiya$serverRevision=-1;
            } else if(omiya$vehicle!=null && !omiya$vehicle.config.equals(PlacedDoors.configuration(owner,omiya$vehicle.skin))) {
                omiya$pendingLocalTick=VehicleDoorSync.animationTick(getLevel());
                omiya$pending=omiya$snapshot(omiya$pendingLocalTick);
                omiya$vehicle=null;
            }
            if(incoming!=null) omiya$receiveMotion(incoming.contains("At") ? incoming.getLong("At") : omiya$serverTick,
                    incoming.getCompound("Doors"));
        } else {
            omiya$vehicle=null;
            omiya$pending=incoming;
            omiya$pendingLocalTick=Long.MIN_VALUE;
            omiya$clientSkin=null;
            omiya$serverTick=Long.MIN_VALUE;
            omiya$serverRevision=-1;
        }
        omiya$checked=omiya$vehicle!=null;
        omiya$retryAt=0;
        omiya$legacyRead=false;
        omiya$index();
    }

    @Inject(method="abi$writeAdditionalData",at=@At("RETURN"))
    private void omiya$write(IDataSerializer serializer, CallbackInfo ci) {
        var owner=(SkinnableBlockEntity)(Object)this;
        if(!owner.isParent()) return;
        var data=omiya$pending;
        if(omiya$present || omiya$vehicle!=null) serializer.write(PlacedDoors.PRESENT,true);
        if(omiya$vehicle!=null && owner.getLevel()!=null) data=omiya$snapshot(VehicleDoorSync.animationTick(owner.getLevel()));
        else if(data!=null && owner.getLevel()!=null && !owner.getLevel().isClientSide) {
            // Unresolved disk/blueprint data holds a saved pose until the server loads the skin.
            data=data.copy();
            data.putLong("At",owner.getLevel().getGameTime());
        }
        var ports = omiya$vehicle == null ? omiya$ports : omiya$vehicle.model.portLayout();
        if (ports != null) serializer.write(PlacedDoors.PORTS, ports);
        if(data!=null) serializer.write(omiya$motionKey,data);
    }

    @Inject(method="parentTick",at=@At("RETURN"))
    private void omiya$tick(CallbackInfo ci) {
        var vehicle=omiya$doors();
        omiya$index();
        if(vehicle!=null) vehicle.tick();
    }
    public List<String> doorGroupsAt(BlockPos port) {
        if (omiya$vehicle != null) return omiya$vehicle.groupsAt(port);
        var owner = (SkinnableBlockEntity)(Object)this;
        if (omiya$ports != null) return jp.omiyalab.trainlighting.vehicle.VehicleDoorModel.savedGroupsAt(
                omiya$ports, SkinnableBlockEntity.getRotations(owner.getBlockState()), port.subtract(owner.getBlockPos()));
        var vehicle = omiya$resolve(true);
        return vehicle == null ? List.of() : vehicle.groupsAt(port);
    }
    public void doorInput(BlockPos port,String group,Integer signal) {var vehicle=omiya$doors(); if(vehicle!=null) vehicle.input(port,group,signal);}
    public int doorClosedSignal(String group) {var vehicle=omiya$doors();return vehicle==null?0:vehicle.closedSignal(group);}
}
