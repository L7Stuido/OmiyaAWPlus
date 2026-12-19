package moe.plushie.armourers_workshop.core.client.shader;

import moe.plushie.armourers_workshop.core.utils.Collections;
import moe.plushie.armourers_workshop.init.ModConfig;
import moe.plushie.armourers_workshop.init.ModLog;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Map;

public class ShaderPreprocessor {

    public static final int GLAZING = 0x20000;
    public static final int TRANSLUCENT_BLOCK_MODEL = 0x10000;

    private static final Map<String, SourceBuilder> BUILDERS = Collections.immutableMap(it -> {
        it.put("optifine", builder -> {
            builder.attribute("aw_UV0", "vec2", "vaUV0", "mat4", "aw_TextureMatrix", "vec2($2 * vec4($1, 1, 1))");
            builder.attribute("aw_UV1", "ivec2", "vaUV1", "mat4", "aw_OverlayTextureMatrix", "ivec2($2 * vec4($1, 1, 1))");
            builder.attribute("aw_UV2", "ivec2", "vaUV2", "mat4", "aw_LightmapTextureMatrix", "ivec2($2 * vec4($1, 1, 1))");
            builder.attribute("aw_Color", "vec4", "vaColor", "vec4", "aw_ColorModulator", "($2 * $1)");
            builder.attribute("aw_Normal", "vec3", "vaNormal", "mat3", "aw_NormalMatrix", "($2 * $1)");
            builder.attribute("aw_Position", "vec3", "vaPosition", "mat4", "aw_ModelViewMatrix", "vec3($2 * vec4($1, 1))");
            builder.tangent("at_tangent");
        });
        it.put("iris", builder -> {
            builder.attribute("aw_UV0", "vec2", "iris_UV0", "mat4", "aw_TextureMatrix", "vec2($2 * vec4($1, 1, 1))");
            builder.attribute("aw_UV1", "ivec2", "iris_UV1", "mat4", "aw_OverlayTextureMatrix", "ivec2($2 * vec4($1, 1, 1))");
            builder.attribute("aw_UV2", "ivec2", "iris_UV2", "mat4", "aw_LightmapTextureMatrix", "ivec2($2 * vec4($1, 1, 1))");
            builder.attribute("aw_Color", "vec4", "iris_Color", "vec4", "aw_ColorModulator", "($2 * $1)");
            builder.attribute("aw_Normal", "vec3", "iris_Normal", "mat3", "aw_NormalMatrix", "($2 * $1)");
            // Iris shader packs use this input as a vec3, including direct uses
            // and vec4(iris_Position, 1.0f). Preserve that interface. Object poses
            // are affine; the shader pack remains responsible for projection.
            builder.attribute("aw_Position", "vec3", "iris_Position", "mat4", "aw_ModelViewMatrix", "vec3($2 * vec4($1, 1))");
            builder.tangent("at_tangent");
        });
        it.put("canvas", builder -> {
            //builder.attribute("aw_UV0", "vec2", "iris_UV0", "mat4", "aw_TextureMatrix", "vec2($2 * vec4($1, 1, 1))");
            //builder.attribute("aw_UV1", "ivec2", "iris_UV1", "mat4", "aw_OverlayTextureMatrix", "ivec2($2 * vec4($1, 1, 1))");
            //builder.attribute("aw_UV2", "ivec2", "iris_UV2", "mat4", "aw_LightmapTextureMatrix", "ivec2($2 * vec4($1, 1, 1))");
            //builder.attribute("aw_Color", "vec4", "iris_Color", "vec4", "aw_ColorModulator", "($2 * $1)");
            //builder.attribute("aw_Normal", "vec3", "iris_Normal", "mat3", "aw_NormalMatrix", "($2 * $1)");
            //builder.attribute("aw_Position", "vec3", "iris_Position", "mat4", "aw_ModelViewMatrix", "vec3($2 * vec4($1, 1))");
        });
        it.put("vanilla", builder -> {
            builder.attribute("aw_UV0", "vec2", "UV0", "mat4", "aw_TextureMatrix", "vec2($2 * vec4($1, 1, 1))");
            builder.attribute("aw_UV1", "ivec2", "UV1", "mat4", "aw_OverlayTextureMatrix", "ivec2($2 * vec4($1, 1, 1))");
            builder.attribute("aw_UV2", "ivec2", "UV2", "mat4", "aw_LightmapTextureMatrix", "ivec2($2 * vec4($1, 1, 1))");
            builder.attribute("aw_Color", "vec4", "Color", "vec4", "aw_ColorModulator", "($2 * $1)");
            builder.attribute("aw_Normal", "vec3", "Normal", "mat3", "aw_NormalMatrix", "($2 * $1)");
            builder.position("Position");
        });
    });

