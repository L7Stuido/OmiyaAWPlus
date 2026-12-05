package moe.plushie.armourers_workshop.builder.client.gui.advancedbuilder.panel;

import jp.omiyalab.omiyadoors.animation.DoorSound;
import jp.omiyalab.omiyadoors.animation.SoundPayload;
import jp.omiyalab.omiyadoors.client.sound.DoorSoundPlayer;
import moe.plushie.armourers_workshop.core.skin.Skin;
import moe.plushie.armourers_workshop.core.skin.animation.SkinAnimationData;
import moe.plushie.armourers_workshop.core.skin.door.IntegratedDoorAudio;
import moe.plushie.armourers_workshop.core.skin.door.IntegratedDoorCatalog.Door;
import net.minecraft.client.Minecraft;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.util.tinyfd.TinyFileDialogs;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

final class BuilderDoorSounds {
    private BuilderDoorSounds() {}

    static void draw(BuilderDoorPanel panel,CompoundTag config,List<Door> doors,Door door,Skin skin) {
        var entry=BuilderDoorPanel.child(BuilderDoorPanel.child(config,"doors"),door.id());
        panel.row("开门音效",()->edit(panel,config,entry,"openSound",null));
        panel.row("关门音效",()->edit(panel,config,entry,"closeSound",null));
        panel.row("动画关键帧音效",()->keys(panel,config,entry,door,skin));
        panel.row("批量应用音效",()->new Batch(panel,config,door,doors).draw());
    }

    private record Key(String id,String direction,String node,String track,String channel,int index,float time) {
        void annotate(CompoundTag cue) {
            cue.putString("Direction",direction);cue.putString("Track",node);cue.putString("Channel",channel);
            cue.putInt("Index",index);cue.putFloat("Time",time);
        }
    }

    private static List<Key> keysOf(Door door,Skin skin) {
        var result=new ArrayList<Key>();
        for (var clip:skin.animations()) {
            String direction;
            if(clip.name().equals(door.openClip()))direction="open";
            else if(!door.closeClip().isEmpty() && clip.name().equals(door.closeClip()))direction="close";
            else continue;
            for (var node:door.nodes()) {
                for(var track:clip.animators()) {
                    if(!track.bone().equals(node.name())) continue;
                    for(int i=0;i<track.keyframes().size();i++){
                        var key=track.keyframes().get(i);
                        String id=direction+"/"+node.id()+"/"+i;
                        result.add(new Key(id,direction,node.id(),node.name(),key.channel(),i,key.time()));
                    }
                }
            }
        }
        return result;
    }

    private static void keys(BuilderDoorPanel p,CompoundTag config,CompoundTag doorConfig,Door door,Skin skin) {
        var cues=BuilderDoorPanel.child(doorConfig,"keySounds");
        p.clearRows();
        p.row("返回",p::redraw);
        for(var k:keysOf(door,skin)) p.row((cues.contains(k.id)?"♪ ":"")+k.track+" · "+k.channel+" "+k.time+"s",
                ()->edit(p,config,cues,k.id,k));
        p.finishList();
    }

