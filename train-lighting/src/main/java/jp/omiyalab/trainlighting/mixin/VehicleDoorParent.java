package jp.omiyalab.trainlighting.mixin;

import jp.omiyalab.trainlighting.vehicle.PlacedDoors;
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
    @Unique private boolean omiya$present;
    @Unique private CompoundTag omiya$ports;
    @Unique private boolean omiya$legacyRead;

    @Unique private boolean omiya$indexed;

    @Unique private void omiya$index() {
        var parent = (SkinnableBlockEntity)(Object)this;
        if (!omiya$indexed && omiya$hasDoorCells() && parent.getLevel()!=null && parent.isParent()) {
            jp.omiyalab.trainlighting.vehicle.DoorOverlap.register(parent);
            omiya$indexed=true;
        }
    }

    public void setRemoved() {
        if (omiya$indexed) {
            jp.omiyalab.trainlighting.vehicle.DoorOverlap.remove((SkinnableBlockEntity)(Object)this);
            omiya$indexed=false;
        }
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
        if(omiya$vehicle!=null && omiya$pending!=null) {
            var sample=omiya$pending;
            long origin=level.isClientSide && sample.contains("At") ? sample.getLong("At") : now;
            omiya$vehicle.restoreMotion(sample.getCompound("Doors"),origin);
        }
        omiya$pending=null;
        return omiya$vehicle;
    }

    public void omiya$refreshDoors() {
        var owner=(SkinnableBlockEntity)(Object)this;
        if(omiya$vehicle!=null && owner.getLevel()!=null) omiya$pending=omiya$snapshot(owner.getLevel().getGameTime());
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
            omiya$vehicle.restoreMotion(omiya$pending.getCompound("Doors"), owner.getLevel().getGameTime());
            omiya$pending = null;
        }
        if (previous != null) previous.withdrawRemovedOutputs(omiya$vehicle);
    }

    public void omiya$receiveMotion(long tick, CompoundTag motion) {
        // The packet carries progress sampled at send time. Start its local interpolation on receipt.
        var level=getLevel();
        if (level!=null && level.isClientSide) tick=level.getGameTime();
        if (omiya$vehicle != null) {
            omiya$vehicle.restoreMotion(motion,tick);
        } else {
            omiya$present=true;
            omiya$pending=new CompoundTag();
            omiya$pending.putLong("At",tick);
            omiya$pending.put("Doors",motion);
        }
    }

    @Unique private CompoundTag omiya$snapshot(long now) {
        var snapshot=new CompoundTag();
        snapshot.put("Doors",omiya$vehicle.state.save(now));
        snapshot.putLong("At",now);
        return snapshot;
    }

    @Inject(method="abi$readAdditionalData",at=@At("RETURN"))
    private void omiya$read(IDataSerializer serializer, CallbackInfo ci) {
        omiya$checked=false; omiya$vehicle=null; omiya$retryAt=0;
        omiya$legacyRead=false;
        omiya$ports=serializer.read(PlacedDoors.PORTS);
        omiya$pending=serializer.read(omiya$motionKey);
        if (omiya$pending!=null && getLevel()!=null && getLevel().isClientSide)
            omiya$pending.putLong("At",getLevel().getGameTime());
        omiya$present=serializer.read(PlacedDoors.PRESENT);
        omiya$index();
    }

    @Inject(method="abi$writeAdditionalData",at=@At("RETURN"))
    private void omiya$write(IDataSerializer serializer, CallbackInfo ci) {
        var owner=(SkinnableBlockEntity)(Object)this;
        if(!owner.isParent()) return;
        var data=omiya$pending;
        if(omiya$present || omiya$vehicle!=null) serializer.write(PlacedDoors.PRESENT,true);
        if(omiya$vehicle!=null && owner.getLevel()!=null) data=omiya$snapshot(owner.getLevel().getGameTime());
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
