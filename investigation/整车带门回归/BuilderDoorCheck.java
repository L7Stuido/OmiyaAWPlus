package moe.plushie.armourers_workshop.builder.client.gui.advancedbuilder.panel;

import java.util.*;
import com.apple.library.coregraphics.CGSize;
import moe.plushie.armourers_workshop.core.math.OpenPoseStack;
import moe.plushie.armourers_workshop.core.skin.Skin;
import moe.plushie.armourers_workshop.core.skin.door.IntegratedDoorCatalog;
import moe.plushie.armourers_workshop.core.skin.door.IntegratedDoorSnapshot;
import moe.plushie.armourers_workshop.core.skin.property.SkinProperty;
import moe.plushie.armourers_workshop.core.skin.serializer.document.SkinDocument;
import moe.plushie.armourers_workshop.core.skin.serializer.document.SkinDocumentListener;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

public final class BuilderDoorCheck {
    public static void run(Skin skin) throws Exception {
        var ids=new LinkedHashSet<String>();
        var doors=IntegratedDoorCatalog.from(skin);
        for (var door:doors) for (var n:door.nodes()) ids.add(n.id());
        var index=new BuilderDoorSurfaces();
        index.add(skin.parts(),new OpenPoseStack().last().pose(),ids);
        var boxes=index.bounds();
        var leaf=doors.stream().flatMap(d->d.nodes().stream())
                .filter(n->n.role()==IntegratedDoorCatalog.Role.LEAF).findFirst().orElseThrow();
        AABB box=Objects.requireNonNull(boxes.get(leaf.id()));
        BuilderDoorSurfaces.Ray hit=null;
        Vec3 offset=null;
        for (Vec3 axis:List.of(new Vec3(1,0,0),new Vec3(-1,0,0),new Vec3(0,0,1),new Vec3(0,0,-1))) {
            for (double u:List.of(.2,.5,.8)) for (double v:List.of(.2,.5,.8)) {
                var mid=new Vec3(box.minX+box.getXsize()*u,box.minY+box.getYsize()*v,box.minZ+box.getZsize()*u);
                var ray=new BuilderDoorSurfaces.Ray(mid.add(axis.scale(500)),mid.subtract(axis.scale(15)));
                var result=index.pick(ray);
                if(result!=null && result.node().equals(leaf.id())) {hit=ray;offset=axis.scale(120);break;}
            }
            if(hit!=null)break;
        }
        if(hit==null)throw new AssertionError("Cannot select the actual passenger door in the editor: "+box);
        var nearer=new OpenPoseStack();
        nearer.translate((float)offset.x,(float)offset.y,(float)offset.z);
        index.add(skin.parts(),nearer.last().pose(),Set.of());
        if(index.pick(hit)!=null)throw new AssertionError("Picked a door through an intervening body shell");
        var shifted=new BuilderDoorSurfaces();
        var pose=new OpenPoseStack();
        pose.translate(-600,-600,-600);
        shifted.add(skin.parts(),pose.last().pose(),ids);
        var negative=shifted.bounds().get(leaf.id());
        var correct=box.move(-600,-600,-600);
        if(negative.maxX>=0 || negative.maxY>=0 || negative.maxZ>=0 ||
                negative.getCenter().distanceTo(correct.getCenter())>.002 || Math.abs(negative.getXsize()-correct.getXsize())>.002)
            throw new AssertionError("Incorrect camera target for an all-negative part "+negative+" vs "+correct);

        var edited=new SkinDocument();
        var mirror=new SkinDocument();
        int[] commits={0};
        edited.addListener(new SkinDocumentListener(){
            @Override public void documentDidChangeProperties(CompoundTag tag) {mirror.updateProperties(tag);commits[0]++;}
        });
        var config=new CompoundTag();
        config.putString("soundData","长🔔".repeat(21000));
        var property=SkinProperty.<Object>normal(IntegratedDoorCatalog.CONFIG,"");
        edited.put(property,IntegratedDoorSnapshot.encodedConfig(config.toString()));
        if(commits[0]!=1 || !IntegratedDoorSnapshot.readTag(mirror.properties()).equals(config))
            throw new AssertionError("Builder edit did not survive AW's document change");
        var doc=new SkinDocument();
        doc.setType(moe.plushie.armourers_workshop.core.skin.serializer.document.SkinDocumentTypes.BLOCK);
        var follow=doc.root().children().stream().filter(n->n.id().equals("float")).findFirst().orElseThrow();
        String identifier="db:builder_door_fixture";
        var loader=moe.plushie.armourers_workshop.core.skin.SkinLoader.getInstance();
        loader.addSkin(identifier,skin);
        try {
            follow.setSkin(new moe.plushie.armourers_workshop.core.skin.SkinDescriptor(identifier,skin.type()));
            doc.put(property,IntegratedDoorSnapshot.encodedConfig(config.toString()));
            var exporter=new moe.plushie.armourers_workshop.core.skin.serializer.document.SkinDocumentExporter(doc);
            var output=exporter.execute(null,new moe.plushie.armourers_workshop.core.utils.OpenGameProfile(new UUID(0,1),"fixture"));
            var outputDoors=IntegratedDoorCatalog.from(output);
            var names=output.animations().stream().map(a->a.name()).toList();
            if (!names.equals(skin.animations().stream().map(a->a.name()).toList())
                    || !outputDoors.equals(doors) || !IntegratedDoorSnapshot.readTag(output.properties()).equals(config)) {
                throw new AssertionError("Follow-node export lost animations, node roles or custom settings: "+names+" "+outputDoors);
            }
        } finally {loader.removeSkin(identifier);}
        for(var screen:List.of(new CGSize(320,240),new CGSize(384,216),new CGSize(960,540),new CGSize(1920,540))) {
            for (int contentHeight:List.of(110,235)) {
                var area=BuilderDoorPanel.pageFrame(screen,new CGSize(200,contentHeight),true);
                if(Math.abs(area.x-(screen.width-100))>.01 || area.width!=100
                        || Math.abs(area.y+area.height-screen.height)>.01 || area.y<screen.height*.53
                        || area.height>contentHeight*.5+.01 || area.height<50)
                    throw new AssertionError("Door editor must share the bottom of the original right column: "+area+" on "+screen);
            }
        }
        System.out.println("builder door preview OK: "+boxes.size()+" identified parts; leaf, occlusion, negative focus, document sync, node-export clips, four GUI sizes");
    }
}
