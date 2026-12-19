package jp.omiyalab.trainlighting.vehicle;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

/** One sample per second per placed model. Positions are in world space, deposits in car space. */
final class SurfaceWeather {
    static final int ROOF=0,LOWER=1,DIRT=2,WET=3,EAST=4,WEST=5,SOUTH=6,NORTH=7;
    final int[] amounts=new int[8];
    private Vec3 previous;
    private long lastTick;
    private double pendingDust;
    private int top,bottom;
    private Vec3 spread=Vec3.ZERO;

    void bounds(SurfaceState state) {
        int x=0,z=0;
        top=bottom=0;
        for (var ref:state.owner.getRefers()) {
            x=Math.max(x,Math.abs(ref.getX()));
            z=Math.max(z,Math.abs(ref.getZ()));
            top=Math.max(top,ref.getY());
            bottom=Math.min(bottom,ref.getY());
        }
        spread=x>z?new Vec3(x*.65,0,0):new Vec3(0,0,z*.65);
        previous=null;
    }

    boolean any() {
        for (int amount:amounts) if (amount!=0) return true;
        return false;
    }

    void load(int[] values) {
        for (int i=0;i<amounts.length;i++) amounts[i]=i<values.length?Math.clamp(values[i],0,10000):0;
    }

    private boolean add(int channel,int amount) {
        int old=amounts[channel];
        amounts[channel]=Math.clamp(old+amount,0,10000);
        return amounts[channel]!=old;
    }

    void tick(SurfaceState state,ServerLevel level) {
        long now=level.getGameTime();
        if ((now+state.owner.getBlockPos().asLong())%20!=0) return;
        Vec3 pos=state.world(state.anchor());
        Vec3 delta=previous==null || now-lastTick!=20 ? Vec3.ZERO : pos.subtract(previous);
        previous=pos;
        lastTick=now;
        double travel=delta.horizontalDistance();
        if (travel>160 || travel<.05) travel=0;
        if (travel==0 && !level.isRaining() && !any()) return;
        var roof=state.anchor().add(0,top+1,0);
        int snow=0,rain=0,samples=spread==Vec3.ZERO?1:3;
        for (int i=0;i<samples;i++) {
            var p=BlockPos.containing(state.world(roof.add(spread.scale(i==2?-1:i))));
            if (!level.isLoaded(p) || !level.isRaining() || !level.canSeeSky(p)) continue;
            var precipitation=level.getBiome(p).value().getPrecipitationAt(p);
            if (precipitation==Biome.Precipitation.SNOW) snow++;
            if (precipitation==Biome.Precipitation.RAIN) rain++;
        }
        var center=BlockPos.containing(pos);
        if (!level.isLoaded(center)) return;
        boolean warm=level.getBiome(center).value().warmEnoughToRain(center);
        boolean trackSnow=false;
        if (travel>0) {
            var foot=BlockPos.containing(state.world(state.anchor().add(0,bottom,0)));
            for (int i=0;i<4;i++) {
                var block=level.getBlockState(foot.below(i));
                if (block.is(Blocks.SNOW) || block.is(Blocks.SNOW_BLOCK) || block.is(Blocks.POWDER_SNOW)) {
                    trackSnow=true;
                    break;
                }
            }
        }
        int melt=snow>0 ? 0 : rain>0 ? 130 : warm ? 45 : 0;
        boolean melting=melt>0 && (amounts[ROOF]>0 || amounts[LOWER]>0);
        boolean changed=add(ROOF,55*snow/samples-melt);
        changed|=add(LOWER,(int)(travel*(trackSnow?5:2.*snow/samples))-melt);
        changed|=add(WET,rain>0?430*rain/samples:melting?95:-70);
        pendingDust+=travel*(trackSnow || snow+rain>0?.1:.8);
        int dust=(int)pendingDust;
        pendingDust-=dust;
        changed|=add(DIRT,dust-(rain>0?6:0));
        var inverse=state.rotation();
        inverse.invert();
        var direction=SurfaceGeometry.apply(inverse,state.storage(pos.add(delta)).subtract(state.anchor()));
        for (int i=EAST;i<=NORTH;i++) {
            double facing=i<=WEST ? direction.x : direction.z;
            if ((i&1)!=0) facing=-facing;
            int deposit=travel==0?0:(int)(Math.max(0,facing)*3*snow/samples);
            changed|=add(i,deposit-melt);
        }
        if (changed) {
            state.owner.setChanged();
            SurfaceTools.weather(state,level,amounts);
        }
    }
}
