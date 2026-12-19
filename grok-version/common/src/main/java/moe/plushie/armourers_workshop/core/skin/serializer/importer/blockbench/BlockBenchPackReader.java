package moe.plushie.armourers_workshop.core.skin.serializer.importer.blockbench;

import moe.plushie.armourers_workshop.core.math.OpenSize2f;
import moe.plushie.armourers_workshop.core.math.OpenVector3f;
import moe.plushie.armourers_workshop.core.skin.serializer.importer.PackObject;
import moe.plushie.armourers_workshop.core.skin.serializer.importer.PackResourceSet;
import moe.plushie.armourers_workshop.core.skin.serializer.io.IOConsumer;
import moe.plushie.armourers_workshop.core.skin.serializer.io.IODataObject;
import moe.plushie.armourers_workshop.core.skin.serializer.io.IOFunction;
import moe.plushie.armourers_workshop.core.utils.OpenDirection;
import moe.plushie.armourers_workshop.core.utils.JsonSerializer;
import moe.plushie.armourers_workshop.core.utils.OpenPrimitive;
import org.jetbrains.annotations.Nullable;

import java.io.File;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Supplier;

/**
 * <a href="https://www.blockbench.net/wiki/docs/bbmodel">The .bbmodel format</a>
 * <a href="https://github.com/JannisX11/blockbench/blob/master/js/io/formats/bbmodel.js">bbmodel.js</a>
 */
public class BlockBenchPackReader {
    public static final int MAX_MODEL_BYTES = 50 * 1024 * 1024;

    protected final String name;
    protected final PackResourceSet resourceSet;
    private final java.nio.file.Path projectRoot;

    public BlockBenchPackReader(File file) throws IOException {
        this(file,null);
    }

    public BlockBenchPackReader(File file,java.nio.file.Path projectRoot) throws IOException {
        this.projectRoot = projectRoot;
        this.name = file.getName();
        this.resourceSet = new PackResourceSet(file);
    }

    public BlockBenchPack readPack() throws IOException {
        var model = resourceSet.findResource("(.*)\\.bbmodel$");
        if (model == null) throw new IOException("error.bb.loadModel.noModel");
        // Apply the same bound to files, directory entries and inflated archive entries.
        try (var input = model.inputStream()) {
            var bytes = input.readNBytes(MAX_MODEL_BYTES + 1);
            if (bytes.length > MAX_MODEL_BYTES) throw new IOException("单个 bbmodel 超过 50 MiB");
            var object = JsonSerializer.readFromStream(new ByteArrayInputStream(bytes));
            if (projectRoot != null) resolveVehicleFiles(new PackObject(object).jsonValue());
            return parsePackObject(new PackObject(object));
        }
    }

    private void resolveVehicleFiles(com.google.gson.JsonElement element) throws IOException {
        if (element.isJsonArray()) {
            for (var child : element.getAsJsonArray()) resolveVehicleFiles(child);
        }
        if (!element.isJsonObject()) return;
        var json = element.getAsJsonObject();
        var file = json.get("file");
        if (file != null && file.isJsonPrimitive() && !file.getAsString().isBlank()) {
            String key = file.getAsString();
            var path = projectRoot.resolve(key).normalize();
            if (!key.startsWith("sounds/") || !key.endsWith(".ogg") || !path.startsWith(projectRoot.resolve("sounds"))
                    || !java.nio.file.Files.isRegularFile(path)) throw new IOException("整车工程缺少声音 "+key);
            json.addProperty("file",path.toAbsolutePath().toString());
        }
        for (var entry : json.entrySet()) resolveVehicleFiles(entry.getValue());
    }

