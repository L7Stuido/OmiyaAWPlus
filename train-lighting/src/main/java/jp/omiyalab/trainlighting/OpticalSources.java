package jp.omiyalab.trainlighting;

import java.util.ArrayDeque;
import java.util.BitSet;
import java.util.Collections;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.Vec3;

/** Render-thread ownership. World geometry is fetched only for lights whose reach meets a vehicle or filter. */
final class OpticalSources {
    record Source(BlockGetter view, BlockPos pos) {}
    static final class Entry {
        private final BlockPos pos;
        private final LocalLights.Transform transform;
        private BlockOptics.Sample sample;
        private final BlockGetter view;
        private final BlockState state;
        private final int level;
        private final List<BlockOptics.Glass> glass;
        private final Map<String,BlockState> materials;
        private BakedModel model;
        private boolean fixed;
        private long sampledTick=Long.MIN_VALUE;
        private LocalLights.Slot[] worldSlots;
        private Vec3 origin;

        Entry(BlockPos pos, LocalLights.Transform transform, BlockOptics.Sample sample) {
            this(pos, transform, sample, null, null,
                    sample.emitters().stream().mapToInt(BlockOptics.Emitter::level).max().orElse(0),null,sample.glass());
        }

        Entry(BlockPos pos, LocalLights.Transform transform, BlockOptics.Sample sample,
              BlockGetter view, BlockState state, int level,Map<String,BlockState> materials,List<BlockOptics.Glass> glass) {
            this.pos=pos;
            this.transform=transform;
            this.sample=sample;
            this.view=view;
            this.state=state;
            this.level=level;
            this.materials=materials;
            this.glass=glass;
        }
        BlockPos pos() { return pos; }
        LocalLights.Transform transform() { return transform; }
        BlockOptics.Sample sample() { return sample; } // Mounted entries already have their geometry.
        int worldLightLevel() { return level; }
        List<BlockOptics.Glass> glass() { return glass; }

        LocalLights.Slot[] worldSlots(Vec3 origin) {
            if (view!=null) {
                var client=Minecraft.getInstance();
                BakedModel current=client==null || client.getBlockRenderer()==null ? null : client.getBlockRenderer().getBlockModel(state);
                long tick=view instanceof net.minecraft.world.level.Level world ? world.getGameTime() : 0L;
                if (sample==null || current!=model || (!fixed && sampledTick!=tick)) {
                    model=current;
                    var next=BlockOptics.fixedModel(view,pos,state,current);
                    if (next==null) next=BlockOptics.collect(view,pos,state,state.hasBlockEntity()?view.getBlockEntity(pos):null);
                    // Ordinary baked blocks are rebuilt on local changes, even when a mod wraps
                    // SimpleBakedModel. Animated textures and block-entity model data stay live.
                    fixed=state.is(Blocks.LAVA) || !next.animated() && !state.hasBlockEntity() && !state.hasDynamicLightEmission();
                    if (!next.equals(sample)) worldSlots=null;
                    sample=next;
                    sampledTick=tick;
                }
            }
            if (worldSlots==null || !origin.equals(this.origin)) {
                worldSlots=WorldBlockLights.slots(pos,origin,sample.emitters());
                this.origin=origin;
            }
            return worldSlots;
        }
    }

    private static final class WorldChunk {
        final LevelChunk chunk;
        final Set<Source> members=new HashSet<>();
        int section,cursor;
        boolean seen,valid=true;
        WorldChunk(LevelChunk chunk) { this.chunk=chunk; }
    }
    private static final class Changes {
        final WorldChunk owner;
        final BitSet positions=new BitSet();
        int cursor;
        Changes(WorldChunk owner) { this.owner=owner; }
    }

    private final Map<Source,Entry> visible=new LinkedHashMap<>();
    private final Map<Source,LocalLights.Transform> dynamic=new LinkedHashMap<>();
    private final Map<LevelChunk,LocalLights.Transform> chunks=new IdentityHashMap<>();
    private final Map<BlockGetter,LocalLights.Transform> virtual=new IdentityHashMap<>();
    private final Map<Source,LocalLights.Transform> dirty=new LinkedHashMap<>();
    private final Map<LevelChunk,WorldChunk> worldChunks=new IdentityHashMap<>();
    private final Map<Long,WorldChunk> worldByPos=new HashMap<>();
    private final LinkedHashMap<Long,Changes> worldChanges=new LinkedHashMap<>();
    private final Set<Source> worldDynamic=new LinkedHashSet<>();
    private final ArrayDeque<LevelChunk> pendingChunks=new ArrayDeque<>();
    private final Map<Long,LinkedHashSet<Entry>> bySection=new HashMap<>();
    private final Set<Entry> filters=new LinkedHashSet<>();
    private final Set<Entry> mounted=new LinkedHashSet<>();
    private final Set<Source> mountedKeys=new HashSet<>();
    private static final Direction[] SIDES=Direction.values();
    private long lastTick=Long.MIN_VALUE;
    private boolean newChunks;

