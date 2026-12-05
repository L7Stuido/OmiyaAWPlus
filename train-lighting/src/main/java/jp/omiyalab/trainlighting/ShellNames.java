package jp.omiyalab.trainlighting;

import java.util.List;
import moe.plushie.armourers_workshop.core.skin.Skin;
import moe.plushie.armourers_workshop.core.skin.part.SkinPart;

public final class ShellNames {
    private static final String KEY = "omiyaShell";
    public static boolean matches(String name) { return name != null && name.contains("车壳"); }
    static boolean applies(SkinPart part) {
        return matches(part.name()) || part.properties().containsKey(KEY) || legacyEf63Assembly(part);
    }

    // These older skins have no saved model name. Cab and machinery halves retain
    // distinct authored subtrees. Door-only exports retain several empty placeholders.
    private static boolean legacyEf63Assembly(SkinPart root) {
        if (root.children().size()<3 || child(root,"预览")==null || child(root,"铭牌")==null) return false;
        for (var part : root.children()) {
            if (part.geometries().isEmpty() || part.name()==null) continue;
            boolean matches=switch (part.name()) {
                case "驾驶台（横）3" -> child(root,"横川连接")!=null && hasGeometry(part,"玻璃3");
                case "驾驶台（轻）4" -> child(root,"轻连接")!=null && hasGeometry(part,"玻璃2");
                case "车体1" -> hasGeometry(part,"小窗") && hasGeometry(part,"风缸");
                case "车体3" -> hasGeometry(part,"小窗2") && hasGeometry(part,"风缸2");
                default -> false;
            };
            if (matches) return true;
        }
        return false;
    }

    private static SkinPart child(SkinPart parent,String name) {
        for (var part : parent.children()) if (name.equals(part.name())) return part;
        return null;
    }

    private static boolean hasGeometry(SkinPart parent,String name) {
        var part=child(parent,name);
        return part!=null && !part.geometries().isEmpty();
    }
    public static void mark(SkinPart part) {
        var properties = part.properties().copy();
        properties.put(KEY, "车壳");
        part.setProperties(properties);
    }
    public static List<SkinPart> embeddedParts(Skin skin) {
        return skin.parts().stream().map(part -> {
            var copy = new SkinPart.Builder(part.type()).name(part.name()).transform(part.transform())
                    .properties(part.properties()).geometries(part.geometries()).children(part.children())
                    .markers(part.markers()).blobs(part.blobs()).build();
            mark(copy);
            return copy;
        }).toList();
    }
}