    protected BlockBenchPack parsePackObject(PackObject object) throws IOException {
        BlockBenchPbrImporter.prepare(object.jsonValue().getAsJsonObject());
        var builder = new BlockBenchPack.Builder();

        // in the block bench 5.x, all group already extracted into a alone table.
        var groups = new HashMap<String, PackObject>();

        // pack info
        object.at("name", it -> builder.name(it.stringValue()));
        //object.at("model_identifier", it -> builder.name(it.stringValue())); // 5.x
//        object.at("description", it -> builder.description(it.stringValue()));
//        object.at("author", it -> builder.author(it.collect(IDataPackObject::stringValue)));
//        object.at("model_identifier", it -> builder.modelIdentifier(it.stringValue()));
        object.at("meta.format_version", it -> builder.version(it.stringValue()));
        object.at("meta.model_format", it -> builder.format(it.stringValue()));

        object.at("resolution", it -> builder.resolution(it.size2fValue()));
        object.at("display", it -> builder.setUseItemTransforms(true));

        object.each("groups", it -> groups.put(it.get("uuid").stringValue(), it));
        object.each("elements", it -> builder.addElement(parseElementObject(it)));
        object.each("textures", it -> builder.addTexture(parseTextureObject(it)));
        object.each("animations", it -> builder.addAnimation(parseAnimationObject(it)));

        object.each("outliner", it -> builder.addOutliner(parseChildOutlinerObject(it, groups)));

        object.each("display", (name, it) -> builder.addDisplay(name, parseTransformObject(it)));

        return builder.build();
    }

    protected BlockBenchElement parseElementObject(PackObject object) throws IOException {
        return (switch (object.get("type").stringValue()) {
            case "cube" -> parseElementObject(BlockBenchCube.Builder::new, builder -> {
                object.at("from", it -> builder.from(it.vector3fValue()));
                object.at("to", it -> builder.to(it.vector3fValue()));

                object.at("origin", it -> builder.origin(it.vector3fValue()));
                object.at("rotation", it -> builder.rotation(it.vector3fValue()));

                object.at("inflate", it -> builder.inflate(it.floatValue()));

                object.at("allow_mirror_modeling", it -> builder.allowMirrorModeling(it.boolValue()));
                object.at("render_order", it -> builder.renderOrder(it.stringValue()));
                object.at("box_uv", it -> builder.boxUV(it.boolValue()));
                object.at("mirror_uv", it -> builder.mirrorUV(it.boolValue()));
                object.at("uv_offset", it -> builder.uvOffset(it.vector2fValue()));

                object.at("faces", c1 -> {
                    c1.at("north", it -> builder.addFace(OpenDirection.NORTH, parseFaceObject(it)));
                    c1.at("south", it -> builder.addFace(OpenDirection.SOUTH, parseFaceObject(it)));
                    c1.at("east", it -> builder.addFace(OpenDirection.EAST, parseFaceObject(it)));
                    c1.at("west", it -> builder.addFace(OpenDirection.WEST, parseFaceObject(it)));
                    c1.at("up", it -> builder.addFace(OpenDirection.UP, parseFaceObject(it)));
                    c1.at("down", it -> builder.addFace(OpenDirection.DOWN, parseFaceObject(it)));
                });
            });
            case "mesh" -> parseElementObject(BlockBenchMesh.Builder::new, builder -> {
                object.at("origin", it -> builder.origin(it.vector3fValue()));
                //object.at("origin", it -> builder.origin(it.vector3fValue()));
                object.at("rotation", it -> builder.rotation(it.vector3fValue()));

                object.at("allow_mirror_modeling", it -> builder.allowMirrorModeling(it.boolValue()));
                object.at("render_order", it -> builder.renderOrder(it.stringValue()));
                object.at("box_uv", it -> builder.boxUV(it.boolValue()));
                object.at("mirror_uv", it -> builder.mirrorUV(it.boolValue()));
                object.at("uv_offset", it -> builder.uvOffset(it.vector2fValue()));

                object.each("vertices", (key, value) -> {
                    builder.addVertex(key, value.vector3fValue());
                });

                object.each("faces", (key, value) -> {
                    var builder2 = new BlockBenchMeshFace.Builder();
                    value.each("uv", (key2, value2) -> builder2.addUV(key2, value2.vector2fValue()));
                    value.each("vertices", it2 -> builder2.addVertex(it2.stringValue()));
                    value.at("texture", it2 -> {
                        if (!it2.isNull()) {
                            builder2.texture(it2.intValue());
                        }
                    });
                    var face = builder2.build();
                    value.at("omiya_cabin_light", it -> face.cabinLight = cabinLight(it));
                    builder.addFace(key, face);
                });
            });
            case "locator" -> parseElementObject(BlockBenchLocator.Builder::new, builder -> {
                object.at("position", it -> builder.position(it.vector3fValue()));
                object.at("rotation", it -> builder.rotation(it.vector3fValue()));
            });
            case "null_object" -> parseElementObject(BlockBenchNull.Builder::new, builder -> {
                object.at("position", it -> builder.position(it.vector3fValue()));
            });
            default -> parseElementObject(BlockBenchElement.Builder::new, null);
        }).apply(object);
    }