    Iterable<Entry> entries() { return visible.values(); }
    Iterable<Entry> filters() { return filters; }
    Iterable<Entry> mountedEntries() { return mounted; }
    private final Set<Long> sections=Collections.unmodifiableSet(bySection.keySet());
    Set<Long> worldSections() { return sections; }
    Collection<Entry> worldLights(int sx,int sy,int sz) {
        var bucket=bySection.get(SectionPos.asLong(sx,sy,sz));
        return bucket==null ? List.of() : bucket;
    }

    void watch(LevelChunk chunk,LocalLights.Transform transform) {
        chunks.put(chunk,transform);
        if (transform!=LocalLights.WORLD) return;
        var data=worldChunks.get(chunk);
        if (data==null) {
            data=new WorldChunk(chunk);
            worldChunks.put(chunk,data);
            var old=worldByPos.put(chunk.getPos().toLong(),data);
            if (old!=null) {
                old.valid=false;
                old.seen=false;
                chunks.remove(old.chunk);
                clearMembers(old);
            }
            pendingChunks.addLast(chunk);
            newChunks=true;
            neighboursChanged(chunk);
        }
        data.seen=true;
    }

    void watch(BlockGetter view,LocalLights.Transform transform) { virtual.put(view,transform); }

    void changed(LevelChunk chunk,BlockPos pos) {
        var transform=chunks.get(chunk);
        if (transform==LocalLights.WORLD) {
            var data=worldChunks.get(chunk);
            if (data==null || !data.valid) return;
            markWorld(data,pos);
            // Only optical neighbours own previously sampled faces that may be stale.
            var next=new BlockPos.MutableBlockPos();
            var lookup=new Source(chunk.getLevel(),next);
            for (var dir:SIDES) {
                next.setWithOffset(pos,dir);
                var other=worldByPos.get(ChunkPos.asLong(next));
                if (other!=null && other.members.contains(lookup)) markWorld(other,next);
            }
        } else if (transform!=null) changed(chunk.getLevel(),pos,transform);
    }

    private void markWorld(WorldChunk owner,BlockPos pos) {
        long section=SectionPos.asLong(pos);
        var changes=worldChanges.get(section);
        if (changes==null || changes.owner!=owner) {
            changes=new Changes(owner);
            worldChanges.put(section,changes);
        }
        changes.positions.set(((pos.getY()&15)<<8)|((pos.getZ()&15)<<4)|(pos.getX()&15));
    }

    private void processWorldChanges(boolean panels) {
        int remaining=256;
        while (remaining>0 && !worldChanges.isEmpty()) {
            var record=worldChanges.pollFirstEntry();
            var changes=record.getValue();
            var owner=changes.owner;
            if (!owner.valid) continue;
            var chunk=owner.chunk;
            int x0=chunk.getPos().getMinBlockX(), y0=SectionPos.y(record.getKey())<<4, z0=chunk.getPos().getMinBlockZ();
            var positions=changes.positions;
            for (int n=0;n<64 && remaining>0;n++) {
                int i=positions.nextSetBit(changes.cursor);
                if (i<0) i=positions.nextSetBit(0);
                if (i<0) break;
                positions.clear(i);
                changes.cursor=(i+1)&4095;
                var pos=new BlockPos(x0+(i&15),y0+(i>>8),z0+((i>>4)&15));
                var view=chunk.getLevel();
                sample(new Source(view,pos),LocalLights.WORLD,panels,view.getBlockState(pos),true);
                remaining--;
            }
            if (!positions.isEmpty()) worldChanges.put(record.getKey(),changes);
        }
    }

    void changed(BlockGetter view,BlockPos pos) {
        var transform=virtual.get(view);
        if (transform!=null) changed(view,pos,transform);
    }

    private void changed(BlockGetter view,BlockPos pos,LocalLights.Transform transform) {
        dirty.put(new Source(view,pos.immutable()),transform);
        for (var side:SIDES) dirty.put(new Source(view,pos.relative(side)),transform);
    }

    void replaced(LevelChunk chunk) {
        var data=worldChunks.get(chunk);
        if (data==null || !data.valid) return;
        clearMembers(data);
        pendingChunks.remove(chunk);
        data.section=data.cursor=0;
        pendingChunks.addLast(chunk);
        neighboursChanged(chunk);
    }