    private static void edit(BuilderDoorPanel p,CompoundTag config,CompoundTag parent,String id,Key key) {
        p.clearRows();p.row("返回",p::redraw);
        var cue = parent.getCompound(id);
        var sound = cue.isEmpty() && key!=null ? DoorSound.SILENT : IntegratedDoorAudio.resolve(config,cue);
        p.textRow(sound.isCustom() ? sound.name() : sound.isSilent()?"静音":"默认铁门声");
        p.row("导入 Ogg Vorbis…",()->{
            try(MemoryStack stack=MemoryStack.stackPush()){
                var filters=stack.mallocPointer(1).put(stack.UTF8("*.ogg")).flip();
                String selected=TinyFileDialogs.tinyfd_openFileDialog("导入 Ogg Vorbis","",filters,"Ogg Vorbis",false);
                if(selected==null || selected.isBlank())return;
                Path path=Path.of(selected);
                if (!path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".ogg")
                        || Files.size(path)>SoundPayload.MAX_OGG_BYTES)throw new IOException("请选择 2 MiB 以内的 OGG");
                byte[] ogg;
                try(var in=Files.newInputStream(path)){ogg=in.readNBytes(SoundPayload.MAX_OGG_BYTES+1);}
                byte[] bytes=SoundPayload.compress(ogg);
                // A streaming OGG container may carry other codecs. Doors playback expects Vorbis.
                if (bytes.length==0 || ogg.length<35 || !hasVorbisHeader(ogg))throw new IOException("未找到 Vorbis 标识");
                var imported=new DoorSound(path.getFileName().toString(),bytes,sound.volume()>0?sound.volume():.8f,sound.pitch());
                IntegratedDoorAudio.store(config,imported);put(parent,id,imported,key);
                p.message("");edit(p,config,parent,id,key);
            } catch(IOException|RuntimeException ex){p.message(ex.getMessage());}
        });
        p.row("试听",()->{
            var mc=Minecraft.getInstance();
            if(mc.player!=null)DoorSoundPlayer.playCue(mc.level,mc.player.blockPosition(),sound);
        });
        p.field("音量（0–2）",String.valueOf(sound.volume()),value ->
                put(parent,id,new DoorSound(sound.name(),sound.data(),bounded(value,0,2),sound.pitch(),sound.hash()),key));
        p.field("音调（0.5–2）",String.valueOf(sound.pitch()),value ->
                put(parent,id,new DoorSound(sound.name(),sound.data(),sound.volume(),bounded(value,.5f,2),sound.hash()),key));
        p.row("静音 / 清除",()->{
            if(key!=null)parent.remove(id);else put(parent,id,DoorSound.SILENT,null);
            edit(p,config,parent,id,key);
        });
        if(key==null)p.row("恢复默认铁门声",()->{parent.remove(id);edit(p,config,parent,id,null);});
        p.finishList();
    }

    private static boolean hasVorbisHeader(byte[] bytes) {
        if(bytes.length<27)return false;
        int offset=27+Byte.toUnsignedInt(bytes[26]);
        byte[] magic={1,'v','o','r','b','i','s'};
        if(offset+magic.length>bytes.length)return false;
        for(int i=0;i<magic.length;i++)if(bytes[offset+i]!=magic[i])return false;
        return true;
    }
    private static float bounded(String text,float min,float max) {
        float value=Float.parseFloat(text);
        if(!Float.isFinite(value)|| value<min ||value>max)throw new IllegalArgumentException("数值超出范围");
        return value;
    }

    private static void put(CompoundTag parent,String id,DoorSound value,Key key) {
        var cue=value.saveCompact();if(key!=null)key.annotate(cue);parent.put(id,cue);
    }

    private enum Field {
        OPEN("开门声音"), CLOSE("关门声音"), VOLUME("音量"), PITCH("音调"), KEYS("匹配的关键帧声音");
        final String title;
        Field(String title){this.title=title;}
    }

    private static class Batch {
        final BuilderDoorPanel p;
        final CompoundTag config;
        final Door source;
        final List<Door> doors;
        final Set<String> targets=new LinkedHashSet<>();
        final Set<Field> fields=EnumSet.noneOf(Field.class);
        Batch(BuilderDoorPanel p,CompoundTag config,Door source,List<Door> doors){this.p=p;this.config=config;this.source=source;this.doors=doors;}
        void draw() {
            p.clearRows();
            p.row("返回",p::redraw);
            p.textRow("将 "+source.name()+" 的勾选项应用到：");
            var groups=config.getCompound("groups");
            for(String id:groups.getAllKeys().stream().sorted().toList()){
                var group=groups.getCompound(id);
                p.row("选择集合 · "+group.getString("name"),()->{
                    for(var member:group.getList("doors",Tag.TAG_STRING)) if(!source.id().equals(member.getAsString()))targets.add(member.getAsString());
                    draw();
                });
            }
            for(var door:doors) if(!door.id().equals(source.id()))p.row(mark(targets.contains(door.id()))+door.name(),()->{
                if(!targets.remove(door.id()))targets.add(door.id());draw();
            });
            for(var field:Field.values())p.row(mark(fields.contains(field))+field.title,()->{
                if(!fields.remove(field))fields.add(field);draw();
            });
            int missing=matched(false);
            if(fields.contains(Field.KEYS) && missing>0)p.textRow("无对应轨道或关键帧："+missing+" 项");
            p.row("确认应用（"+targets.size()+" 扇门）",()->{
                if(fields.isEmpty()||targets.isEmpty()){p.message("请选择门与音效字段");return;}
                matched(true);p.message("已更新 "+targets.size()+" 扇门的所选音效");p.redraw();
            });
            p.finishList();
        }
        private static String mark(boolean yes){return yes?"☑ ":"☐ ";}
        private int matched(boolean apply){
            var all=config.getCompound("doors");
            var src=all.getCompound(source.id());
            int skipped=0;
            for(var d:doors){
                if(!targets.contains(d.id()))continue;
                var dest=apply?BuilderDoorPanel.child(all,d.id()):all.getCompound(d.id());
                if(apply)for(String key:List.of("openSound","closeSound")){
                    var from=src.getCompound(key);
                    var to=DoorSound.load(dest.getCompound(key)).saveCompact();
                    if(fields.contains(key.equals("openSound")?Field.OPEN:Field.CLOSE)){
                        var sound=DoorSound.load(from);
                        to.putString("Name",sound.name());to.putString("Hash",sound.hash());
                    }
                    var sourceSound=DoorSound.load(from);
                    if(fields.contains(Field.VOLUME))to.putFloat("Volume",sourceSound.volume());
                    if(fields.contains(Field.PITCH))to.putFloat("Pitch",sourceSound.pitch());
                    if(!fields.equals(EnumSet.of(Field.KEYS)))dest.put(key,to);
                }
                if(!fields.contains(Field.KEYS))continue;
                var targetKeys=keysOf(d,p.sourceFor(d.id()));
                var keys=src.getCompound("keySounds");
                for(String keyId:keys.getAllKeys()){
                    var value=keys.getCompound(keyId);
                    var sourceNode=source.nodes().stream().filter(n->n.id().equals(value.getString("Track"))).findFirst().orElse(null);
                    if(sourceNode==null){skipped++;continue;}
                    String stem=partSuffix(sourceNode.name(),source);
                    var matches=targetKeys.stream().filter(k->k.direction.equals(value.getString("Direction"))
                            && partSuffix(k.track,d).equals(stem) && k.channel.equals(value.getString("Channel"))
                            && k.index==value.getInt("Index") && Math.abs(k.time-value.getFloat("Time"))<.0001f).toList();
                    if(matches.size()!=1){skipped++;continue;}
                    if(apply){
                        var target=matches.getFirst();var copy=value.copy();target.annotate(copy);
                        BuilderDoorPanel.child(dest,"keySounds").put(target.id,copy);
                    }
                }
            }
            return skipped;
        }
        private static String partSuffix(String part,Door d){return part.startsWith(d.name())?part.substring(d.name().length()):part;}
    }
}
