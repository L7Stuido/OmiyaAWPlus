"""Build beta10 glass-reflection variants of the two supported Iris packs."""
import argparse
import hashlib
from pathlib import Path
import shutil
from zipfile import ZipFile

# Use the installed packs' sky atlases. Store the reflected ray, eye depth and
# Fresnel weight until the background (including the sky) has finished shading.
WRITE_GLASS = """
    awWindowLayer = vec4(0.0);
    awFilter = vec4(1.0);
    if ((aw_MatrixFlags & 65536) != 0 && albedo.a > 0.0 && albedo.a < 0.999) {
        vec3 incident = normalize(AW_INCIDENT);
        vec3 n = normalize(AW_NORMAL);
        vec3 ray = normalize(AW_REFLECT);
        vec2 oct = ray.xy / (abs(ray.x) + abs(ray.y) + abs(ray.z));
        if (ray.z < 0.0) oct = (1.0 - abs(oct.yx)) * mix(vec2(-1.0), vec2(1.0), greaterThanEqual(oct, vec2(0.0)));
        float f = 0.04 + 0.96 * pow(1.0 - clamp(abs(dot(incident, n)), 0.0, 1.0), 5.0);
        float weight = f * smoothstep(0.3, 0.8, AW_SKYLIGHT) * smoothstep(0.55, 0.95, specularTex.r)
                       * (1.0 - step(0.9, specularTex.g));
        awWindowLayer = vec4(oct, AW_DEPTH, weight);
        if ((aw_MatrixFlags & 131072) != 0) awFilter.rgb = mix(vec3(1.0), albedo.rgb, albedo.a);
    }
"""
READ_GLASS = """
    vec4 pane = texelFetch(AW_BUFFER, AW_TEXEL, 0);
    if (pane.z > 0.0 && pane.z <= AW_SCENE_DEPTH + max(0.03, 0.002 * pane.z)) {
        vec3 ray = vec3(pane.xy, 1.0 - abs(pane.x) - abs(pane.y));
        ray.xy -= sign(ray.xy) * max(-ray.z, 0.0);
        ray = normalize(ray);
        AW_SKY_SAMPLE
        AW_COLOR *= texelFetch(awWindowFilter, AW_TEXEL, 0).rgb;
        AW_COLOR = mix(AW_COLOR, skyReflection, pane.w);
    }
"""


def replace_once(source, old, new):
    if source.count(old) != 1:
        raise ValueError(f"Unexpected shader source around {old!r}")
    return source.replace(old, new)


def expand(template, **values):
    for key, value in values.items():
        template = template.replace("AW_" + key, value)
    return template


def itt(files):
    base = "shaders/"
    def read(path):
        return files[base + path]
    frag = read("Lib/Programs/Gbuffers/Entities_FS.glsl")
    frag = replace_once(frag, "/* DRAWBUFFERS:035 */", """/* RENDERTARGETS: 0,3,5,9,10 */
layout(location = 3) out vec4 awWindowLayer;
layout(location = 4) out vec4 awFilter;
uniform int aw_MatrixFlags = 0;""")
    # Handle the beta10 alpha path here so its preprocessor does not declare
    # the same uniform again. Opaque and vanilla block entities keep alpha 1.
    frag = replace_once(frag, "gbufferOutput0 = vec4(albedo.rgb, 1.0);",
                        "gbufferOutput0 = vec4(albedo.rgb, (aw_MatrixFlags & 65536) != 0 ? albedo.a : 1.0);")
    write = expand(WRITE_GLASS, INCIDENT="viewPos", NORMAL="viewNormal",
                   REFLECT="mat3(gbufferModelViewInverse) * reflect(incident, n)",
                   SKYLIGHT="blockLight.y", DEPTH="-viewPos.z")
    frag = replace_once(frag, "//hardcoded texture", write + "\n//hardcoded texture")
    file = "Lib/Programs/Gbuffers/AW_Block_FS.glsl"
    files[base + file] = frag
    wrapper = "gbuffers_block.fsh"
    files[base + wrapper] = replace_once(read(wrapper), "Entities_FS.glsl", "AW_Block_FS.glsl")
    comp = read("composite5.fsh")
    comp = replace_once(comp, "uniform sampler2D shadowtex0;", """uniform sampler2D shadowtex0;
uniform sampler2D colortex9;
uniform sampler2D colortex10;
#define awWindowFilter colortex10
/* Iris scans the pack format directives in this comment.
const bool colortex10Clear = true;
const vec4 colortex10ClearColor = vec4(1.0, 1.0, 1.0, 1.0);
const int colortex9Format = RGBA16F;
const bool colortex9Clear = true;
const vec4 colortex9ClearColor = vec4(0.0, 0.0, 0.0, 0.0);
*/""")
    apply = expand(READ_GLASS, BUFFER="colortex9", TEXEL="texelCoord", SCENE_DEPTH="(-viewPos.z)",
                   COLOR="color", SKY_SAMPLE="""float tile = min(SKY_IMAGE_RESOLUTION, floor(min(screenSize.x / 3.3, screenSize.y * 0.45)));
        vec3 skyReflection = CurveToLinear(textureLod(colortex2, ProjectSky(ray, tile), 0.0).rgb);""")
    files[base + "composite5.fsh"] = replace_once(comp, "\n\tcolor *= MAIN_OUTPUT_FACTOR;", apply + "\n\tcolor *= MAIN_OUTPUT_FACTOR;")


