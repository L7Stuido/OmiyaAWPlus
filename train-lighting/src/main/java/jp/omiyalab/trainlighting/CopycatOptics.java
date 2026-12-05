package jp.omiyalab.trainlighting;

import com.copycatsplus.copycats.foundation.copycat.ICopycatBlock;
import com.copycatsplus.copycats.foundation.copycat.ICopycatBlockEntity;
import com.copycatsplus.copycats.foundation.copycat.multistate.IMultiStateCopycatBlock;
import com.copycatsplus.copycats.foundation.copycat.multistate.IMultiStateCopycatBlockEntity;
import com.copycatsplus.copycats.foundation.copycat.multistate.MultiStateTextureAtlasSprite;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.phys.AABB;

/** Optional Copycats+ 3 integration. Keep its types out of the vanilla scanner. */
final class CopycatOptics {
    static boolean host(BlockState state) { return state.getBlock() instanceof ICopycatBlock; }

    static BlockOptics.Sample collect(BlockGetter view,BlockPos pos,BlockState state,BlockEntity be) {
        var materials=materials(state,be);
        return materials.isEmpty() ? BlockOptics.EMPTY : BlockOptics.collectParts(view,pos,state,be,materials,multi(state));
    }

    static boolean multi(BlockState state) { return state.getBlock() instanceof IMultiStateCopycatBlock; }

    static Map<String,BlockState> materials(BlockState state,BlockEntity be) {
        if(be instanceof IMultiStateCopycatBlockEntity multi && state.getBlock() instanceof IMultiStateCopycatBlock block) {
            var active=new HashMap<String,BlockState>();
            var storage=multi.getMaterialItemStorage();
            for(var entry:storage.getMaterialMap().entrySet()) {
                var key=entry.getKey();
                if(block.partExists(state,key) && storage.hasCustomMaterial(key)) active.put(key,entry.getValue());
            }
            return active;
        }
        if(be instanceof ICopycatBlockEntity single && single.hasCustomMaterial())
            return Map.of("",single.getMaterial());
        return Map.of();
    }

    static String quadProperty(BakedQuad quad) {
        return quad.getSprite() instanceof MultiStateTextureAtlasSprite sprite ? sprite.getProperty() : null;
    }

    static List<AABB> boxes(BlockGetter view,BlockPos pos,BlockState state,String key) {
        var block=(IMultiStateCopycatBlock)state.getBlock();
        // Ask the block to construct the specified board/byte/layer alone so
        // adjacent parts with different materials remain distinct in the filter table.
        var isolated=state;
        for(String other:block.storageProperties()) {
            if(key.equals(other)) continue;
            var property=state.getBlock().getStateDefinition().getProperty(other);
            if(property instanceof BooleanProperty flag) isolated=isolated.setValue(flag,false);
            if(property instanceof IntegerProperty layers && layers.getPossibleValues().contains(0))
                isolated=isolated.setValue(layers,0);
        }
        var shape=isolated.getShape(view,pos).toAabbs();
        var scale=block.vectorScale(state);
        if(scale.getX()==1 && scale.getY()==1 && scale.getZ()==1) return shape;
        // Slabs and grouped layers share a host state. Copycats specifies their
        // cell in host coordinates, including rotation around the placement axis.
        var cell=block.getVectorFromProperty(state,key);
        var clip=new AABB((double)cell.getX()/scale.getX(),(double)cell.getY()/scale.getY(),(double)cell.getZ()/scale.getZ(),
                (cell.getX()+1.)/scale.getX(),(cell.getY()+1.)/scale.getY(),(cell.getZ()+1.)/scale.getZ());
        return shape.stream().filter(clip::intersects).map(clip::intersect).toList();
    }
}