    // Lighting on an exposed cube face can change when the adjacent chunk arrives
    // or disappears, without either block receiving setBlockState.
    private void neighboursChanged(LevelChunk chunk) {
        var pos=chunk.getPos();
        for (var side:Direction.Plane.HORIZONTAL) {
            var adjacent=worldByPos.get(ChunkPos.asLong(pos.x+side.getStepX(),pos.z+side.getStepZ()));
            if (adjacent==null) continue;
            for (var key:adjacent.members) {
                int x=key.pos().getX()&15, z=key.pos().getZ()&15;
                if (side==Direction.EAST && x==0 || side==Direction.WEST && x==15 ||
                        side==Direction.SOUTH && z==0 || side==Direction.NORTH && z==15)
                    markWorld(adjacent,key.pos());
            }
        }
    }

    boolean watches(LevelChunk chunk) { return chunks.containsKey(chunk); }

    void discover(BlockGetter view,BlockPos pos,LocalLights.Transform transform,boolean panels) {
        var state=view.getBlockState(pos);
        if (BlockOptics.candidate(state)) sample(new Source(view,pos.immutable()),transform,panels,state,true);
    }

    private void sample(Source key,LocalLights.Transform transform,boolean panels,BlockState state,boolean invalidated) {
        var view=key.view();
        var pos=key.pos();
        WorldChunk owner=transform==LocalLights.WORLD ? worldByPos.get(ChunkPos.asLong(pos)) : null;
        if (transform==LocalLights.WORLD && owner==null) return;
        var old=visible.get(key);
        if (!BlockOptics.candidate(state)) {
            replace(key,old,null);
            dynamic.remove(key);
            worldDynamic.remove(key);
            if (owner!=null) owner.members.remove(key);
            return;
        }
        var be=state.hasBlockEntity()?view.getBlockEntity(pos):null;
        boolean panel=be!=null && panels && PanelLights.isPanel(be);
        boolean poll;
        Entry next=null;
        if (owner!=null) {
            var materials=panel ? null : BlockOptics.worldMaterials(view,pos,state,be);
            int level=panel ? 0 : state.getLightEmission(view,pos);
            if (materials!=null) {
                level=0;
                for (var material:materials.values()) level=Math.max(level,material.getLightEmission(view,pos));
            }
            boolean reuse=!invalidated && old!=null && old.state==state && java.util.Objects.equals(old.materials,materials);
            var glass=reuse ? old.glass() : BlockOptics.worldFilters(view,pos,state,materials);
            if (level>0 || !glass.isEmpty()) {
                if (reuse && old.level==level) next=old;
                else next=new Entry(pos,transform,null,view,state,level,materials,glass);
            }
            poll=!panel && (state.hasDynamicLightEmission() || state.hasBlockEntity() || materials!=null);
        } else {
            var optics=panel ? BlockOptics.EMPTY : BlockOptics.collect(view,pos,state,be);
            if (!optics.emitters().isEmpty() || !optics.glass().isEmpty()) {
                if (old!=null && old.transform()==transform && optics.equals(old.sample())) next=old;
                else next=new Entry(pos,transform,optics);
            }
            poll=!panel && BlockOptics.resampleEachTick(state,be,optics);
        }
        replace(key,old,next);
        if (owner!=null) {
            if (poll) worldDynamic.add(key);
            else worldDynamic.remove(key);
        } else if (poll) dynamic.put(key,transform);
        else dynamic.remove(key);
        if (owner!=null) {
            if (next!=null || poll) owner.members.add(key);
            else owner.members.remove(key);
        }
    }

    private void replace(Source key,Entry old,Entry next) {
        if (old==next) return;
        if (old!=null) {
            filters.remove(old);
            mounted.remove(old);
            if (old.transform()==LocalLights.WORLD && old.level>0) {
                long section=SectionPos.asLong(old.pos());
                var bucket=bySection.get(section);
                bucket.remove(old);
                if (bucket.isEmpty()) bySection.remove(section);
            }
        }
        if (next==null) { visible.remove(key); return; }
        visible.put(key,next);
        if (!next.glass().isEmpty()) filters.add(next);
        if (next.transform()!=LocalLights.WORLD) { mounted.add(next); mountedKeys.add(key); }
        else if (next.level>0) bySection.computeIfAbsent(SectionPos.asLong(next.pos()),s -> new LinkedHashSet<>()).add(next);
    }