def revelation(files):
    base = "Revelation-dev/shaders/"
    path = base + "program/gbuffers/Block.frag"
    frag = files[path]
    # Keep the pack's optional parallax attachment in the correct position.
    frag = replace_once(frag, "/* RENDERTARGETS: 6,7,8 */", "/* RENDERTARGETS: 6,7,8,5,15 */")
    frag = replace_once(frag, "/* RENDERTARGETS: 6,7,8,12 */", "/* RENDERTARGETS: 6,7,8,12,5,15 */")
    marker = "layout(location = 3) out float parallaxOffsetOut;"
    frag = replace_once(frag, marker, marker + """
layout(location = 4) out vec4 awWindowLayer;
layout(location = 5) out vec4 awFilter;
#else
layout(location = 3) out vec4 awWindowLayer;
layout(location = 4) out vec4 awFilter;""")
    frag = replace_once(frag, "void main()", "uniform int aw_MatrixFlags = 0;\nvoid main()")
    write = expand(WRITE_GLASS, INCIDENT="worldPos - gbufferModelViewInverse[3].xyz", NORMAL="normal",
                   REFLECT="reflect(incident, n)", SKYLIGHT="lightmap.y",
                   DEPTH="length(worldPos - gbufferModelViewInverse[3].xyz)")
    files[path] = replace_once(frag, "albedoOut = albedo;", write + "\n\talbedoOut = albedo;")
    path = base + "config.glsl"
    s = files[path]
    import re
    s, count = re.subn(r'//\s*const int\s+colortex5Format\s*= ;', 'const int colortex5Format = RGBA16F;', s)
    assert count == 1
    s, count = re.subn(r'const bool\s+colortex5Clear\s*= false;', 'const bool colortex5Clear = true;\n    const vec4 colortex5ClearColor = vec4(0.0, 0.0, 0.0, 0.0);', s)
    assert count == 1
    s, count = re.subn(r'const bool\s+colortex15Clear\s*= false;', 'const bool colortex15Clear = true;\n    const vec4 colortex15ClearColor = vec4(1.0, 1.0, 1.0, 1.0);', s)
    assert count == 1
    files[path] = s
    path = base + "program/IntegrateScene.frag"
    apply = expand(READ_GLASS, BUFFER="colortex5", TEXEL="texelPos", SCENE_DEPTH="viewDist",
                   COLOR="sceneColor", SKY_SAMPLE="vec3 skyReflection = textureBicubic(skyEnvMapTex, ProjectCubemap(ray, 96.0)).rgb;")
    files[path] = replace_once(files[path], "// Initialize", apply.replace("awWindowFilter", "colortex15") + "\n\t// Initialize")


PACKS = {
    "iterationT+3.2.0.zip": ("c0735d5f1de0edca2b1c155dae1c650ddb8d2d04a3ebdd3d2ff74dd7a19db116", itt),
    "Revelation-dev.zip": ("e904b1ec6ec3dd8c5b4490ada9289183be956362a795c37dbaa8add223cef9c6", revelation),
}


def build(src, dest):
    digest, patch = PACKS[src.name]
    if hashlib.sha256(src.read_bytes()).hexdigest() != digest:
        raise ValueError(f"Shader pack revision differs: {src}")
    dest.mkdir(parents=True, exist_ok=True)
    target = dest / (src.stem + "-AW-cabin.zip")
    with ZipFile(src) as original:
        files = {n: original.read(n).decode("utf-8").replace("\r\n", "\n") for n in original.namelist()
                 if n.endswith(("/Block.frag", "/config.glsl", "/IntegrateScene.frag", "/gbuffers_block.fsh",
                                "/shaders.properties", "/Entities_FS.glsl", "/composite5.fsh"))}
        before = files.copy()
        patch(files)
        prop = next(n for n in files if n.endswith("/shaders.properties"))
        slot = 10 if patch is itt else 15
        files[prop] += f"\nblend.gbuffers_block.colortex{slot} = ZERO SRC_COLOR ZERO ONE\n"
        with ZipFile(target, "w") as out:
            for entry in original.infolist():
                name = entry.filename
                data = files[name].encode() if files.get(name) != before.get(name) else original.read(entry)
                out.writestr(entry, data)
            for name in files.keys() - before.keys():
                out.writestr(name, files[name].encode())
    options = Path(str(src) + ".txt")
    if options.exists():
        shutil.copyfile(options, str(target) + ".txt")
    return target


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("source", type=Path)
    parser.add_argument("output_dir", type=Path)
    args = parser.parse_args()
    print(build(args.source, args.output_dir))
