package jp.omiyalab.trainlighting;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.client.resources.model.SimpleBakedModel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.BeaconBeamBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.StainedGlassBlock;
import net.minecraft.world.level.block.StainedGlassPaneBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.client.model.data.ModelData;

/** Positions and directions are local to the host block, before any contraption pose. */
final class BlockOptics {
    record Emitter(Vec3 point,Vec3 normal,int rgb,int level,float weight) {}
    record Glass(AABB box,int rgb) {}
    record Sample(List<Emitter> emitters,List<Glass> glass,boolean animated) {
        Sample(List<Emitter> emitters,List<Glass> glass) { this(emitters,glass,false); }
    }
    static final Sample EMPTY=new Sample(List.of(),List.of());
    private static final boolean COPYCATS=ModList.get().isLoaded("copycats");
    private static final boolean CREATE=ModList.get().isLoaded("create");
    private static final String SINGLE="";
    private static final Direction[] DIRECTIONS=Direction.values();
    private static final Map<BakedModel, Map<BlockState, Sample>> STATIC_MODELS=new WeakHashMap<>();
    private static final Map<BlockState, Sample> VANILLA_GLASS=new IdentityHashMap<>();
    private static final Map<BlockState, Sample[]> LAVA_SURFACES=new IdentityHashMap<>();
    private static final Map<TextureAtlasSprite, FaceColors> FACE_COLORS = new WeakHashMap<>();

    static boolean candidate(BlockState state) {
        return state.getLightEmission()>0 || state.hasDynamicLightEmission() || stained(state)
                || materialHost(state);
    }

    static boolean materialHost(BlockState state) {
        return (COPYCATS && CopycatOptics.host(state)) || (CREATE && CreateCopycat.host(state));
    }

    static Map<String,BlockState> worldMaterials(BlockGetter view,BlockPos pos,BlockState state,BlockEntity be) {
        if (COPYCATS && CopycatOptics.host(state)) return CopycatOptics.materials(state,be);
        if (CREATE && CreateCopycat.host(state))
            return be==null ? Map.of() : Map.of(SINGLE,com.simibubi.create.content.decoration.copycat.CopycatBlock.getMaterial(view,pos));
        return null;
    }

    static List<Glass> worldFilters(BlockGetter view,BlockPos pos,BlockState state,Map<String,BlockState> materials) {
        if (materials==null && !stained(state)) return List.of();
        var filters=new ArrayList<Glass>();
        var sources=materials==null ? Map.of(SINGLE,state) : materials;
        boolean multi=materials!=null && COPYCATS && CopycatOptics.multi(state);
        for (var entry:sources.entrySet()) {
            if (!stained(entry.getValue())) continue;
            int rgb=((BeaconBeamBlock)entry.getValue().getBlock()).getColor().getTextureDiffuseColor() & 0xffffff;
            for (var box:boxes(view,pos,state,entry.getKey(),multi)) filters.add(new Glass(box,rgb));
        }
        return List.copyOf(filters);
    }

    static boolean stained(BlockState state) {
        return state.getBlock() instanceof StainedGlassBlock || state.getBlock() instanceof StainedGlassPaneBlock;
    }

    static Sample collect(BlockGetter view,BlockPos pos,BlockState state,BlockEntity be) {
        if(COPYCATS && CopycatOptics.host(state)) return CopycatOptics.collect(view,pos,state,be);
        if(CREATE && CreateCopycat.host(state)) return CreateCopycat.collect(view,pos,state,be);
        if (be == null && !state.hasDynamicLightEmission()) {
            Class<?> kind=state.getBlock().getClass();
            if ((kind==StainedGlassBlock.class || kind==StainedGlassPaneBlock.class) && state.getLightEmission()==0)
                return VANILLA_GLASS.computeIfAbsent(state, ignored -> collectParts(view,pos,state,null,Map.of(SINGLE,state),false));
            if (state.is(Blocks.LAVA)) return lava(view,pos,state);
            if (isSolidLamp(state) && state.getLightEmission()>0) {
                int covered=coveredFaces(view,pos,false);
                if (covered==63) return EMPTY;
                var mc=Minecraft.getInstance();
                if (mc!=null && mc.getBlockRenderer()!=null) {
                    var baked=mc.getBlockRenderer().getBlockModel(state);
                    if (baked.getClass()==SimpleBakedModel.class) {
                        var cached=staticModel(baked,state,view,pos);
                        if (cached!=null) return exposed(cached,covered);
                    }
                }
                return exposed(collectParts(view,pos,state,null,Map.of(SINGLE,state),false),covered);
            }
        }
        return collectParts(view,pos,state,be,Map.of(SINGLE,state),false);
    }