    protected <T extends BlockBenchElement.Builder> IOFunction<PackObject, BlockBenchElement> parseElementObject(Supplier<T> supplier, @Nullable IOConsumer<T> consumer) {
        return object -> {
            var builder = supplier.get();

            object.at("uuid", it -> builder.uuid(it.stringValue()));
            object.at("name", it -> builder.name(it.stringValue()));
            object.at("type", it -> builder.type(it.stringValue()));

            object.at("export", it -> builder.export(it.boolValue()));

            // ignore_inherited_scale
            // visibility
            // locked

            if (consumer != null) {
                consumer.accept(builder);
            }

            return builder.build();
        };
    }

    protected BlockBenchOutliner parseOutlinerObject(PackObject object, Map<String, PackObject> groups) throws IOException {
        var builder = new BlockBenchOutliner.Builder();

        // in block bench 4.x, the group is itself.
        var group = groups.getOrDefault(object.get("uuid").stringValue(), object);

        group.at("uuid", it -> builder.uuid(it.stringValue()));
        group.at("name", it -> builder.name(it.stringValue()));

        group.at("origin", it -> builder.origin(it.vector3fValue()));
        group.at("rotation", it -> builder.rotation(it.vector3fValue()));

        group.at("export", it -> builder.export(it.boolValue()));

        object.each("children", it -> builder.addChild(parseChildOutlinerObject(it, groups)));

        return builder.build();
    }

    protected Object parseChildOutlinerObject(PackObject object, Map<String, PackObject> groups) throws IOException {
        if (object.type() == IODataObject.Type.STRING) {
            return object.stringValue();
        }
        return parseOutlinerObject(object, groups);
    }

    protected BlockBenchDisplay parseTransformObject(PackObject object) throws IOException {
        var builder = new BlockBenchDisplay.Builder();
        object.at("translation", it -> builder.translation(it.vector3fValue()));
        object.at("rotation", it -> builder.rotation(it.vector3fValue()));
        object.at("scale", it -> builder.scale(it.vector3fValue()));
        return builder.build();
    }

    protected BlockBenchTexture parseTextureObject(PackObject object) throws IOException {
        var builder = new BlockBenchTexture.Builder();
        object.at("name", it -> builder.name(it.stringValue()));
        object.at("uuid", it -> builder.uuid(it.stringValue()));
        object.at("source", it -> builder.source(it.stringValue()));
        object.at("group", it -> builder.group(it.stringValue()));
        object.at("pbr_channel", it -> builder.pbrChannel(it.stringValue()));
        object.at("aw_pbr_parent", it -> builder.pbrParent(it.stringValue()));
        object.at("aw_pbr_type", it -> builder.pbrType(it.stringValue()));
        object.at("render_mode", it -> builder.renderMode(it.stringValue()));
        object.at("frame_time", it -> builder.frameTime(it.intValue()));
        object.at("frame_order_type", it -> builder.frameOrderType(it.stringValue()));
        object.at("frame_order", it -> builder.frameOrder(it.stringValue()));
        object.at("frame_interpolate", it -> builder.frameInterpolate(it.boolValue()));
        object.at("width", width -> object.at("height", height -> builder.imageSize(new OpenSize2f(width.floatValue(), height.floatValue()))));
        object.at("uv_width", width -> object.at("uv_height", height -> builder.textureSize(new OpenSize2f(width.floatValue(), height.floatValue()))));
        return builder.build();
    }