    private final String name;
    private final int version;

    public ShaderPreprocessor(String name, int version) {
        this.name = name;
        this.version = version;
    }

    public String process(String source) {
        // iterationT 3.2 also uses its opaque block-entity fragment program for glass.
        // Preserve the sampled alpha only during our translucent placed-model draws.
        String opaqueOutput = "gbufferOutput0 = vec4(albedo.rgb, 1.0f);";
        if ("iris".equals(name) && source.contains(opaqueOutput)
                && source.contains("vec4 albedo = vec4(albedoTex.rgb * color.rgb, albedoTex.a);")
                && source.contains("void main() {")) {
            return source.replace("void main() {", "uniform int aw_MatrixFlags = 0;\nvoid main() {")
                    .replace(opaqueOutput, "gbufferOutput0 = vec4(albedo.rgb, (aw_MatrixFlags & "
                            + TRANSLUCENT_BLOCK_MODEL + ") != 0 ? albedo.a : 1.0);");
        }
        var sourceBuilder = BUILDERS.get(name);
        if (sourceBuilder != null) {
            return sourceBuilder.build(new Builder(name, source));
        }
        return source;
    }

    public String name() {
        return name;
    }

    public static class Builder {

        private String source;
        private final String name;
        private boolean homogeneousPosition;

        private final ArrayList<String> variables = new ArrayList<>();
        private final ArrayList<String> scripts = new ArrayList<>();

        private final ArrayList<String> initializer1 = new ArrayList<>();
        private final ArrayList<String> initializer2 = new ArrayList<>();

        public Builder(String name, String source) {
            this.name = name;
            this.source = source;
        }

        public Builder uniform(String name, String varType, String var, String matrixType, String matrixVar, String expr) {
            source = register("uniform", name, source, varType, var, matrixType, matrixVar, expr);
            return this;
        }

        public Builder attribute(String name, String varType, String var, String matrixType, String matrixVar, String expr) {
            source = register("in", name, source, varType, var, matrixType, matrixVar, expr);
            return this;
        }

        public Builder position(String var) {
            String[] texts = {
                    "(in\\s+vec3\\s+)(\\b${var}\\b)(.*?;)", "$1__aw_${var}_aw__$3",
                    "\\b${var}\\b", "aw_Position",
                    "(in\\s+vec3\\s+)(\\b__aw_${var}_aw__)\\b(.*?;)", "uniform mat4 aw_ModelViewMatrix;\nvec4 aw_Position;\n$1${var}$3",
            };
            String[] regexes = new String[texts.length];
            for (int i = 0; i < texts.length; ++i) {
                regexes[i] = texts[i].replace("${var}", var);
            }
            for (int i = 0; i < regexes.length / 2; ++i) {
                var newValue = source.replaceAll(regexes[i * 2], regexes[i * 2 + 1]);
                if (i == 0 && newValue.equals(source)) {
                    return this;
                }
                source = newValue;
            }
            variables.add("aw_Position");
            variables.add("aw_ModelViewMatrix");
            initializer1.add("aw_Position = vec4(" + var + ", 1.0)");
            initializer2.add("aw_Position = aw_ModelViewMatrix * vec4(" + var + ", 1.0)");
            homogeneousPosition = true;
            return this;
        }

        public Builder tangent(String var) {
            // Tangents follow the object's linear transform, normals its inverse
            // transpose. Reflections reverse the tangent frame's handedness.
            return attribute("aw_Tangent", "vec4", var, "mat4", "aw_ModelViewMatrix",
                    "vec4(normalize(mat3($2) * $1.xyz), $1.w * sign(determinant(mat3($2))))");
        }