    // Exact SimpleBakedModels have fixed quads. Cache their unanimated, untinted textures
    // across all lamps with this state. Resource reload replaces the baked model identity.
    static Sample fixedModel(BlockGetter view,BlockPos pos,BlockState state,BakedModel model) {
        if (model==null || model.getClass()!=SimpleBakedModel.class || state.hasBlockEntity()
                || state.hasDynamicLightEmission() || materialHost(state) || stained(state) || state.is(Blocks.LAVA))
            return null;
        var sample=staticModel(model,state,view,pos);
        if (sample==null || sample.emitters().isEmpty()) return null;
        return isSolidLamp(state) ? exposed(sample,coveredFaces(view,pos,false)) : sample;
    }

    private static boolean isSolidLamp(BlockState state) {
        return state.is(Blocks.GLOWSTONE) || state.is(Blocks.SHROOMLIGHT) || state.is(Blocks.SEA_LANTERN)
                || state.is(Blocks.REDSTONE_LAMP) || state.is(Blocks.JACK_O_LANTERN) || state.is(Blocks.MAGMA_BLOCK)
                || state.is(Blocks.OCHRE_FROGLIGHT) || state.is(Blocks.PEARLESCENT_FROGLIGHT) || state.is(Blocks.VERDANT_FROGLIGHT);
    }

    static boolean resampleEachTick(BlockState state, BlockEntity be, Sample sample) {
        if (be!=null || state.hasBlockEntity() || state.hasDynamicLightEmission()) return true;
        if (state.is(Blocks.LAVA)) return false;
        Class<?> kind=state.getBlock().getClass();
        if (kind==StainedGlassBlock.class || kind==StainedGlassPaneBlock.class) return false;
        if (!isSolidLamp(state)) return true;
        if (sample==EMPTY) return false; // Buried. A neighbour update will expose it.
        var mc=Minecraft.getInstance();
        if (mc==null || mc.getBlockRenderer()==null) return false;
        var byState=STATIC_MODELS.get(mc.getBlockRenderer().getBlockModel(state));
        return byState==null || byState.get(state)==null;
    }

    // The exact vanilla SimpleBakedModel returns fixed quad lists independent of seed, position and model data.
    // Baking a resource pack creates fresh model objects. Cache neither tinted faces nor animated textures.
    private static Sample staticModel(BakedModel model,BlockState state,BlockGetter view,BlockPos pos) {
        var byState=STATIC_MODELS.computeIfAbsent(model,ignored -> new IdentityHashMap<>());
        if (byState.containsKey(state)) return byState.get(state);
        var lights=new ArrayList<Emitter>();
        var random=RandomSource.create();
        for (int i=-1;i<6;i++) {
            var side=i<0?null:DIRECTIONS[i];
            for (var quad:model.getQuads(state,side,random,ModelData.EMPTY,null)) {
                var contents=quad.getSprite().contents();
                if (quad.isTinted() || contents.getOriginalImage().getWidth()!=contents.width()
                        || contents.getOriginalImage().getHeight()!=contents.height()) {
                    byState.put(state,null);
                    return null;
                }
                addQuad(lights,quad,state,state.getLightEmission(),view,pos);
            }
        }
        var sample=new Sample(List.copyOf(lights),List.of());
        byState.put(state,sample);
        return sample;
    }

