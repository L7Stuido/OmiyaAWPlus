package moe.plushie.armourers_workshop.core.client.bake;

import moe.plushie.armourers_workshop.api.annotation.Dist;
import moe.plushie.armourers_workshop.api.annotation.OnlyIn;
import moe.plushie.armourers_workshop.api.client.IRenderType;
import moe.plushie.armourers_workshop.api.core.math.ITransform;
import moe.plushie.armourers_workshop.core.data.color.ColorDescriptor;
import moe.plushie.armourers_workshop.core.math.OpenPoseStack;
import moe.plushie.armourers_workshop.core.math.OpenRectangle3f;
import moe.plushie.armourers_workshop.core.math.OpenRectangle3i;
import moe.plushie.armourers_workshop.core.math.OpenTransform3f;
import moe.plushie.armourers_workshop.core.math.OpenVector3f;
import moe.plushie.armourers_workshop.core.math.OpenVoxelShape;
import moe.plushie.armourers_workshop.core.skin.SkinPreviewData;
import moe.plushie.armourers_workshop.core.skin.geometry.SkinGeometryFace;
import moe.plushie.armourers_workshop.core.skin.geometry.SkinGeometryOptions;
import moe.plushie.armourers_workshop.core.skin.geometry.SkinGeometryTypes;
import moe.plushie.armourers_workshop.core.skin.geometry.cube.SkinCubeFace;
import moe.plushie.armourers_workshop.core.skin.geometry.cube.SkinCubeFaceCuller;
import moe.plushie.armourers_workshop.core.skin.geometry.mesh.SkinMeshFace;
import moe.plushie.armourers_workshop.core.client.texture.SmartTexture;
import moe.plushie.armourers_workshop.core.skin.part.SkinPart;
import moe.plushie.armourers_workshop.core.skin.part.SkinPartTransform;
import moe.plushie.armourers_workshop.core.skin.part.SkinPartType;
import moe.plushie.armourers_workshop.core.skin.part.SkinPartTypes;
import moe.plushie.armourers_workshop.core.skin.serializer.SkinUsedCounter;
import moe.plushie.armourers_workshop.core.skin.texture.PlayerSkinModel;
import moe.plushie.armourers_workshop.core.skin.texture.SkinPaintColor;
import moe.plushie.armourers_workshop.core.skin.texture.SkinPaintData;
import moe.plushie.armourers_workshop.core.skin.texture.SkinPaintTypes;
import org.apache.commons.lang3.tuple.Pair;
import org.apache.commons.lang3.tuple.Triple;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.function.BiConsumer;

@OnlyIn(Dist.CLIENT)
public class BakedGeometryQuads {

    //private final HashMap<Direction, ArrayList<BakedCubeFace>> dirFaces = new HashMap<>();
    private final HashMap<IRenderType, CompressedList<BakedGeometryFace>> splitFaces = new HashMap<>();

    private final OpenVoxelShape shape;
    private final ColorDescriptor colorInfo;
    private final SkinUsedCounter usedCounter;

    public BakedGeometryQuads(OpenVoxelShape shape, ColorDescriptor colorInfo, SkinUsedCounter usedCounter) {
        this.shape = shape;
        this.colorInfo = colorInfo;
        this.usedCounter = usedCounter;
    }

    public static QuadsList<SkinPartType> from(SkinPart part) {
        var quads = new QuadsList<SkinPartType>();
        var geometries = part.geometries();
        var shape = geometries.shape();
        var bounds = new OpenRectangle3i(shape.bounds());
        SkinCubeFaceCuller.cullFaces2(geometries, bounds, part.type()).forEach(result -> {
            // when has a different part type, it means the skin part was split.
            var newTransform = OpenTransform3f.createTranslateTransform(new OpenVector3f(result.origin()));
            var newShape = shape;
            if (result.partType() != part.type()) {
                var fixedBounds = result.bounds().offset(bounds.origin());
                newShape = OpenVoxelShape.box(fixedBounds);
            }
            var newQuads = new BakedGeometryQuads(newShape, new ColorDescriptor(), result.usedCounter());
            newQuads.loadFaces(part, result.faces());
            quads.add(result.partType(), newTransform, newQuads);
        });
        return quads;
    }

    public static QuadsList<SkinPartType> from(SkinPreviewData previewData) {
        var allQuads = new QuadsList<SkinPartType>();
        if (previewData == null) {
            return allQuads;
        }
        previewData.forEach((transform, data) -> {
            var shape = data.shape();
            var bounds = new OpenRectangle3i(shape.bounds());
            SkinCubeFaceCuller.cullFaces2(data, bounds, SkinPartTypes.BLOCK).forEach(result -> {
                var quads = new BakedGeometryQuads(shape, new ColorDescriptor(), result.usedCounter());
                quads.loadFaces(null, result.faces());
                allQuads.add(result.partType(), transform, quads);
            });
        });
        return allQuads;
    }

