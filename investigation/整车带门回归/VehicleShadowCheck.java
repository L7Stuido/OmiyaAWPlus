package jp.omiyalab.trainlighting.vehicle;

import java.util.*;
import jp.omiyalab.omiyadoors.client.lighting.DoorLighting.Material;
import moe.plushie.armourers_workshop.core.math.OpenVector3f;

public final class VehicleShadowCheck {
    public static void run(VehicleDoorModel model) {
        var parts = VehicleDoorShadows.bake(model);
        var moving = new HashSet<String>();
        var materials = Collections.newSetFromMap(new IdentityHashMap<Material,Boolean>());
        int faces = 0;
        var sources = model.opticalParts();
        if (parts.size() != sources.size()) throw new AssertionError("door mesh order changed");
        for (int index = 0; index < parts.size(); index++) {
            var part = parts.get(index);
            var source = sources.get(index);
            var shut = model.transform(source, 0, false, OpenVector3f.ZERO);
            var open = model.transform(source, 1, false, OpenVector3f.ZERO);
            if (!shut.last().pose().equals(open.last().pose())) moving.add(source.door());
            for (var face : part.faces()) {
                faces++;
                materials.add(face.material());
                if (!Float.isFinite(face.a().x() + face.b().y() + face.c().z() + face.a().u() + face.b().v()))
                    throw new AssertionError("non-finite door shadow vertex");
            }
        }
        if (!moving.equals(model.doors.keySet()) || faces == 0) throw new AssertionError("missing moving occluders");
        boolean solid = false, translucent = false;
        for (var material : materials) {
            var bytes = material.alpha();
            if (bytes == null) solid = true;
            else for (int i=0; i<bytes.limit(); i++) {
                solid |= (bytes.get(i)&255) == 255;
                translucent |= (bytes.get(i)&255) < 255;
            }
        }
        if (!solid || !translucent) throw new AssertionError("DZ38 door metal or transparent material missing");
        System.out.println("world door shadows: " + parts.size() + " meshes, " + faces
                + " triangles, " + materials.size() + " materials, partial alpha=" + translucent);
    }

    public static void checkPorts(VehicleDoorModel model) {
        // Two markers in one block, outside the car shell. Test both directions and a bare-cell miss.
        var eye = new net.minecraft.world.phys.Vec3(0, 20, 0);
        var far = new VehicleDoorModel.Port("rear", net.minecraft.world.phys.AABB.ofSize(eye.add(.7,0,0),.1,.1,.1), List.of("R"));
        var near = new VehicleDoorModel.Port("front", net.minecraft.world.phys.AABB.ofSize(eye.add(.2,0,0),.1,.1,.1), List.of("L"));
        var candidates = List.of(far, near);
        if (model.pickPort(candidates, eye, eye.add(1,0,0), OpenVector3f.ZERO, net.minecraft.world.phys.Vec3.ZERO) != near
                || model.pickPort(candidates, eye.add(1,0,0), eye, OpenVector3f.ZERO, net.minecraft.world.phys.Vec3.ZERO) != far
                || model.pickPort(candidates, eye.add(0,.2,0), eye.add(1,.2,0), OpenVector3f.ZERO, net.minecraft.world.phys.Vec3.ZERO) != null)
            throw new AssertionError("overlapping block port selection");
        for (int angle : new int[]{0,90,180,270}) {
            var rotation = new OpenVector3f(0,angle,0);
            var ports = model.ports(rotation);
            var boxes = model.portBoxes(rotation);
            var state = model.newState();
            state.input("left", true, 70);
            state.tick(130, (door, a, b) -> false);
            if (!new HashSet<>(ports.values()).equals(boxes.keySet()) || !boxes.equals(model.portBoxes(rotation)))
                throw new AssertionError("missing fixed port after opening");
            for (var entry : boxes.entrySet()) for (var marker : entry.getValue()) {
                var box = marker.box();
                if (!VehicleDoorModel.savedGroupsAt(model.portLayout(), rotation, entry.getKey()).equals(marker.groups()))
                    throw new AssertionError("cold blueprint lost door channels");
                if (!marker.groups().equals(List.of("left"))) throw new AssertionError("wrong subtarget channel");
                if (box.getSize() <= 0 || !new net.minecraft.world.phys.AABB(entry.getKey()).contains(box.getCenter()))
                    throw new AssertionError("port marker left its storage cell");
            }
        }
    }
}