    private static int coveredFaces(BlockGetter view,BlockPos pos,boolean lava) {
        int covered=0;
        var cursor=new BlockPos.MutableBlockPos();
        for (var side:DIRECTIONS) {
            cursor.setWithOffset(pos,side);
            var neighbor=view.getBlockState(cursor);
            // Full opaque cubes only. Glass, panes, slabs and copycat materials keep the face exposed.
            if ((lava && neighbor.is(Blocks.LAVA)) || (!neighbor.hasBlockEntity() && neighbor.isSolidRender(view,cursor)
                    && neighbor.getLightBlock(view,cursor)>=15))
                covered |= 1<<side.ordinal();
        }
        return covered;
    }

    private static Sample exposed(Sample sample,int covered) {
        if (covered==0) return sample;
        var lights=new ArrayList<Emitter>();
        for (var emitter:sample.emitters()) {
            var point=emitter.point();
            var normal=emitter.normal();
            var side=Direction.getNearest(normal.x,normal.y,normal.z);
            double alignment=normal.x*side.getStepX()+normal.y*side.getStepY()+normal.z*side.getStepZ();
            double edge=(point.x-.5)*side.getStepX()+(point.y-.5)*side.getStepY()+(point.z-.5)*side.getStepZ();
            if ((covered&(1<<side.ordinal()))==0 || alignment<.99999 || Math.abs(edge-.503)>.0001)
                lights.add(emitter);
        }
        return lights.isEmpty()?EMPTY:new Sample(List.copyOf(lights),List.of(),sample.animated());
    }

    private static Sample lava(BlockGetter view,BlockPos pos,BlockState state) {
        int covered=coveredFaces(view,pos,true);
        if (covered==63) return EMPTY;
        double height=state.getFluidState().getHeight(view,pos);
        // Vanilla fluid height is either the state's own height or 1 under another lava block.
        // The local emitter colour uses the vanilla lava map colour.
        var layouts=LAVA_SURFACES.computeIfAbsent(state,ignored -> new Sample[128]);
        int layout=covered+(height==1?64:0);
        if (layouts[layout]!=null) return layouts[layout];
        int rgb=state.getMapColor(view,pos).col;
        var lights=new ArrayList<Emitter>();
        for (var side:DIRECTIONS) {
            if ((covered&(1<<side.ordinal()))!=0) continue;
            var normal=Vec3.atLowerCornerOf(side.getNormal());
            var point=new Vec3(.5+normal.x*.5,(1+normal.y)*height*.5,.5+normal.z*.5).add(normal.scale(.003));
            float area=side.getAxis()==Direction.Axis.Y?1:(float)height;
            lights.add(new Emitter(point,normal,rgb,state.getLightEmission(),area));
        }
        return layouts[layout]=new Sample(List.copyOf(lights),List.of());
    }

    private static class CreateCopycat {
        static boolean host(BlockState state) {
            return state.getBlock() instanceof com.simibubi.create.content.decoration.copycat.CopycatBlock;
        }
        static Sample collect(BlockGetter view,BlockPos pos,BlockState state,BlockEntity be) {
            if(be==null) return EMPTY;
            var material=com.simibubi.create.content.decoration.copycat.CopycatBlock.getMaterial(view,pos);
            return collectParts(view,pos,state,be,Map.of(SINGLE,material),false);
        }
    }