    public static QuadsList<SkinPartType> from(SkinPaintData paintData) {
        var allQuads = new QuadsList<SkinPartType>();
        if (paintData == null) {
            return allQuads;
        }
        var model = PlayerSkinModel.from(paintData.width(), paintData.height(), paintData.slim());
        model.forEach((parType, box) -> {
            var faces = new ArrayList<SkinGeometryFace>();
            var origin = parType.guideOriginByModel(model);
            box.forEach((texture, x, y, z, dir) -> {
                var paintColor = SkinPaintColor.of(paintData.getColor(texture));
                if (paintColor.paintType() == SkinPaintTypes.NONE) {
                    return;
                }
                // in the vanilla's player textures are rendering without diffuse lighting.
                var id = dir.get3DDataValue();
                var shape = new OpenRectangle3f(origin.x() + x, origin.y() + y, origin.z() + z, 1, 1, 1);
                var transform = OpenTransform3f.IDENTITY;
                faces.add(new SkinCubeFace(id, SkinGeometryTypes.BLOCK_SOLID, SkinGeometryOptions.EMPTY, transform, null, shape, dir, paintColor, 255));
            });
            if (!faces.isEmpty()) {
                var bounds = new OpenRectangle3f(origin.x(), origin.y(), origin.z(), box.width(), box.height(), box.depth());
                var quads = new BakedGeometryQuads(OpenVoxelShape.box(bounds), new ColorDescriptor(), new SkinUsedCounter());
                quads.loadFaces(null, faces);
                allQuads.add(parType, OpenTransform3f.IDENTITY, quads);
            }
        });
        return allQuads;
    }

    public static BakedGeometryQuads merge(BakedGeometryQuads parent, List<Pair<ITransform, BakedGeometryQuads>> children) {
        // when children is empty, we no needs merge action.
        if (children.isEmpty()) {
            return parent;
        }
        // we need to recalculate the render bounds and shape.
        var mergedShape = parent.shape().copy();
        children.forEach(pair -> {
            var transform = pair.getKey();
            var child = pair.getValue();
            if (child.shape().isEmpty()) {
                return;
            }
            var shape = child.shape().copy();
            var poseStack = new OpenPoseStack();
            transform.apply(poseStack);
            shape.mul(poseStack.last().pose());
            mergedShape.add(shape);
        });
        if (!mergedShape.isEmpty()) {
            mergedShape.optimize();
        }
        var mergedQuads = new BakedGeometryQuads(mergedShape, parent.colorInfo().copy(), parent.usedCounter().copy());
        parent.splitFaces.forEach((key, value) -> mergedQuads.splitFaces.put(key, value.copy()));
        children.forEach(pair -> {
            var transform = pair.getKey();
            var child = pair.getValue();
            child.splitFaces.forEach((key, value) -> mergedQuads.splitFaces.computeIfAbsent(key, CompressedList::new).addAll(transform, value));
            mergedQuads.colorInfo().add(child.colorInfo());
            mergedQuads.usedCounter().add(child.usedCounter());
        });
        return mergedQuads;
    }

    public void forEach(BiConsumer<IRenderType, CompressedList<BakedGeometryFace>> action) {
        splitFaces.forEach(action);
    }

//    public void forEach(OpenRay ray, Consumer<BakedCubeFace> recorder) {
//        if (dirFaces.isEmpty()) {
//            loadDirFaces();
//        }
//        dirFaces.forEach((dir, faces) -> {
//            for (var face : faces) {
//                if (face.intersects(ray)) {
//                    recorder.accept(face);
//                }
//            }
//        });
//    }

    private record Corner(float x, float y, float z, float u, float v) {}
    private record Pane(IRenderType material, ITransform transform, java.util.Set<Corner> corners) {
        static Pane of(SkinMeshFace face, IRenderType material) {
            var corners = new java.util.HashSet<Corner>();
            for (var vertex : face.vertices()) {
                var pos = vertex.position();
                var uv = vertex.textureCoords();
                corners.add(new Corner(pos.x(),pos.y(),pos.z(),uv.x(),uv.y()));
            }
            return new Pane(material,face.transform(),corners);
        }
    }

    private static boolean windowPart(SkinPart part) {
        if (part == null) return false;
        String name = java.util.Objects.toString(part.name(),"").toLowerCase(java.util.Locale.ROOT);
        if (name.contains("窗") || name.contains("玻璃") || name.contains("风挡") || name.contains("门")
                || name.contains("glass") || name.contains("window") || name.contains("glazing")) return true;
        return part.properties().get("omiya:surface_names") instanceof List<?> names
                && names.stream().anyMatch(value -> value instanceof String s && s.contains("玻璃"));
    }