    protected BlockBenchAnimation parseAnimationObject(PackObject object) throws IOException {
        var builder = new BlockBenchAnimation.Builder();
        object.at("name", it -> builder.name(it.stringValue()));
        object.at("uuid", it -> builder.uuid(it.stringValue()));
        object.at("loop", it -> builder.loop(it.stringValue()));
        object.at("length", it -> builder.duration(it.floatValue()));
        object.each("animators", (key, it) -> builder.addAnimator(parseAnimatorObject(key, it)));
        // "override"
        // "snapping"
        // "selected"
        // "anim_time_update"
        // "blend_weight"
        // "start_delay"
        // "loop_delay"
        return builder.build();
    }

    protected BlockBenchAnimator parseAnimatorObject(String uuid, PackObject object) throws IOException {
        var builder = new BlockBenchAnimator.Builder(uuid);
        object.at("name", it -> builder.name(it.stringValue()));
        // The animators map key identifies the target node, even if the track has its own UUID.
        object.at("type", it -> builder.type(it.stringValue()));
        object.at("rotation_global", it -> builder.rotationGlobal(it.boolValue()));
        object.at("quaternion_interpolation", it -> builder.quaternionInterpolation(it.boolValue()));
        object.each("keyframes", fo -> {
            var fb = new BlockBenchKeyframe.Builder();
            fo.at("uuid", it -> fb.uuid(it.stringValue()));
            fo.at("channel", it -> fb.name(it.stringValue()));
            fo.at("time", it -> fb.time(it.floatValue()));
            fo.at("interpolation", it -> {
                fb.interpolation(it.stringValue());
                if (it.stringValue().equals("bezier")) {
                    var values = new ArrayList<OpenVector3f>();
                    var parameters = new ArrayList<Float>();
                    //fo.get("bezier_linked");
                    values.add(fo.get("bezier_left_time").vector3fValue());
                    values.add(fo.get("bezier_left_value").vector3fValue());
                    values.add(fo.get("bezier_right_time").vector3fValue());
                    values.add(fo.get("bezier_right_value").vector3fValue());
                    for (var parameter : values) {
                        parameters.add(parameter.x());
                        parameters.add(parameter.y());
                        parameters.add(parameter.z());
                    }
                    fb.parameters(parameters);
                }
            });
            fo.each("data_points", it -> {
                var point = new LinkedHashMap<String, OpenPrimitive>();
                for (var entry : it.entrySet()) {
                    var key = entry.getKey();
                    var value = entry.getValue();
                    switch (value.type()) {
                        case BOOLEAN -> point.put(key, OpenPrimitive.of(value.boolValue()));
                        case NUMBER -> point.put(key, OpenPrimitive.of(value.floatValue()));
                        case STRING -> point.put(key, OpenPrimitive.of(value.stringValue()));
                        default -> throw new IOException("a unknown point type of " + value);
                    }
                }
                fb.point(point);
            });
            builder.addFrame(fb.build());
        });
        return builder.build();
    }


    protected BlockBenchCubeFace parseFaceObject(PackObject object) throws IOException {
        var builder = new BlockBenchCubeFace.Builder();
        object.at("rotation", it -> builder.rotation(it.intValue()));
        object.at("uv", it -> builder.uv(it.rectangle2fValue()));
        object.at("texture", it -> {
            if (!it.isNull()) {
                builder.texture(it.intValue());
            }
        });
        var face = builder.build();
        object.at("omiya_cabin_light", it -> face.cabinLight = cabinLight(it));
        return face;
    }

    private static int cabinLight(PackObject input) throws IOException {
        float value = input.floatValue();
        if (!Float.isFinite(value) || value < 0 || value > 1) throw new IOException("omiya_cabin_light 范围 0..1");
        return Math.round(value * 239);
    }

    public String name() {
        return name;
    }
}