    static Sample collectParts(BlockGetter view,BlockPos pos,BlockState state,BlockEntity be,Map<String,BlockState> materials,boolean multi) {
        var glass=new ArrayList<Glass>();
        var levels=new HashMap<String,Integer>();
        for(var entry:materials.entrySet()) {
            var material=entry.getValue();
            int level=material.getLightEmission(view,pos);
            if(level>0) levels.put(entry.getKey(),level);
            if(stained(material)) {
                int rgb=((BeaconBeamBlock)material.getBlock()).getColor().getTextureDiffuseColor() & 0xffffff;
                for(var box:boxes(view,pos,state,entry.getKey(),multi)) glass.add(new Glass(box,rgb));
            }
        }
        if(levels.isEmpty()) return glass.isEmpty()?EMPTY:new Sample(List.of(),List.copyOf(glass));
        var emitters=new ArrayList<Emitter>();
        var found=new java.util.HashSet<String>();
        boolean animated=false;
        var mc=Minecraft.getInstance();
        if(mc!=null && mc.getBlockRenderer()!=null) {
            var model=mc.getBlockRenderer().getBlockModel(state);
            var data=be==null?ModelData.EMPTY:be.getModelData();
            if(view instanceof BlockAndTintGetter scene) data=model.getModelData(scene,pos,state,data);
            // The baked wrapper accepts a null layer to retrieve all parts. Its cull
            // buckets are disjoint, including the null bucket for unculled quads.
            var random=RandomSource.create();
            for(int face=-1;face<6;face++) {
                random.setSeed(state.getSeed(pos));
                Direction side=face<0?null:Direction.from3DDataValue(face);
                for(var quad:model.getQuads(state,side,random,data,null)) {
                    String key=multi?CopycatOptics.quadProperty(quad):SINGLE;
                    if(key==null || !levels.containsKey(key)) continue;
                    found.add(key);
                    var sprite=quad.getSprite().contents();
                    animated |= sprite.getOriginalImage().getWidth()!=sprite.width() || sprite.getOriginalImage().getHeight()!=sprite.height();
                    addQuad(emitters,quad,materials.get(key),levels.get(key),view,pos);
                }
            }
        }
        for(var entry:levels.entrySet()) {
            if(found.contains(entry.getKey())) continue;
            var material=materials.get(entry.getKey());
            var boxes=boxes(view,pos,state,entry.getKey(),multi);
            int rgb=material.getMapColor(view,pos).col;
            addShape(emitters,boxes,rgb==0?0xffe7c4:rgb,entry.getValue());
            // Fluids and the invisible vanilla light block have no solid mesh.
            if(boxes.isEmpty() && !multi) emitters.add(new Emitter(new Vec3(.5,.5,.5),Vec3.ZERO,rgb==0?0xffe7c4:rgb,entry.getValue(),1));
        }
        return new Sample(List.copyOf(emitters),List.copyOf(glass),animated);
    }

    private static List<AABB> boxes(BlockGetter view,BlockPos pos,BlockState state,String key,boolean multi) {
        return multi ? CopycatOptics.boxes(view,pos,state,key) : state.getShape(view,pos).toAabbs();
    }

    private static void addShape(List<Emitter> out,List<AABB> boxes,int rgb,int level) {
        for(var b:boxes) for(var dir:Direction.values()) {
            Vec3 n=Vec3.atLowerCornerOf(dir.getNormal());
            Vec3 p=b.getCenter().add(n.x*b.getXsize()*.5,n.y*b.getYsize()*.5,n.z*b.getZsize()*.5).add(n.scale(.003));
            if(boxes.stream().anyMatch(box->box.contains(p))) continue;
            double area=switch(dir.getAxis()) {
                case X -> b.getYsize()*b.getZsize();
                case Y -> b.getXsize()*b.getZsize();
                case Z -> b.getXsize()*b.getYsize();
            };
            if(area>0) out.add(new Emitter(p,n,rgb,level,(float)area));
        }
    }

    private static void addQuad(List<Emitter> out,BakedQuad quad,BlockState material,int level,BlockGetter view,BlockPos pos) {
        int[] data=quad.getVertices();
        int stride=data.length/4;
        if(stride<6) return;
        Vec3[] vertex=new Vec3[4];
        for(int i=0;i<4;i++) {
            int k=i*stride;
            vertex[i]=new Vec3(Float.intBitsToFloat(data[k]),Float.intBitsToFloat(data[k+1]),Float.intBitsToFloat(data[k+2]));
        }
        Vec3 area=vertex[1].subtract(vertex[0]).cross(vertex[2].subtract(vertex[0]))
                .add(vertex[2].subtract(vertex[0]).cross(vertex[3].subtract(vertex[0])));
        double surface=area.length()*.5;
        if(!(surface>1e-7)) return;
        Vec3 n=area.normalize();
        Vec3 center=vertex[0].add(vertex[1]).add(vertex[2]).add(vertex[3]).scale(.25).add(n.scale(.003));
        int tint=0xffffff;
        if(quad.isTinted() && view instanceof BlockAndTintGetter scene)
            tint=Minecraft.getInstance().getBlockColors().getColor(material,scene,pos,quad.getTintIndex());
        int rgb=sample(quad.getSprite(),data,stride,tint);
        if(rgb!=0) out.add(new Emitter(center,n,rgb,level,(float)surface));
    }