        private String register(String category, String name, String source, String varType, String var, String matrixType, String matrix, String expr) {
            // compile regular expressions.
            String[] texts = {
                    "(${category}\\s+${varType}\\s+)(\\b${var}\\b)(.*?;)", "$1__aw_${var}_aw__$3",
                    "\\b${var}\\b", "${name}",
                    "(${category}\\s+${varType}\\s+)(\\b__aw_${var}_aw__)\\b(.*?;)",
                    (variables.contains(matrix) ? "" : "uniform ${matrixType} ${matrix};\n") + "${varType} ${name};\n$1${var}$3",
            };
            String[] regexes = new String[texts.length];
            for (int i = 0; i < texts.length; ++i) {
                var tmp = texts[i];
                tmp = tmp.replace("${category}", category);
                tmp = tmp.replace("${name}", name);
                tmp = tmp.replace("${varType}", varType);
                tmp = tmp.replace("${var}", var);
                tmp = tmp.replace("${matrixType}", matrixType);
                tmp = tmp.replace("${matrix}", matrix);
                regexes[i] = tmp;
            }
            // we need to replace all the content correctly.
            for (int i = 0; i < regexes.length / 2; ++i) {
                var newValue = source.replaceAll(regexes[i * 2], regexes[i * 2 + 1]);
                if (i == 0 && newValue.equals(source)) {
                    // sorry, we not found the input var.
                    return source;
                }
                source = newValue;
            }
            // the initializer must be relocation.
            variables.add(name);
            variables.add(matrix);
            if ("vec4".equals(varType) && "aw_Position".equals(name)) {
                initializer1.add(name + " = vec4(" + var + ", 1.0)");
            } else {
                initializer1.add(name + " = " + var);
            }
            initializer2.add(name + " = " + expr.replace("$1", var).replace("$2", matrix));
            return source;
        }

        public String build() {
            // when not any changes, ignore.
            if (initializer1.isEmpty()) {
                return source;
            }
            // NOTE: we can't support "type x = y;" in the global;
            var builder = new SourceBuffer();
            builder.append("#ifdef GL_ES\n");
            builder.append("uniform int aw_MatrixFlags;\n");
            builder.append("#else\n");
            builder.append("uniform int aw_MatrixFlags = 0;\n");
            builder.append("#endif\n");
            builder.append("\n");
            builder.append("void aw_main_pre() {\n");
            builder.append("  if ((aw_MatrixFlags & 0x01) != 0) {\n");
            builder.append("    ", initializer2, ";\n");
            if (source.contains("omiyaClimate") && variables.contains("aw_UV2") && source.contains("iris_UV2")) {
                builder.append("    aw_UV2 |= (iris_UV2 & ivec2(0x7f00));\n");
                // REV can bypass native block light. Reuse its logarithmic lens radiance
                // without changing the UVs used for snow, dust or sky lighting.
                if (source.contains("omiyaLensCode") && source.contains("materialID")) {
                    source = source.replaceFirst("(uint\\s+omiyaLensCode\\s*=[^;]+;)", """
                            $1
                            if ((aw_MatrixFlags & 0x100001) == 0x100001) {
                                int cabin = iris_UV2.x & 255;
                                if (cabin > 0 && cabin < 240) {
                                    float fraction = float(cabin) / 239.0;
                                    float radiance = 6.0 * fraction * fraction;
                                    materialID = 61000u + uint(round(log2(1.0 + radiance) * (255.0 / log2(1201.0))));
                                }
                            }
                            """);
                }
            }
            builder.append("    ", scripts, "\n");
            builder.append("  } else {\n");
            builder.append("    ", initializer1, ";\n");
            builder.append("  }\n");
            builder.append("}\n");
            return source.replaceAll("(void\\s+main\\s*\\(\\)\\s*\\{)(\\s*)", builder.build() + "\n$1$2aw_main_pre();$2$2");
        }

        @Override
        public String toString() {
            return build();
        }
    }

    public static class SourceBuffer {

        private final StringBuffer buffer = new StringBuffer();

        public void append(String value) {
            buffer.append(value);
        }

        public void append(String prefix, Collection<String> children, String suffix) {
            for (var content : children) {
                buffer.append(prefix);
                buffer.append(content);
                buffer.append(suffix);
            }
        }

        public String build() {
            return buffer.toString();
        }
    }

    public interface SourceBuilder {

        void setup(Builder builder);

        default String build(Builder builder) {
            setup(builder);
            // if normal exists, we need normalize it when flags is 0x2(non-uniform scaled) enabled.
            if (builder.variables.contains("aw_Normal")) {
                builder.scripts.add("if ((aw_MatrixFlags & 0x02) != 0) {");
                builder.scripts.add("  aw_Normal = normalize(aw_Normal);");
                builder.scripts.add("}");
            }
            var source = builder.build();
            if (builder.homogeneousPosition) {
                source = source.replaceAll("vec4\\s*\\(\\s*aw_Position\\s*,\\s*1(?:\\.0)?\\s*\\)", "aw_Position");
                source = source.replace("fog_distance(aw_Position,", "fog_distance(aw_Position.xyz,");
            }
            if (ModConfig.Client.enableShaderDebug) {
                ModLog.info("process {} shader:\n{}", builder.name, source);
            }
            return source;
        }
    }
}