    private void loadFaces(SkinPart part, Collection<? extends SkinGeometryFace> geometryFaces) {
        // MESH already draws both sides. A reversed copy of the same pane would
        // multiply transmission twice. Keep different UVs, offsets and moving parts.
        var panes = windowPart(part) ? new java.util.HashSet<Pane>() : null;
        var cubeSides = new java.util.IdentityHashMap<Object, Integer>();
        if (panes != null) {
            for (var face : geometryFaces) {
                if (face instanceof SkinCubeFace cube && cube.isVisible() && cube.texturePos() != null && cube.texturePos().data() != null) {
                    cubeSides.merge(cube.boundingBox(), 1 << cube.direction().ordinal(), (a, b) -> a | b);
                }
            }
        }
        for (var geometryFace : geometryFaces) {
            if (!geometryFace.isVisible()) {
                continue;
            }
            var bakedFace = new BakedGeometryFace(part, geometryFace);
            boolean paired = geometryFace instanceof SkinCubeFace cube &&
                    (cubeSides.getOrDefault(cube.boundingBox(), 0) & (1 << cube.direction().opposite().ordinal())) != 0;
            addLayer(panes, paired, geometryFace, bakedFace.renderType(), bakedFace);
            for (var variant : bakedFace.renderTypeVariants()) addLayer(panes, paired, geometryFace, variant, bakedFace);
            if (bakedFace.defaultColor() != null) {
                colorInfo.add(bakedFace.defaultColor());
            }
        }
        for (var filteredFaces : splitFaces.values()) {
            filteredFaces.sort(Comparator.comparingDouble(BakedGeometryFace::priority));
            usedCounter.addFaceTotal(filteredFaces.size());
        }
    }

//    private void loadDirFaces() {
//        splitFaces.values().forEach(faces -> faces.forEach(face -> {
//            dirFaces.computeIfAbsent(face.getDirection(), k -> new ArrayList<>()).add(face);
//        }));
//    }

    private void addLayer(java.util.Set<Pane> panes, boolean paired, SkinGeometryFace geometry, IRenderType renderType, BakedGeometryFace bakedFace) {
        // Mixed atlas faces have a cutout base and a separate translucent variant.
        if (panes != null && renderType.isTranslucent() && !renderType.isEmissive()) {
            var texture = SmartTexture.of(renderType);
            if (texture != null && geometry instanceof SkinMeshFace mesh && mesh.type() == SkinGeometryTypes.MESH) {
                if (!panes.add(Pane.of(mesh, renderType))) return;
                renderType = texture.windowMesh();
            } else if (texture != null && (geometry.type() == SkinGeometryTypes.CUBE
                    || geometry.type() == SkinGeometryTypes.CUBE_CULL)) {
                // A closed pane has two skins. A one-face pane still needs two-sided viewing.
                renderType = texture.windowCube(paired || geometry.type() == SkinGeometryTypes.CUBE_CULL);
            }
        }
        splitFaces.computeIfAbsent(renderType, CompressedList::new).add(bakedFace);
    }

    public SkinUsedCounter usedCounter() {
        return usedCounter;
    }

    public ColorDescriptor colorInfo() {
        return colorInfo;
    }

    public OpenVoxelShape shape() {
        return shape;
    }

    public static class CompressedList<T> {

        private final IRenderType renderType;
        private final ArrayList<T> values = new ArrayList<>();
        private final ArrayList<Pair<ITransform, List<T>>> transformedValues = new ArrayList<>();

        public CompressedList(IRenderType renderType) {
            this.renderType = renderType;
        }

        public void add(T face) {
            values.add(face);
        }

        public void addAll(ITransform transform, CompressedList<T> compressedList) {
            transformedValues.add(Pair.of(transform, compressedList.values));
            for (var transformedValue : compressedList.transformedValues) {
                var combinedTransform = new SkinPartTransform();
                combinedTransform.addChild(transform);
                combinedTransform.addChild(transformedValue.getKey());
                transformedValues.add(Pair.of(combinedTransform, transformedValue.getValue()));
            }
        }

        public void sort(Comparator<? super T> comparator) {
            values.sort(comparator);
        }

        public void forEach(BiConsumer<ITransform, List<T>> consumer) {
            consumer.accept(OpenTransform3f.IDENTITY, values);
            for (var transformedValue : transformedValues) {
                consumer.accept(transformedValue.getLeft(), transformedValue.getValue());
            }
        }

        public int size() {
            int total = values.size();
            for (var transformedValue : transformedValues) {
                total += transformedValue.getValue().size();
            }
            return total;
        }

        public IRenderType renderType() {
            return renderType;
        }

        public CompressedList<T> copy() {
            var list = new CompressedList<T>(renderType);
            list.values.addAll(values);
            list.transformedValues.addAll(transformedValues);
            return list;
        }
    }

    public static class QuadsList<T> {

        private final ArrayList<Triple<T, ITransform, BakedGeometryQuads>> quads = new ArrayList<>();

        public void add(T partType, ITransform partTransform, BakedGeometryQuads quad) {
            quads.add(Triple.of(partType, partTransform, quad));
        }

        public void forEach(QuadsConsumer<T> consumer) {
            quads.forEach(pair -> consumer.accept(pair.getLeft(), pair.getMiddle(), pair.getRight()));
        }
    }

    public interface QuadsConsumer<T> {
        void accept(T key, ITransform partTransform, BakedGeometryQuads quad);
    }
}