    // The vanilla engine handles block light during discovery. Limit optional optical
    // discovery to one populated 16^3 section or 64 candidates per frame and bound
    // empty-palette work. Even a section filled with lava yields between slices.
    private void discoverWorld(boolean panels) {
        for (int checks=0;checks<128 && !pendingChunks.isEmpty();checks++) {
            var chunk=pendingChunks.peekFirst();
            var data=worldChunks.get(chunk);
            if (data==null || !data.valid || data.section>=chunk.getSectionsCount()) { pendingChunks.removeFirst(); continue; }
            int index=data.section;
            var section=chunk.getSection(index);
            if (data.cursor==0 && (section.hasOnlyAir() || !section.maybeHas(BlockOptics::candidate))) {
                data.section++;
                continue;
            }
            int x0=chunk.getPos().getMinBlockX(), z0=chunk.getPos().getMinBlockZ(), y0=chunk.getSectionYFromSectionIndex(index)<<4;
            int remaining=64;
            while (data.cursor<4096 && remaining>0) {
                int coordinate=data.cursor++;
                int x=coordinate&15,z=(coordinate>>4)&15,y=coordinate>>8;
                var state=section.getBlockState(x,y,z);
                if (BlockOptics.candidate(state)) {
                    var key=new Source(chunk.getLevel(),new BlockPos(x0+x,y0+y,z0+z));
                    sample(key,LocalLights.WORLD,panels,state,false);
                    remaining--;
                }
            }
            if (data.cursor==4096) { data.section++; data.cursor=0; }
            return;
        }
    }

    void refresh(long tick,boolean panels) {
        processWorldChanges(panels);
        discoverWorld(panels);
        if (tick!=lastTick) {
            lastTick=tick;
            // Rotate the oldest pollable world entries. Ordinary placement and neighbour
            // events have their own queue and never wait for this fallback.
            int size=Math.min(256,worldDynamic.size());
            if (size>0) {
                var batch=new java.util.ArrayList<Source>(size);
                var iterator=worldDynamic.iterator();
                for (int i=0;i<size;i++) { batch.add(iterator.next()); iterator.remove(); }
                for (var key:batch) sample(key,LocalLights.WORLD,panels,key.view().getBlockState(key.pos()),false);
            }
            // A poll reads the current light level; a placement/adjacency change also
            // invalidates any cached geometry. The latter takes precedence.
            for (var kv:List.copyOf(dynamic.entrySet())) {
                var key=kv.getKey();
                if (!dirty.containsKey(key)) sample(key,kv.getValue(),panels,key.view().getBlockState(key.pos()),false);
            }
        }
        for (var kv:dirty.entrySet()) {
            var key=kv.getKey();
            sample(key,kv.getValue(),panels,key.view().getBlockState(key.pos()),true);
        }
        dirty.clear();
    }

    private void clearMembers(WorldChunk data) {
        for (Source key:data.members) {
            replace(key,visible.get(key),null);
            dynamic.remove(key);
            worldDynamic.remove(key);
            dirty.remove(key);
        }
        data.members.clear();
    }

    void clear(long tick) {
        visible.clear(); dynamic.clear(); worldDynamic.clear(); chunks.clear(); virtual.clear(); dirty.clear();
        worldChunks.clear(); worldByPos.clear(); worldChanges.clear(); bySection.clear(); pendingChunks.clear(); mounted.clear(); filters.clear();
        newChunks=false;
        mountedKeys.clear();
        lastTick=tick;
    }

    void beginScan(long tick) {
        // Only moving worlds receive new pose closures on each discovery pass.
        for (var key:mountedKeys) filters.remove(visible.remove(key));
        mountedKeys.clear();
        mounted.clear();
        dynamic.values().removeIf(t->t!=LocalLights.WORLD);
        dirty.values().removeIf(t->t!=LocalLights.WORLD);
        chunks.clear();
        virtual.clear();
        for (var data:worldChunks.values()) data.seen=false;
    }

    void endScan() {
        for (var it=worldChunks.entrySet().iterator();it.hasNext();) {
            var kv=it.next();
            var chunk=kv.getKey();
            var data=kv.getValue();
            if (data.seen) continue;
            data.valid=false;
            worldByPos.remove(chunk.getPos().toLong(),data);
            clearMembers(data);
            neighboursChanged(chunk);
            it.remove();
        }
    }

    void endScan(int centerX,int centerZ) {
        endScan();
        if (!newChunks) return;
        newChunks=false;
        if (pendingChunks.size()<2) return;
        var sorted=new java.util.ArrayList<>(pendingChunks);
        sorted.sort(java.util.Comparator.comparingLong(chunk -> {
            long dx=(long)chunk.getPos().x-centerX, dz=(long)chunk.getPos().z-centerZ;
            return dx*dx+dz*dz;
        }));
        pendingChunks.clear();
        pendingChunks.addAll(sorted);
    }
}