    /** Sample the quad's own UV footprint. Bright visible texels dominate the emitter colour. */
    private static int sample(TextureAtlasSprite sprite,int[] vertices,int stride,int tint) {
        if (sprite.contents() instanceof OpticalSpriteFrame frame) {
            var cache = FACE_COLORS.computeIfAbsent(sprite, ignored -> new FaceColors());
            return cache.get(sprite, vertices, stride, tint, frame.omiya$uploadVersion());
        }
        return samplePixels(sprite, vertices, stride, tint);
    }

    // The same material face may be sampled by many blocks. Its colour depends on the
    // four UVs, the live tint and the most recently uploaded animation frame.
    private static final class FaceColors {
        private static final int SIZE = 8;
        private final int[][] keys = new int[SIZE][9];
        private final int[] colors = new int[SIZE];
        private int valid;
        private long version;

        int get(TextureAtlasSprite sprite, int[] vertices, int stride, int tint, long upload) {
            if (version != upload) {
                version = upload;
                valid = 0;
            }
            int hash = tint;
            for (int i=0; i<4; i++) {
                int k = i*stride+4;
                hash = 31*(31*hash + vertices[k]) + vertices[k+1];
            }
            int slot = (hash ^ (hash >>> 16)) & (SIZE-1);
            int[] key = keys[slot];
            if ((valid & (1<<slot)) != 0 && key[8] == tint) {
                boolean match = true;
                for (int i=0; i<4; i++) {
                    int k = i*stride+4;
                    if (vertices[k] != key[i*2] || vertices[k+1] != key[i*2+1]) {
                        match = false;
                        break;
                    }
                }
                if (match) return colors[slot];
            }
            int rgb = samplePixels(sprite, vertices, stride, tint);
            for (int i=0; i<4; i++) {
                int k = i*stride+4;
                key[i*2] = vertices[k];
                key[i*2+1] = vertices[k+1];
            }
            key[8] = tint;
            colors[slot] = rgb;
            valid |= 1<<slot;
            return rgb;
        }
    }

    private static int samplePixels(TextureAtlasSprite sprite,int[] vertices,int stride,int tint) {
        double r=0,g=0,b=0,sum=0;
        for(int y=0;y<3;y++) for(int x=0;x<3;x++) {
            double s=(x+.5)/3,t=(y+.5)/3;
            double u=0,v=0;
            for(int i=0;i<4;i++) {
                double weight=(i==0||i==3?1-s:s)*(i<2?1-t:t);
                u+=weight*Float.intBitsToFloat(vertices[i*stride+4]);
                v+=weight*Float.intBitsToFloat(vertices[i*stride+5]);
            }
            int w=sprite.contents().width(),h=sprite.contents().height();
            int px=Math.clamp((int)(sprite.getUOffset((float)u)*w),0,w-1);
            int py=Math.clamp((int)(sprite.getVOffset((float)v)*h),0,h-1);
            int abgr=sprite.contents() instanceof OpticalSpriteFrame frame ? frame.omiya$currentPixel(px,py) : sprite.getPixelRGBA(0,px,py);
            int red=(abgr&255)*((tint>>16)&255)/255,green=((abgr>>8)&255)*((tint>>8)&255)/255,blue=((abgr>>16)&255)*(tint&255)/255;
            double peak=Math.max(red,Math.max(green,blue))/255.;
            double weight=(abgr>>>24)*peak*peak*peak;
            r+=red*weight;g+=green*weight;b+=blue*weight;sum+=weight;
        }
        return sum==0?0:((int)Math.round(r/sum)<<16)|((int)Math.round(g/sum)<<8)|(int)Math.round(b/sum);
    }
}
