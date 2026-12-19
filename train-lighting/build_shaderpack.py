"""Build the train lighting pack from Revelation, an AW-cabin pack, or a Revelation train pack."""
import argparse
import re
from pathlib import Path
from zipfile import ZipFile
import shutil
import gzip
import runpy
from contextlib import contextmanager
from tempfile import TemporaryDirectory
from zipfile import ZipInfo, ZIP_DEFLATED


ROOT = 'Revelation-dev/shaders/'
SHADERS = Path(__file__).parent / 'shaders'
LEGACY_RECEIVER = 'uniform usampler2D omiyaReceiverTex;'
RECEIVER = 'layout(rg32ui) readonly uniform uimage2D omiyaReceiverImg;'
COMPOSITE_INPUTS = (('colortex3', 'colorimg3', 2), ('colortex5', 'colorimg5', 1),
                    ('colortex15', 'colorimg15', 1))
DEPTH = '#define AW_DEPTH_AT(uv) loadDepth1(uvToTexelScaled(uv))'
CONTACT_DEPTH = '''#ifdef SHOULD_APPLY_JITTER
#define AW_CONTACT_UV(uv) ((uv) + 0.5 * taaJitter)
#endif'''
OWNER_READER = '''#ifdef OMIYA_INDEPENDENT_BODIES
layout(r32ui) readonly uniform uimage2D omiyaOwnerImg;
#define AW_CONTACT_OWNER(uv) int(imageLoad(omiyaOwnerImg,uvToTexelScaled(uv)).x)
#endif'''
OWNER_WRITER = '''#ifdef OMIYA_INDEPENDENT_BODIES
layout(r32ui) writeonly uniform uimage2D omiyaOwnerImg;
#endif'''
HULL_START = '// Matrices map camera-relative world coordinates'
RECEIVER_IMAGE = 'layout(rg32ui) writeonly uniform uimage2D omiyaReceiverImg;'
OLD_STORE = 'imageStore(omiyaReceiverImg, texelPos, uvec4(packUnorm4x8(loadAlbedo(texelPos)), packSnorm2x16(loadNormalPack(texelPos).xy), 0u, 0u));'
STORE = '''uint opaqueMaterial = materialID == 0u ? 0u : packUnorm4x8(vec4(loadAlbedo(texelPos).rgb,1.0));
    imageStore(omiyaReceiverImg, texelPos, uvec4(opaqueMaterial, packSnorm2x16(loadNormalPack(texelPos).xy), 0u, 0u));'''
OLD_RECEIVE = '''uvec2 surface = imageLoad(omiyaReceiverImg,refractedTexel).rg;
    vec4 opaqueMaterial = unpackUnorm4x8(surface.x);
    vec3 illumination = vec3(0);
    vec3 opaqueView;
    if (opaqueMaterial.a > 0. && omiyaOpaqueView(refractedTexel,opaqueView)) {
        vec3 receiver = (gbufferModelViewInverse * vec4(opaqueView,1.)).xyz;
        vec3 face = OctDecodeSnorm(unpackSnorm2x16(surface.y));
        illumination = omiyaLighting(receiver,face,sRGBToLinear(opaqueMaterial.rgb));
    }
    '''
PREVIOUS_RECEIVE = '''vec3 illumination = vec3(0);
    if (omiyaLightCount>0 || omiyaCabinCount>0) {
        uvec2 surface = imageLoad(omiyaReceiverImg,refractedTexel).rg;
        vec4 opaqueMaterial = unpackUnorm4x8(surface.x);
        vec3 opaqueView;
        if (opaqueMaterial.a > 0. && omiyaOpaqueView(refractedTexel,opaqueView)) {
            vec3 receiver = (gbufferModelViewInverse * vec4(opaqueView,1.)).xyz;
            vec3 face = OctDecodeSnorm(unpackSnorm2x16(surface.y));
            illumination = omiyaLighting(receiver,face,sRGBToLinear(opaqueMaterial.rgb));
        }
    }
    '''
RECEIVE = PREVIOUS_RECEIVE.replace('            illumination = omiyaLighting', '''#ifdef OMIYA_INDEPENDENT_BODIES
            omiyaReceiverOwnerId=int(imageLoad(omiyaOwnerImg,refractedTexel).x);
#endif
            illumination = omiyaLighting''')
PRE_PROJECTION_RECEIVE = RECEIVE
RECEIVE = RECEIVE.replace('illumination = omiyaLighting(receiver,face,sRGBToLinear(opaqueMaterial.rgb));',
                          '''bool groundOnly = opaqueMaterial.a < .75;
            illumination = omiyaLighting(receiver,face,sRGBToLinear(opaqueMaterial.rgb),groundOnly);''')
ADD_LIGHT = 'sceneColor += (illumination * sRGB_2_Rec2020) * cabinTransmission;'
MOVING_COLOR = '''{
        // Reject stale history, then align the current, jittered image to this output pixel.
        vec2 samplePos = (screenCoord + 0.5 * taaJitter) * originViewSize - 0.5;
        ivec2 base = ivec2(floor(samplePos));
        ivec2 last = ivec2(originViewSize) - 1;
        ivec2 lo = clamp(base, ivec2(0), last);
        ivec2 hi = clamp(base + 1, ivec2(0), last);
        vec2 f = fract(samplePos);
        vec3 top = mix(loadInput(lo), loadInput(ivec2(hi.x,lo.y)), f.x);
        vec3 bottom = mix(loadInput(ivec2(lo.x,hi.y)), loadInput(hi), f.x);
        return vec4(YCoCgToRGB(mix(top, bottom, f.y)), 1.0);
    }'''
SUN = ('float hullTransmission = omiyaSunTransmission(omiyaGrid0,omiyaShell0,worldPos,geoNormal,shadowDirWorld)\n'
       '                                   * omiyaSunTransmission(omiyaGrid1,omiyaShell1,worldPos,geoNormal,shadowDirWorld);')
SUN_CLAMP = 'shadow = min(shadow, vec3(hullTransmission));'
DOOR_HISTORY = '''uniform mat4 omiyaChangedDoorLights;
bool omiyaDoorLightChanged(vec3 p) {
    for (int i=0;i<4;i++) {
        vec4 sphere=omiyaChangedDoorLights[i];
        if (sphere.w<=0.) break;
        vec3 d=p-sphere.xyz;
        if (dot(d,d)<=sphere.w*sphere.w) return true;
    }
    return false;
}
'''
SUN_DOOR = '''// Omiya animated door sunlight
            if (omiyaSunDoorCount>0 && omiyaVehicleReceiver && any(greaterThan(shadow,vec3(0.)))) {
                vec3 start=worldPos+geoNormal*.003;
                vec3 ray=shadowDirWorld*256.;
                if (omiyaDoorBounds(start,ray,omiyaSunDoorMin,omiyaSunDoorMax)) {
#ifdef OMIYA_INDEPENDENT_BODIES
                    omiyaPathOwnerId=omiyaReceiverOwnerId;
#endif
                    shadow=min(shadow,vec3(omiyaDoorTransmission(start,start+ray)));
                }
            }'''
HULL_SHADOW = '''// Omiya sun occlusion begin
            if (omiyaVehicleReceiver && any(greaterThan(shadow, vec3(0.)))) {
                float hullTransmission = 1.;
#ifdef OMIYA_INDEPENDENT_BODIES
                if (omiyaReceiverOwnerId==0 || omiyaShellOwner0==0 || omiyaShellOwner0==omiyaReceiverOwnerId)
#endif
                    hullTransmission = omiyaSunTransmission(omiyaGrid0,omiyaShell0,worldPos,geoNormal,shadowDirWorld);
                if (hullTransmission>0.
#ifdef OMIYA_INDEPENDENT_BODIES
                    && (omiyaReceiverOwnerId==0 || omiyaShellOwner1==0 || omiyaShellOwner1==omiyaReceiverOwnerId)
#endif
                ) hullTransmission *= omiyaSunTransmission(omiyaGrid1,omiyaShell1,worldPos,geoNormal,shadowDirWorld);
                shadow = min(shadow, vec3(hullTransmission));
            }
            // Omiya sun occlusion end'''
DYNAMIC_UNIFORMS = ('uniform sampler2D omiyaLights;', 'uniform int omiyaLightCount;',
                    'uniform sampler3D omiyaCabinFields;', 'uniform sampler2D omiyaCabinTable;',
                    'uniform int omiyaCabinCount;')
LEGACY_LIGHTS = re.compile(r'\bomiya(?:Lamp|Color|Beam|Field)\d+\b')


def change(s, old, new):
    if s.count(old) != 1:
        raise ValueError(old)
    return s.replace(old, new)


def change_if_present(s, old, new):
    count = s.count(old)
    if count == 0:
        return s
    if count != 1:
        raise ValueError(old)
    return s.replace(old, new)


WORLD_OPTION = 'OMIYA_WORLD_LIGHTING'
INDEPENDENT_OPTION = 'OMIYA_INDEPENDENT_BODIES'
DISTANCE_QUALITY_SCREEN = 'OMIYA_DISTANCE_QUALITY'
DISTANCE_QUALITY_OPTIONS = (
    ('OMIYA_AREA_2SAMPLE_DISTANCE', 64, 'Area light 2-sample distance (blocks)', '面积灯降至 2 点采样距离（格）',
     'Use two emitter samples beyond this camera-to-surface distance in blocks. Set to 0 to keep four samples.',
     '超过此相机与受光面的距离（格）后使用 2 个发光采样点。设为 0 可保持 4 点采样。'),
    ('OMIYA_AREA_1SAMPLE_DISTANCE', 128, 'Area light 1-sample distance (blocks)', '面积灯降至 1 点采样距离（格）',
     'Use one emitter sample beyond this camera-to-surface distance in blocks. Set to 0 to keep at least two samples.',
     '超过此相机与受光面的距离（格）后使用 1 个发光采样点。设为 0 可保持至少 2 点采样。'),
    ('OMIYA_MAP_32_DISTANCE', 64, 'Shadow map 32-cell distance (blocks)', '阴影方向图降至 32 格距离（格）',
     'Use one lookup per 32-cell angular region beyond this distance in blocks. Set to 0 to keep full filtering.',
     '超过此距离（格）后每个 32 格角度区域只查询一次。设为 0 可保持完整角度滤波。'),
    ('OMIYA_MAP_16_DISTANCE', 128, 'Shadow map 16-cell distance (blocks)', '阴影方向图降至 16 格距离（格）',
     'Use one lookup per 16-cell angular region beyond this distance in blocks. Set to 0 to keep 32-cell detail.',
     '超过此距离（格）后每个 16 格角度区域只查询一次。设为 0 可保持至少 32 格细节。'),
    ('OMIYA_SHELL_16_DISTANCE', 64, 'Shell empty-space 16-cell distance (blocks)', '车壳 16 格空区跳过距离（格）',
     'Allow conservative 16-cell empty-brick skips beyond this distance in blocks. Set to 0 to keep 8-cell skips.',
     '超过此距离（格）后允许保守跳过 16 格空区。设为 0 可保持 8 格空区跳过。'),
    ('OMIYA_SHELL_32_DISTANCE', 128, 'Shell empty-space 32-cell distance (blocks)', '车壳 32 格空区跳过距离（格）',
     'Allow conservative 32-cell empty-brick skips beyond this distance in blocks. Set to 0 to keep 16-cell skips.',
     '超过此距离（格）后允许保守跳过 32 格空区。设为 0 可保持至多 16 格空区跳过。'),
)
DISTANCE_QUALITY_STEPS = '[0 32 48 64 80 96 128 160 192 256 320]'
BODY_PASSES = tuple('program/gbuffers/' + name + '.frag' for name in ('Block', 'Terrain', 'Entities', 'Water'))
BODY_DATA = ('program/CombineLighting.frag', 'program/IntegrateScene.frag',
             'program/Translucent.comp', 'program/post/TemporalAA.frag', 'program/diffuse/Accumulate.frag')
MODE_FILES = ('settings.glsl', 'shaders.properties', 'lang/en_US.lang', 'lang/zh_CN.lang', 'config.glsl',
              'lib/utility/Load.glsl', 'program/voxy/Opaque.glsl', 'program/voxy/Translucent.glsl',
              'program/clouds/Render.comp', *BODY_PASSES, *BODY_DATA)


def independent_receivers(name, source):
    if name == 'config.glsl' and 'colortex7Format = RGBA32UI' not in source:
        # Revelation declares its Iris buffer formats inside a block comment.
        # Keep each alternative in a directive comment, with the condition outside.
        original, = re.findall(r'^\s*const int\s+colortex7Format\s*= RGBA16UI;', source, re.M)
        source = change(source, original, '''
*/
#ifdef OMIYA_INDEPENDENT_BODIES
/*
const int colortex7Format = RGBA32UI;
*/
#else
/*
const int colortex7Format = RGBA16UI;
*/
#endif
/*''')
    elif name == 'shaders.properties' and 'image.omiyaOwnerImg' not in source:
        source += ('\n#ifdef OMIYA_INDEPENDENT_BODIES\n'
                   'image.omiyaOwnerImg = omiyaOwnerTex RED_INTEGER R32UI UNSIGNED_INT false true 1.0 1.0\n#endif\n')
    elif name == 'lib/utility/Load.glsl' and '#define omiyaRawMaterial' not in source:
        original, = re.findall(r'^#define loadMaterialPack\(texel\)[^\n]+', source, re.M)
        source = change(source, original, '''#ifdef OMIYA_INDEPENDENT_BODIES
#define omiyaRawMaterial(texel) texelFetch(colortex7, texel, 0)
#define loadMaterialPack(texel) (omiyaRawMaterial(texel) & uvec4(65535u))
#else
''' + original + '\n#endif')
    elif name in BODY_PASSES and 'uint owner = uint(omiyaBodyDraw);' not in source:
        source = change(source, '#ifndef OMIYA_WORLD_LIGHTING\nuniform int omiyaBodyDraw;',
                        '#if !defined(OMIYA_WORLD_LIGHTING) || defined(OMIYA_INDEPENDENT_BODIES)\nuniform int omiyaBodyDraw;')
        end = source.rindex('}')
        source = source[:end] + '''#ifdef OMIYA_INDEPENDENT_BODIES
    uint owner = uint(omiyaBodyDraw);
    materialOut.xy = min(materialOut.xy, uvec2(65535u)) | (uvec2(owner,owner >> 16u) << 16u);
#endif
''' + source[end:]
    elif name == 'program/CombineLighting.frag' and OWNER_WRITER not in source:
        source = change(source, RECEIVER_IMAGE, RECEIVER_IMAGE + '\n' + OWNER_WRITER)
        source = change(source, 'uvec4 materialPack = loadMaterialPack(texelPos);', '''#ifdef OMIYA_INDEPENDENT_BODIES
    uvec4 rawMaterial = omiyaRawMaterial(texelPos);
    omiyaReceiverOwnerId = int((rawMaterial.x >> 16u) | (rawMaterial.y & 0xffff0000u));
    imageStore(omiyaOwnerImg,texelPos,uvec4(uint(omiyaReceiverOwnerId),0u,0u,0u));
    uvec4 materialPack = rawMaterial & uvec4(65535u);
#else
    uvec4 materialPack = loadMaterialPack(texelPos);
#endif''')
        source = change(source, 'bool omiyaVehicleReceiver = omiyaBodyMaterial(materialID);', '''#ifdef OMIYA_INDEPENDENT_BODIES
        bool omiyaVehicleReceiver = omiyaReceiverOwnerId!=0;
        #else
        bool omiyaVehicleReceiver = omiyaBodyMaterial(materialID);
        #endif''')
    elif name == 'program/clouds/Render.comp':
        source = change_if_present(source, 'equal(LL & LR & UL & UR,', 'equal(LL & LR & UL & UR & 65535u,')
    elif name.startswith('program/voxy/') and 'materialOut.y = min(' not in source:
        # Voxy passes are world geometry. Match the saturation of the original 16-bit target.
        source = re.sub(r'(^\s*materialOut.y = )([^;]+);', r'\1min(\2,65535u);', source, flags=re.M)
    return source


def seated_history(name, source):
    # The cab controls are separate panel entities, outside the historic shell material pass.
    if 'uniform int omiyaSeatView;' in source:
        return source
    marker = 'uniform mat4 omiyaChangedDoorLights;'
    source = change(source, marker, marker + '''
uniform int omiyaSeatView;
bool omiyaMovingDesk(vec3 viewPos) {
    vec3 move = cameraPosition - previousCameraPosition;
    return omiyaSeatView != 0 && dot(move,move) > 1e-8 && dot(viewPos,viewPos) < 6.25;
}''')
    if name.endswith('TemporalAA.frag'):
        # The desk travels with the eye. Keep angular reprojection and a short,
        # clipped history for subpixel marks without translating them down the track.
        source = change(source, 'if(\n#ifndef OMIYA_WORLD_LIGHTING', '''bool desk = omiyaMovingDesk(end-eye);
    if (desk) {
        vec3 prior = transMAD(gbufferPreviousModelView, end);
        if (prior.z >= -1e-4) return vec4(YCoCgToRGB(currData), 1.0);
        vec3 ndc = projMAD(gbufferPreviousProjection, prior) / -prior.z;
        motionVector = ndc.xy * 0.5 + 0.5 - screenCoord;
    } else if(
#ifndef OMIYA_WORLD_LIGHTING''')
        source = change(source, 'mix(TAA_MAX_ACCUM_FRAMES,1.,omiyaMotion)',
                        'desk ? 5. : mix(TAA_MAX_ACCUM_FRAMES,1.,omiyaMotion)')
        return change(source, 'motionVectorOut = motionVector;',
                      'motionVectorOut = omiyaMovingDesk(ScreenToViewPos(vec3(screenCoord, depth))) ? vec2(0.) : motionVector;')
    source = change(source, 'vec3 prevWorldPos = worldPos +',
                    'bool desk = omiyaMovingDesk(viewPos);\n    vec3 prevWorldPos = desk ? worldPos : worldPos +')
    source = change(source, 'bool movingHull=', 'bool movingHull=!desk && ')
    return change(source, 'mix(SSILVB_MAX_ACCUM_FRAMES,2.,omiyaMotion)',
                  'desk ? 5. : mix(SSILVB_MAX_ACCUM_FRAMES,2.,omiyaMotion)')


def stabilize_history(name, source):
    motion = (SHADERS / 'history_motion.glsl').read_text(encoding='utf8')
    if 'float omiyaHistoryMotion(' in source:
        require_once(source, motion)
        return source
    taa = name.endswith('TemporalAA.frag')
    pos = 'end' if taa else 'worldPos'
    start = source.index('bool omiyaIntersects(')
    end = source.index('}', source.index('bool omiyaReject(', start)) + 1
    source = source[:start] + DOOR_HISTORY + motion + source[end:]
    motion_call = f'float omiyaMotion = omiyaHistoryMotion(eye,{pos});\n    '
    test = 'if(\n#ifndef OMIYA_WORLD_LIGHTING' if taa else 'bool movingHull='
    source = change(source, test, motion_call + test)
    source = change(source, f'omiyaReject(omiyaCabin0,omiyaPrevious0,eye,{pos})||omiyaReject(omiyaCabin1,omiyaPrevious1,eye,{pos})',
                    'omiyaMotion>=1.')
    if taa:
        source = change(source, 'vec3 prevData = RGBToYCoCg(temporalData.rgb);',
                        '''temporalData.a = min(temporalData.a, mix(TAA_MAX_ACCUM_FRAMES,1.,omiyaMotion));
    vec3 prevData = RGBToYCoCg(temporalData.rgb);''')
        source = change(source, 'prevData / clipStdDev', 'prevData / max(clipStdDev,vec3(1e-6))')
    else:
        source = change(source, 'min(prevDiffuse.a + 1.0, SSILVB_MAX_ACCUM_FRAMES)',
                        'min(prevDiffuse.a + 1.0, mix(SSILVB_MAX_ACCUM_FRAMES,2.,omiyaMotion))')
        source = change(source, 'integratedDiffuse = vec4(texelFetch(colortex3,texelPos,0).rgb,1.0);',
                        'integratedDiffuse = vec4(textureLod(colortex3,currCoord,1.0).rgb,1.0);')
    return source


def world_lighting_option(name, data):
    if not name.startswith(ROOT) or name[len(ROOT):] not in MODE_FILES:
        return data
    name = name[len(ROOT):]
    source = data.decode('utf8').replace('\r\n', '\n')
    if name == 'settings.glsl':
        if '#define ' + WORLD_OPTION not in source:
            source = change(source, '#define INCLUDE_SETTINGS', '#define INCLUDE_SETTINGS\n\n#define ' + WORLD_OPTION)
        if '#define ' + INDEPENDENT_OPTION not in source:
            source = change(source, '#define ' + WORLD_OPTION, '#define ' + WORLD_OPTION + '\n//#define ' + INDEPENDENT_OPTION)
        if '#define OMIYA_AREA_2SAMPLE_DISTANCE' not in source:
            marker = '#define ' + INDEPENDENT_OPTION
            end = source.index('\n', source.index(marker))
            options = '\n'.join(
                f'#define {option} {default} // {DISTANCE_QUALITY_STEPS}'
                for option, default, *_ in DISTANCE_QUALITY_OPTIONS)
            source = source[:end + 1] + '\n' + options + '\n' + source[end + 1:]
    elif name == 'shaders.properties':
        if WORLD_OPTION not in source:
            source = change(source, 'screen.Lighting = ', 'screen.Lighting = ' + WORLD_OPTION + ' <empty> ')
        if INDEPENDENT_OPTION not in source:
            source = change(source, 'screen.Lighting = ' + WORLD_OPTION + ' <empty>',
                            'screen.Lighting = ' + WORLD_OPTION + ' ' + INDEPENDENT_OPTION)
        if '[' + DISTANCE_QUALITY_SCREEN + ']' not in source:
            source = change(source, 'screen.Lighting = ' + WORLD_OPTION + ' ' + INDEPENDENT_OPTION,
                            'screen.Lighting = ' + WORLD_OPTION + ' ' + INDEPENDENT_OPTION +
                            ' [' + DISTANCE_QUALITY_SCREEN + ']')
        if 'screen.' + DISTANCE_QUALITY_SCREEN + ' =' not in source:
            names = ' '.join(option for option, *_ in DISTANCE_QUALITY_OPTIONS)
            source = source.rstrip('\n') + '\n\nscreen.' + DISTANCE_QUALITY_SCREEN + ' = ' + names + '\n'
        slider_names = ' '.join(option for option, *_ in DISTANCE_QUALITY_OPTIONS)
        slider_match = re.search(r'^[ \t]*sliders[ \t]*=[^\n]*(?:\\\r?\n[^\n]*)*', source, re.M)
        if slider_match:
            existing_sliders = re.sub(r'\\\r?\n', ' ', slider_match.group(0))
            existing_sliders = existing_sliders.split('=', 1)[1].replace('\\', ' ')
            merged_sliders = ' '.join(dict.fromkeys((existing_sliders.strip() + ' ' + slider_names).split()))
            source = source[:slider_match.start()] + 'sliders=' + merged_sliders + source[slider_match.end():]
        else:
            source = source.rstrip('\n') + '\nsliders=' + slider_names + '\n'
    elif name.startswith('lang/'):
        if 'option.' + WORLD_OPTION + '=' not in source:
            title, desc = ('主世界增强光照', '关闭可降低显卡开销，仅物理体表面接收列车照明。主世界使用光影原有的方块光照。') if 'zh_CN' in name else (
                'Enhanced World Lighting', 'Turn off to limit train lighting to physics bodies. World terrain uses the original shader pack block lighting.')
            source = source.rstrip('\n') + f'\noption.{WORLD_OPTION}={title}\noption.{WORLD_OPTION}.comment={desc}\n'
        title, desc = ('物理体独立光照', '物理体上的灯默认只照亮本体和主世界。用扳手给单个面板灯打开“外光照”，可让它照亮其他物理体。') if 'zh_CN' in name else (
            'Independent Body Lighting', 'Lights on a physics body illuminate that body and the world. Enable External Lighting with the wrench on an individual panel light to let it illuminate other bodies.')
        if 'option.' + INDEPENDENT_OPTION + '=' not in source:
            source = source.rstrip('\n') + f'\noption.{INDEPENDENT_OPTION}={title}\noption.{INDEPENDENT_OPTION}.comment={desc}\n'
        else:
            key = f'option.{INDEPENDENT_OPTION}.comment='
            source = re.sub('^' + re.escape(key) + r'[^\n]*', lambda _: key + desc, source, flags=re.M)
        screen_title = '列车远景精度与显示距离' if 'zh_CN' in name else 'Train Lighting Distance Quality'
        if f'screen.{DISTANCE_QUALITY_SCREEN}=' not in source:
            source = source.rstrip('\n') + f'\nscreen.{DISTANCE_QUALITY_SCREEN}={screen_title}\n'
        for option, _, english_title, chinese_title, english_desc, chinese_desc in DISTANCE_QUALITY_OPTIONS:
            title, desc = (chinese_title, chinese_desc) if 'zh_CN' in name else (english_title, english_desc)
            option_key = f'option.{option}='
            if option_key not in source:
                source = source.rstrip('\n') + f'\n{option_key}{title}\noption.{option}.comment={desc}\n'
            else:
                source = re.sub(r'^' + re.escape(option_key) + r'[^\n]*',
                                lambda _: option_key + title, source, flags=re.M)
                comment_key = f'option.{option}.comment='
                if comment_key in source:
                    source = re.sub(r'^' + re.escape(comment_key) + r'[^\n]*',
                                    lambda _: comment_key + desc, source, flags=re.M)
                else:
                    source = source.rstrip('\n') + f'\n{comment_key}{desc}\n'
        if f'option.{DISTANCE_QUALITY_SCREEN}=' not in source:
            source = source.rstrip('\n') + f'\noption.{DISTANCE_QUALITY_SCREEN}={screen_title}\n'
    elif name == 'lib/utility/Load.glsl':
        if 'bool omiyaBodyMaterial(' not in source:
            body = (SHADERS / 'body_material.glsl').read_text(encoding='utf-8-sig')
            source += '\n#ifndef OMIYA_WORLD_LIGHTING\n' + body + '\n#endif\n'
    elif name in BODY_PASSES:
        if 'uniform int omiyaBodyDraw;' not in source:
            source = change(source, 'void main() {', '#ifndef OMIYA_WORLD_LIGHTING\nuniform int omiyaBodyDraw;\n#endif\nvoid main() {')
            end = source.rindex('}')
            source = source[:end] + '''#ifndef OMIYA_WORLD_LIGHTING
    if (omiyaBodyDraw!=0) materialOut.y=omiyaEncodeMaterial(materialOut.y);
#endif
''' + source[end:]
            if name == 'program/gbuffers/Block.frag':
                source = change(source, 'if ((omiyaDoorGlass != 0 || (aw_MatrixFlags & 65536) != 0) && albedo.a',
                                '''if (
#ifndef OMIYA_WORLD_LIGHTING
        omiyaBodyDraw!=0 &&
#endif
        (omiyaDoorGlass != 0 || (aw_MatrixFlags & 65536) != 0) && albedo.a''')
            elif name == 'program/gbuffers/Water.frag':
                source = change(source, 'materialOut.y = omiyaDoorGlass != 0 ?', '''materialOut.y =
#ifndef OMIYA_WORLD_LIGHTING
        omiyaBodyDraw!=0 &&
#endif
        omiyaDoorGlass != 0 ?''')
    elif name == 'program/CombineLighting.frag':
        # The unmodified pack stores raw 16-bit material IDs. Only decode an actual tagged draw.
        if 'bool omiyaVehicleReceiver =' not in source:
            source = change(source, 'uint materialID = materialPack.y;', '''uint materialID = materialPack.y;
    #ifdef OMIYA_WORLD_LIGHTING
        const bool omiyaVehicleReceiver = true;
    #else
        bool omiyaVehicleReceiver = omiyaBodyMaterial(materialID);
        materialID = omiyaDecodeMaterial(materialID);
    #endif''')
        source = change_if_present(source, 'opaqueMaterial = materialID == 0u ?', 'opaqueMaterial = materialID == 0u || !omiyaVehicleReceiver ?')
        if HULL_SHADOW not in source:
            source = change(source, SUN + '\n            ', '')
            source = change(source, SUN_CLAMP, HULL_SHADOW)
        source = change_if_present(source, 'float shadowNdotL = saturate(dot(geoNormal, shadowDirWorld));',
                                   'float shadowNdotL = omiyaVehicleReceiver ? saturate(dot(geoNormal, shadowDirWorld)) : NdotL;')
        source = change_if_present(source, 'viewPos + mat3(gbufferModelView) * geoNormal * normalOffsetBase',
                                   'viewPos + (omiyaVehicleReceiver ? mat3(gbufferModelView) * geoNormal : viewNormal) * normalOffsetBase')
        source = change_if_present(source, 'if (materialID > 61000u', 'if (omiyaVehicleReceiver && materialID > 61000u')
    elif name in ('program/IntegrateScene.frag', 'program/Translucent.comp'):
        line = 'uvec4 materialPack = loadMaterialPack(texelPos);' if 'Integrate' in name else 'uvec2 materialPack = loadMaterialPack(texelPos).xy;'
        if 'materialPack.y = omiyaDecodeMaterial' not in source:
            source = change(source, line, line + '\n#ifndef OMIYA_WORLD_LIGHTING\n    materialPack.y = omiyaDecodeMaterial(materialPack.y);\n#endif')
    elif name == 'program/post/TemporalAA.frag':
        line = 'uint materialID = loadMaterialPack(texelPos).y;'
        if 'materialID = omiyaDecodeMaterial' not in source:
            source = change(source, line, line + '\n#ifndef OMIYA_WORLD_LIGHTING\n    materialID = omiyaDecodeMaterial(materialID);\n#endif')
            source = change(source, 'if(omiyaReject(', '''if(
#ifndef OMIYA_WORLD_LIGHTING
        omiyaBodyMaterial(loadMaterialPack(uvToTexelScaled(screenCoord)).y) &&
#endif
        (omiyaReject(''').replace('omiyaPrevious1,eye,end))', 'omiyaPrevious1,eye,end)))')
    elif name == 'program/diffuse/Accumulate.frag' and 'omiyaBodyMaterial(' not in source:
        source = change(source, 'bool movingHull=omiyaReject(', '''bool movingHull=
#ifndef OMIYA_WORLD_LIGHTING
        omiyaBodyMaterial(loadMaterialPack(texelPos*2+checkerboardOffset2x2[frameCounter & 3u]).y) &&
#endif
        (omiyaReject(''').replace('omiyaPrevious1,eye,worldPos);','omiyaPrevious1,eye,worldPos));')
    if name == 'program/CombineLighting.frag':
        if 'uniform int omiyaSunDoorCount;' not in source:
            door_source = (SHADERS / 'door_occlusion.glsl').read_text(encoding='utf-8-sig')
            door_source = door_source.replace('omiyaDoorCount', 'omiyaSunDoorCount')
            source = change(source, RECEIVER_IMAGE, door_source + '\nuniform vec3 omiyaSunDoorMin, omiyaSunDoorMax;\n' + RECEIVER_IMAGE)
        if SUN_DOOR not in source:
            source = change(source, '// Omiya sun occlusion end', '// Omiya sun occlusion end\n            ' + SUN_DOOR)
    if name in ('program/post/TemporalAA.frag','program/diffuse/Accumulate.frag') and 'bool omiyaDoorLightChanged(' not in source:
        pos = 'end' if 'TemporalAA' in name else 'worldPos'
        source = change(source, 'bool omiyaReject(', DOOR_HISTORY + 'bool omiyaReject(')
        source = change(source, '(omiyaReject(omiyaCabin0,omiyaPrevious0,eye,' + pos + ')||',
                        '(omiyaDoorLightChanged(' + pos + ')||omiyaReject(omiyaCabin0,omiyaPrevious0,eye,' + pos + ')||')
    if name in ('program/post/TemporalAA.frag','program/diffuse/Accumulate.frag'):
        source = stabilize_history(name, source)
    source = independent_receivers(name, source)
    if name == 'program/CombineLighting.frag' and 'uniform int omiyaProjectionCount;' not in source:
        source = change(source, RECEIVER_IMAGE, RECEIVER_IMAGE + '\nuniform int omiyaProjectionCount;')
        source = change(source, 'imageStore(omiyaReceiverImg, texelPos,', '''#ifndef OMIYA_WORLD_LIGHTING
    // Alpha 1/2 means terrain: only evaluate mounted ground projections.
    if (!omiyaVehicleReceiver && omiyaProjectionCount > 0)
        opaqueMaterial = packUnorm4x8(vec4(loadAlbedo(texelPos).rgb,.5));
#endif
    imageStore(omiyaReceiverImg, texelPos,''')
    if name in ('program/post/TemporalAA.frag','program/diffuse/Accumulate.frag'):
        source = seated_history(name, source)
    return source.encode('utf8')


def correct_indirect_filter(source):
    # The filter dispatch is half-resolution. Full-resolution view rays and
    # geometry normals must come from the pixel that generated this GI sample.
    old = ('vec3 viewDir  = ScreenToViewDirRaw(texelToUvScaled(texelPos));\n'
           '\tvec3 geoNormal = mat3(gbufferModelView) * FetchGeometryNormal(texelPos);')
    new = ('ivec2 renderTexel = min(texelPos * 2 + checkerboardOffset2x2[frameCounter & 3u], '
           'ivec2(scaledViewSize) - 1);\n'
           '\tvec3 viewDir = ScreenToViewDirRaw(texelToUvScaled(renderTexel));\n'
           '\tvec3 geoNormal = mat3(gbufferModelView) * FetchGeometryNormal(renderTexel);')
    if new not in source:
        source = change(source, old, new)
    source = change_if_present(source, 'variance / sqr(centerLuma)', 'variance / max(sqr(centerLuma), EPS)')
    old_weight = 'float logWeightN = log2(saturate(dot(OctDecodeSnorm(sampleAux.xy), centerNormal))) * sigmaN;'
    new_weight = '''float facing = dot(OctDecodeSnorm(sampleAux.xy), centerNormal);
            weight *= smoothstep(0.0, 0.5, facing);
            float logWeightN = log2(max(EPS, facing)) * sigmaN;'''
    if new_weight not in source:
        source = change(source, old_weight, new_weight)
    return source


def require_once(source, *markers):
    for marker in markers:
        if source.count(marker) != 1:
            raise ValueError(f'Expected exactly one {marker!r}')


def indexed_shader(name):
    source = (SHADERS / name).read_text(encoding='utf-8-sig')
    grid = (SHADERS / 'light_grid.glsl').read_text(encoding='utf-8-sig')
    return change(source, '// Omiya spatial lookup', grid)


def light_section():
    hull = (SHADERS / 'vehicle_shadow.glsl').read_text(encoding='utf-8-sig')
    extra = (SHADERS / 'extra_shell.glsl').read_text(encoding='utf-8-sig')
    doors = (SHADERS / 'door_occlusion.glsl').read_text(encoding='utf-8-sig')
    windows = (SHADERS / 'window_spill.glsl').read_text(encoding='utf-8-sig')
    lights = indexed_shader('vehicle_light.glsl')
    fixed = (SHADERS / 'fixed_round.glsl').read_text(encoding='utf-8-sig')
    lights = change(lights, '// Fixed round lamp lookup', '#ifdef OMIYA_FIXED_ROUND\n'+fixed+'\n#endif')
    glass = (SHADERS / 'stained_glass.glsl').read_text(encoding='utf-8-sig')
    image_inputs = [f'layout(rgba16f) readonly uniform image2D {image};' for _, image, _ in COMPOSITE_INPUTS]
    return '\n'.join((RECEIVER, *image_inputs, DEPTH, CONTACT_DEPTH, OWNER_READER, '#define OMIYA_VEHICLE_SHADOW',
                      '#ifdef OMIYA_EXTRA_SHELLS','#define OMIYA_PACKED_HULLS',extra,'#endif',hull,doors,
                      '#ifdef OMIYA_BLOCK_LIGHTING_1', glass, '#endif',windows,
                      lights, opaque_view('loadDepth1'), ''))


def opaque_view(depth):
    return f'''bool omiyaOpaqueView(ivec2 texel,out vec3 p) {{
    float z = {depth}(texel);
    vec2 uv = texelToUvScaled(texel);
    if (z > 0. && z < 1.-EPS) {{
        p = ScreenToViewPos(vec3(uv,z));
        return true;
    }}
#if defined LOD_MOD
    z = {depth}Lod(texel);
    if (z > 0. && lessThanFLT1(z)) {{
        p = ScreenToViewPosLod(vec3(uv,z));
        return true;
    }}
#endif
    return false;
}}
'''


def replace_native_light(source, variance):
    # Correct the pack's own block light at its accumulation site, so skylight,
    # sun, emission and moving lamps are independent of the correction.
    native = indexed_shader('vanilla_blocklight.glsl')
    begin, end = '// Omiya native blocklight begin\n', '// Omiya native blocklight end\n'
    if begin in source:
        start = source.index(begin)
        finish = source.index(end,start)+len(end)
        source = source[:start]+source[finish:]
    if variance:
        body = '#include "/lib/universal/Transform.glsl"\n' + native + opaque_view('loadDepth0')
        before = 'blocklight = pow5(blocklight)'
        after = '''float nativeShare = 0.;
    vec3 nativeView;
    if (omiyaHasWorldLight && blocklight>0. && omiyaOpaqueView(texelPos << 1,nativeView)) {
        vec3 p = (gbufferModelViewInverse*vec4(nativeView,1.)).xyz;
        nativeShare = omiyaNativeBlocklightShare(p,blocklight);
    }
    blocklight = (1.-nativeShare)*pow5(blocklight)'''
        for guard in ('blocklight>0. && omiyaLightCount>0', 'omiyaWorldLightCount>0 && blocklight>0.'):
            source = change_if_present(source, guard + ' && omiyaOpaqueView',
                                       'omiyaHasWorldLight && blocklight>0. && omiyaOpaqueView')
    else:
        body = '#ifndef SSILVB_ENABLED\n' + native + '#endif\n'
        before = 'lightmap.x * (ao * oms(lightmap.x) + lightmap.x) * blocklightColor'
        after = '(1.-nativeShare) * ' + before
        if 'float nativeShare =' not in source:
            source = change(source,'lightmap.x = CalculateBlocklightFalloff(lightmap.x);',
                            'float nativeShare = omiyaNativeBlocklightShare(worldPos,lightmap.x);\n                lightmap.x = CalculateBlocklightFalloff(lightmap.x);')
    if after not in source:
        source = change(source,before,after)
    return change(source,'void main() {',begin+body+'\n'+end+'void main() {')


def upgrade_lights(source):
    # Replace the entire owned section, including its hull and window helpers.
    # Both old and current packs have the same receiver and main boundaries.
    receiver = LEGACY_RECEIVER if LEGACY_RECEIVER in source else RECEIVER
    require_once(source, receiver, DEPTH, 'void main() {', 'vec3 omiyaLighting(',
                 'uniform sampler3D omiyaWindowsTex;', 'float omiyaTrace(')
    start = source.index(receiver)
    end = source.index('void main() {', start)
    previous = source[start:end]
    if LEGACY_LIGHTS.search(previous):
        require_once(previous, 'uniform vec4 omiyaLamp0,', 'uniform sampler3D omiyaField0,')
        if any(name in previous for name in DYNAMIC_UNIFORMS):
            raise ValueError('Mixed legacy and dynamic Revelation light sections')
    else:
        require_once(previous, *DYNAMIC_UNIFORMS)
    return source[:start] + light_section() + source[end:]


def use_composite_images(source):
    # Iris binds colorimgN to the same flipped attachment as colortexN. These
    # three render targets are RGBA16F and all four fetches read a single texel.
    for sampler, image, count in COMPOSITE_INPUTS:
        old = f'texelFetch({sampler}, texelPos, 0)'
        new = f'imageLoad({image}, texelPos)'
        if source.count(old) == count:
            source = source.replace(old, new)
        if old in source or source.count(new) != count:
            raise ValueError(f'Unexpected composite reads for {sampler}')
    return source


# LampBloom.java marks the actual powered lens geometry in the lightmap attribute.
# Assign a G-buffer material only to these fragments so depth, windows, temporal
# reconstruction and the existing bloom pyramid all see the same visible radiance.
LENS_VERTEX = '''uint omiyaLensCode = uint(clamp(gl_MultiTexCoord1.x - 4096.0, 0.0, 255.0));
    if (gl_MultiTexCoord1.y == 4096.0 && omiyaLensCode > 0u && gl_MultiTexCoord1.x <= 4351.0) {
        materialID = 61000u + omiyaLensCode;
        lightmap = vec2(0.0);
    }'''
LENS_EMISSION = '''if (materialID > 61000u && materialID <= 61255u) {
            float radiance = exp2(float(materialID - 61000u) * (log2(1201.0) / 255.0)) - 1.0;
            sceneOut += albedo * radiance;
        }'''
LENS_FILES = ('program/gbuffers/Block.vert', 'program/gbuffers/Entities.vert', 'program/CombineLighting.frag')
DISPLAY_VERTEX = '''if (gl_MultiTexCoord1.y == 4096.0 && gl_MultiTexCoord1.x == 4352.0) {
        materialID = 61256u;
        lightmap = vec2(0.0);
    }'''
DISPLAY_COLOR = 'if (materialID == 61256u) sceneOut = albedo * 1.2;'


SURFACE_FRAGMENTS = ('program/gbuffers/Entities.frag', 'program/gbuffers/Block.frag')
LEGACY_SURFACE_VERTEX = '''if (gl_MultiTexCoord1.x >= 8448.0 && gl_MultiTexCoord1.x <= 9200.0 &&
        gl_MultiTexCoord1.y >= 8192.0 && gl_MultiTexCoord1.y <= 12272.0) {
        uvec2 layer = uvec2(gl_MultiTexCoord1.xy) - uvec2(8192u);
        materialID = 61300u + ((layer.x >> 8u) - 1u) * 16u + (layer.y >> 8u);
        lightmap = saturate((vec2(layer & uvec2(255u)) - 8.0) * rcp(232.0));
    }'''
LEGACY_SURFACE_FRAGMENT = '''if (materialID >= 61300u && materialID < 61348u) {
        uint surfaceKind = (materialID - 61300u) / 16u;
        float moisture = float((materialID - 61300u) % 16u) / 15.0;
        float smoothness = surfaceKind == 0u ? mix(0.18, 0.52, moisture)
                         : surfaceKind == 1u ? mix(0.06, 0.35, moisture)
                         : mix(0.45, 0.92, moisture);
        materialOut.y = 0u;
        materialOut.z = Pack2x8U(vec2(smoothness, 0.035));
        materialOut.w = 0u;
        albedoOut.rgb *= 1.0 - moisture * 0.12;
    }'''


SURFACE_VERTEX = '''omiyaCoating = vec3(0.0);
    uvec2 packedUV = uvec2(gl_MultiTexCoord1.xy);
    if ((packedUV.y & 16384u) != 0u) {
        lightmap = saturate((vec2(packedUV & uvec2(255u)) - 8.0) * rcp(232.0));
        uint coat = (packedUV.x >> 8u) | ((packedUV.y >> 8u) << 7u);
        uint side = (coat >> 10u) & 7u;
        uint amounts = side < 4u ? uint(omiyaClimate) : uint(omiyaWindSnow);
        float snow = float((amounts >> ((side & 3u) * 8u)) & 255u) / 255.0;
        float dust = float((uint(omiyaClimate) >> 16u) & 255u) / 255.0;
        omiyaCoating = vec3(min(1.0, snow * float((coat >> 5u) & 31u) / 15.0),
                            dust * float(coat & 31u) / 31.0, float(uint(omiyaClimate) >> 24u) / 255.0);
    }'''
PRE_SMOOTH_SURFACE = '''if (any(greaterThan(omiyaCoating, vec3(0.0))) && albedoOut.a > 0.995) {
        vec2 surfaceSpec = Unpack2x8U(materialOut.z);
        float grain = fract(52.982 * fract(dot(floor(texCoord * 2048.0), vec2(0.06711, 0.00584))));
        float snowCover = clamp(omiyaCoating.x * (0.76 + 0.24 * grain), 0.0, 0.94);
        float dustCover = omiyaCoating.y * (0.44 + 0.30 * grain);
        float waterFilm = omiyaCoating.z * (1.0 - snowCover);
        vec3 paint = mix(albedoOut.rgb, vec3(0.37, 0.29, 0.21), dustCover);
        albedoOut.rgb = mix(paint * (1.0 - 0.11 * waterFilm), vec3(0.86, 0.90, 0.94), snowCover);
        float gloss = mix(surfaceSpec.r, 0.13, dustCover);
        gloss = mix(gloss, max(gloss, 0.44), 0.65 * waterFilm);
        float deposits = max(snowCover, dustCover);
        materialOut.z = Pack2x8U(vec2(mix(gloss, 0.17, snowCover),
                                      deposits > 0.5 ? 0.035 : surfaceSpec.g));
    }'''


SURFACE_FRAGMENT = PRE_SMOOTH_SURFACE.replace(
    'float grain = fract(52.982 * fract(dot(floor(texCoord * 2048.0), vec2(0.06711, 0.00584))));',
    '''vec2 phase = texCoord * 145.0;
        float grain = 0.5 + 0.25 * (sin(phase.x + phase.y) + sin(phase.x * 0.7 - phase.y * 1.3));''').replace(
    '0.44 + 0.30 * grain', '0.55 + 0.08 * grain').replace(
    'deposits > 0.5 ? 0.035 : surfaceSpec.g', 'mix(surfaceSpec.g, 0.035, smoothstep(0.15, 0.85, deposits))')

def patch_surface_fragment(source):
    source = source.replace(PRE_SMOOTH_SURFACE, SURFACE_FRAGMENT)
    source = source.replace(LEGACY_SURFACE_FRAGMENT + '\n    ', '')
    if SURFACE_FRAGMENT not in source:
        source = change(source, 'flat in uint materialID;', 'flat in uint materialID;\nflat in vec3 omiyaCoating;')
        anchor = '#ifndef OMIYA_WORLD_LIGHTING\n    if (omiyaBodyDraw!=0) materialOut.y=omiyaEncodeMaterial(materialOut.y);'
        # A clean Revelation build adds body ownership after this pass.
        end = source.index(anchor) if anchor in source else source.rindex('}')
        source = source[:end] + SURFACE_FRAGMENT + '\n' + source[end:]
    require_once(source, SURFACE_FRAGMENT)
    return source


def patch_lens_source(name, source):
    source = source.replace('if (omiyaVehicleReceiver && materialID > 61000u', 'if (materialID > 61000u')
    if name == LENS_FILES[2]:
        anchor, addition = 'sceneOut += diffuseRadiance + specularRadiance;', LENS_EMISSION
    else:
        anchor = ('materialID = uint(blockEntityId - 10000);' if name == LENS_FILES[0] else
                  'materialID = entityId == 829925 ? 39u : uint(entityId - 10000);')
        addition = LENS_VERTEX
    if addition not in source:
        source = change(source, anchor, anchor + '\n    ' + addition)
    require_once(source, addition)
    display = DISPLAY_COLOR if name == LENS_FILES[2] else DISPLAY_VERTEX
    if display not in source:
        source = change(source, addition, addition + '\n    ' + display)
    require_once(source, display)
    if name in LENS_FILES[:2]:
        source = source.replace('\n    ' + LEGACY_SURFACE_VERTEX, '')
        if SURFACE_VERTEX not in source:
            source = change(source, 'flat out uint materialID;', 'flat out uint materialID;\nflat out vec3 omiyaCoating;\nuniform int omiyaClimate;\nuniform int omiyaWindSnow;')
            source = change(source, display, display + '\n    ' + SURFACE_VERTEX)
        require_once(source, SURFACE_VERTEX)
    return source


def validate_revelation(pack):
    with ZipFile(pack) as z:
        names = z.namelist()
        if len(names) != len(set(names)):
            raise ValueError('Duplicate shader pack entries')
        def read(name):
            return z.read(ROOT + name).decode().replace('\r\n', '\n')
        for name in LENS_FILES:
            require_once(read(name), LENS_EMISSION.replace('if (materialID >', 'if (omiyaVehicleReceiver && materialID >')
                         if name == LENS_FILES[2] else LENS_VERTEX)
        integrate = read('program/IntegrateScene.frag')
        require_once(integrate, 'bool omiyaExternalLamp=lampOwner<0;')
        require_once(integrate, *DYNAMIC_UNIFORMS, light_section(), OWNER_READER, '/* RENDERTARGETS: 0 */',
                     'uniform usampler2D omiyaGlass;', 'uniform int omiyaGlassCount;', RECEIVE,
                     'uniform usampler2D omiyaDoors;', 'uniform usampler2D omiyaDoorMeshes;', 'uniform int omiyaDoorCount;',
                     'omiyaLighting(receiver,face,', 'imageLoad(omiyaReceiverImg,', ADD_LIGHT,
                     'int omiyaAreaSampleCount(', 'int omiyaFixedMapStride(', 'int omiyaShellSkipLevel(')
        if use_composite_images(integrate) != integrate or LEGACY_RECEIVER in integrate:
            raise ValueError('Obsolete attachment sampler in the composite pass')
        config = read('config.glsl')
        for sampler, _, _ in COMPOSITE_INPUTS:
            if not re.search(rf'\b{sampler}Format\s*=\s*RGBA16F\s*;', config):
                raise ValueError(f'Expected RGBA16F image format for {sampler}')
        if not integrate.index(ADD_LIGHT) < integrate.index('vec4 pane =') < integrate.index('sceneColor = RGBToYCoCg('):
            raise ValueError('Receiver lighting must enter the scene before glass and TAA')
        if LEGACY_LIGHTS.search(integrate):
            raise ValueError('Legacy lamp uniforms found in the dynamic IntegrateScene pass')
        require_once(read('program/CombineLighting.frag'), RECEIVER_IMAGE, OWNER_WRITER,
                     'imageStore(omiyaOwnerImg,texelPos,', 'opaqueMaterial = materialID == 0u || !omiyaVehicleReceiver',
                     HULL_SHADOW, 'float omiyaSunTransmission(', 'float shadowNdotL = omiyaVehicleReceiver ?')
        settings = read('settings.glsl')
        require_once(settings, '#define ' + WORLD_OPTION, '//#define ' + INDEPENDENT_OPTION,
                     *(f'#define {option} {default} // {DISTANCE_QUALITY_STEPS}'
                       for option, default, *_ in DISTANCE_QUALITY_OPTIONS))
        require_once(read('shaders.properties'), 'screen.Lighting = ' + WORLD_OPTION + ' ' + INDEPENDENT_OPTION)
        properties = read('shaders.properties')
        require_once(properties, 'screen.' + DISTANCE_QUALITY_SCREEN + ' =', 'sliders=')
        if any(option not in properties for option, *_ in DISTANCE_QUALITY_OPTIONS):
            raise ValueError('Missing distance quality slider in shaders.properties')
        for locale in ('en_US', 'zh_CN'):
            language = read(f'lang/{locale}.lang')
            require_once(language, 'option.' + INDEPENDENT_OPTION + '=', 'option.' + INDEPENDENT_OPTION + '.comment=',
                         *(f'option.{option}=' for option, *_ in DISTANCE_QUALITY_OPTIONS),
                         f'screen.{DISTANCE_QUALITY_SCREEN}=')
        for path in BODY_PASSES:
            require_once(read(path), 'uniform int omiyaBodyDraw;', 'omiyaEncodeMaterial(materialOut.y)',
                         'uint owner = uint(omiyaBodyDraw);')
        require_once(read('program/diffuse/VarianceEstimate.comp'), 'omiyaNativeBlocklightShare(p,blocklight)',
                     'omiyaHasWorldLight && blocklight>0. && omiyaOpaqueView')
        require_once(read('program/diffuse/EAWF.comp'), 'FetchGeometryNormal(renderTexel);',
                     'variance / max(sqr(centerLuma), EPS)')
        grade = read('program/post/Grade.frag')
        if 'omiyaOutput' in integrate or re.search(r'color\s*\+=\s*texelFetch\(colortex(?:5|10),', grade):
            raise ValueError('Post-TAA receiver light overlay still present')
        require_once(read('program/post/TemporalAA.frag'), MOVING_COLOR, 'float omiyaHistoryMotion(')
        require_once(read('program/diffuse/Accumulate.frag'), 'float omiyaHistoryMotion(')
        require_once(read('program/CombineLighting.frag'), DISPLAY_COLOR)
        for path in LENS_FILES[:2]:
            require_once(read(path), DISPLAY_VERTEX)
        door_uniform, door_function = DOOR_HISTORY.split('\n', 1)
        for path, point in [('program/post/TemporalAA.frag', 'end'), ('program/diffuse/Accumulate.frag', 'worldPos')]:
            require_once(read(path), door_uniform, door_function, f'omiyaDoorLightChanged({point})',
                         'uniform int omiyaSeatView;', 'bool omiyaMovingDesk(', 'bool desk = omiyaMovingDesk(')
        require_once(read('program/CombineLighting.frag'), SUN_DOOR, 'uniform int omiyaSunDoorCount;')
        require_once(read('shaders.properties'), 'image.omiyaReceiverImg = omiyaReceiverTex ',
                     'customTexture.omiyaWindowsTex = texture/omiya_windows.bin ')
        if z.getinfo(ROOT + 'texture/omiya_windows.bin').file_size != 128 * 18 * 144 * 3:
            raise ValueError('Incorrect window volume dimensions')


@contextmanager
def pack_output(src, target, revelation):
    if target.resolve() == src.resolve() or (target.exists() and target.samefile(src)):
        raise ValueError('Refusing to overwrite the shader pack input')
    target.parent.mkdir(parents=True, exist_ok=True)
    with TemporaryDirectory(dir=target.parent) as work:
        pending = Path(work) / target.name
        with ZipFile(pending, 'w') as out:
            yield out
        if revelation:
            validate_revelation(pending)
        pending.replace(target)


def add_windows(out):
    volume = gzip.decompress((SHADERS.parent / 'src/main/resources/dz38-windows.gz').read_bytes())
    # Fix metadata so independent clean builds have the same digest.
    out.writestr(ZipInfo(ROOT + 'texture/omiya_windows.bin'), volume, compress_type=ZIP_DEFLATED)


def patch_pbr_shadow(src, dest, pbrfix=True):
    """Patch an already assembled Revelation train pack without reinjecting passes."""
    suffix = '-AW-train-pbrfix.zip' if pbrfix else '-AW-train.zip'
    target = dest / src.name.replace('-AW-train.zip', suffix)
    combine_name = 'Revelation-dev/shaders/program/CombineLighting.frag'
    integrate_name = 'Revelation-dev/shaders/program/IntegrateScene.frag'
    block_name = 'Revelation-dev/shaders/program/gbuffers/Block.frag'
    grade_name = 'Revelation-dev/shaders/program/post/Grade.frag'
    config_name = 'Revelation-dev/shaders/config.glsl'
    properties_name = 'Revelation-dev/shaders/shaders.properties'
    windows_name = 'Revelation-dev/shaders/texture/omiya_windows.bin'
    hull = (SHADERS / 'vehicle_shadow.glsl').read_text(encoding='utf-8-sig')
    with ZipFile(src) as z, pack_output(src, target, True) as out:
        for entry in z.infolist():
            data = z.read(entry)
            if entry.filename == combine_name:
                source = data.decode('utf8').replace('\r\n', '\n')
                require_once(source, HULL_START, RECEIVER_IMAGE, 'float omiyaTrace(', 'float hullTransmission = ')
                start = source.index(HULL_START)
                end = source.index(RECEIVER_IMAGE, start)
                source = source[:start] + hull + '\n' + source[end:]
                if HULL_SHADOW not in source:
                    source = re.sub(r'float hullTransmission = [^;]+;', SUN, source)
                source = change_if_present(source, OLD_STORE, STORE)
                if pbrfix:
                    source = change_if_present(
                        source,
                        'float normalOffsetBase = (viewDist * 2e-3 + 2e-2) * (2.0 - NdotL);',
                        '''float shadowNdotL = saturate(dot(geoNormal, shadowDirWorld));
            float normalOffsetBase = (viewDist * 2e-3 + 2e-2) * (2.0 - shadowNdotL);''')
                    source = change_if_present(
                        source,
                        'viewPos + viewNormal * normalOffsetBase',
                        'viewPos + mat3(gbufferModelView) * geoNormal * normalOffsetBase')
                data = replace_native_light(source,False).encode('utf8')
            elif entry.filename == ROOT+'program/diffuse/VarianceEstimate.comp':
                data = replace_native_light(data.decode('utf8').replace('\r\n','\n'),True).encode('utf8')
            elif entry.filename == ROOT+'program/diffuse/EAWF.comp':
                data = correct_indirect_filter(data.decode('utf8').replace('\r\n','\n')).encode('utf8')
            elif entry.filename == integrate_name:
                source = data.decode('utf8').replace('\r\n', '\n')
                source = upgrade_lights(source)
                source = change_if_present(source, 'texelFetch(omiyaReceiverTex,refractedTexel,0)',
                                           'imageLoad(omiyaReceiverImg,refractedTexel)')
                source = change_if_present(source, OLD_RECEIVE, RECEIVE)
                source = change_if_present(source, PREVIOUS_RECEIVE, RECEIVE)
                source = change_if_present(source, PRE_PROJECTION_RECEIVE, RECEIVE)
                if RECEIVE not in source:
                    start = source.index('float opaqueDepth = loadDepth1(refractedTexel);')
                    end = source.index('omiyaOutput = vec4(',start)
                    source = source[:start] + RECEIVE + source[end:]
                for attachment in (5, 10):
                    source = change_if_present(source, f'/* RENDERTARGETS: 0,{attachment} */\nlayout(location=1) out vec4 omiyaOutput;',
                                               '/* RENDERTARGETS: 0 */')
                source = change_if_present(source, 'omiyaOutput = vec4((illumination*sRGB_2_Rec2020)*cabinTransmission,1.0);',
                                           ADD_LIGHT)
                source = change_if_present(source, 'omiyaOutput.rgb *= texelFetch(colortex15,texelPos,0).rgb*(1.0-pane.w);\n        sceneColor',
                                           'sceneColor')
                data = use_composite_images(source).encode('utf8')
            elif entry.filename == grade_name:
                source = data.decode('utf8').replace('\r\n', '\n')
                for attachment in (5, 10):
                    source = change_if_present(source, f'color += texelFetch(colortex{attachment},uvToTexelScaled(screenCoord),0).rgb;\n    // Bloom and fog',
                                               '// Bloom and fog')
                data = source.encode('utf8')
            elif entry.filename == ROOT+'program/post/TemporalAA.frag':
                source = data.decode('utf8').replace('\r\n','\n')
                if MOVING_COLOR not in source:
                    source = change(source, 'return vec4(YCoCgToRGB(currData),1.0);', MOVING_COLOR)
                data = source.encode('utf8')
            elif entry.filename == block_name:
                source = data.decode('utf8').replace('\r\n', '\n')
                if source.count('uniform int omiyaDoorGlass;') > 1:
                    raise ValueError('Duplicate AW glass uniform')
                if 'uniform int omiyaDoorGlass;' not in source:
                    source = change(source, 'uniform int aw_MatrixFlags',
                                    'uniform int omiyaDoorGlass;\nuniform int aw_MatrixFlags')
                for bit in (65536, 131072):
                    old = f'(aw_MatrixFlags & {bit}) != 0'
                    new = f'(omiyaDoorGlass != 0 || (aw_MatrixFlags & {bit}) != 0)'
                    if source.count(new) > 1:
                        raise ValueError(f'Duplicate AW glass flag {bit}')
                    if new not in source:
                        source = change_if_present(source, old, new)
                source = change_if_present(
                    source,
                    '''float weight = f * smoothstep(0.3, 0.8, lightmap.y) * smoothstep(0.55, 0.95, specularTex.r)
                       * (1.0 - step(0.9, specularTex.g));''',
                    '''float materialReflection = smoothstep(0.55, 0.95, specularTex.r)
                              * (1.0 - step(0.9, specularTex.g));
        float glassReflection = omiyaDoorGlass != 0 || (aw_MatrixFlags & 65536) != 0
                              ? max(materialReflection, 0.72) : materialReflection;
        float weight = f * smoothstep(0.3, 0.8, lightmap.y) * glassReflection;''')
                data = source.encode('utf8')
            elif entry.filename == config_name:
                source = data.decode('utf8').replace('\r\n', '\n')
                # Earlier builds borrowed the hand albedo target for HDR light.
                source = re.sub(r'(const\s+int\s+colortex10Format\s*=\s*)RGBA16F;', r'\1RGBA16;', source)
                data = source.encode('utf8')
            elif entry.filename == properties_name:
                source = data.decode('utf8').replace('\r\n', '\n')
                additions = (
                    '\ncustomTexture.omiyaWindowsTex = texture/omiya_windows.bin TEXTURE_3D RGB8 128 18 144 RGB UNSIGNED_BYTE\n'
                    'image.omiyaReceiverImg = omiyaReceiverTex RG_INTEGER RG32UI UNSIGNED_INT false true 1.0 1.0\n')
                if 'customTexture.omiyaWindowsTex' not in source:
                    source += additions
                data = source.encode('utf8')
            if entry.filename in (ROOT + name for name in SURFACE_FRAGMENTS):
                data = patch_surface_fragment(data.decode().replace('\r\n', '\n')).encode()
            if entry.filename in (ROOT + name for name in LENS_FILES):
                data = patch_lens_source(entry.filename[len(ROOT):], data.decode().replace('\r\n', '\n')).encode()
            out.writestr(entry, world_lighting_option(entry.filename,data))
        if windows_name not in z.namelist():
            add_windows(out)
    options = Path(str(src) + '.txt')
    if options.exists():
        shutil.copyfile(options, str(target) + '.txt')
    return target


def build(src, dest):
    dest.mkdir(parents=True, exist_ok=True)
    if src.name == 'Revelation-dev.zip':
        # Reuse the hash-checked glass preparation from the workshop project.
        glass_script = SHADERS.parent.parent / 'grok-version/scripts/build_glass_shaderpack.py'
        with TemporaryDirectory(dir=dest) as work:
            cabin = runpy.run_path(str(glass_script))['build'](src, Path(work))
            return build(cabin, dest)
    if src.name.endswith('-AW-cabin.zip'):
        target = dest / src.name.replace('-AW-cabin.zip', '-AW-train.zip')
    else:
        raise ValueError('Expected the matching AW-cabin pack')
    with ZipFile(src) as z:
        def read(n): return z.read(n).decode('utf8').replace('\r\n','\n')
        additional = {}
        if 'shaders/composite5.fsh' in z.namelist():
            code = indexed_shader('vehicle_light.glsl')
            a,b = 'shaders/composite5.fsh','shaders/Lib/IndividualFounctions/MotionBlur.glsl'
            s = change(read(a),'/* DRAWBUFFERS:13 */','/* RENDERTARGETS: 1,3,11 */\nlayout(location=2) out vec4 omiyaOutput;')
            s = change(s,'void main(){','#define AW_DEPTH_AT(uv) textureLod(depthtex1,uv,0.0).r\n'+code+'\nvoid main(){')
            s = change(s,'vec4 pane =','''vec3 receiver = (gbufferModelViewInverse * vec4(viewPosSoild,1)).xyz;
    vec3 face = normalize(cross(dFdx(receiver),dFdy(receiver)));
    vec3 illumination = gbuffer.depthL < 1.0 ? omiyaLighting(receiver,face,gbuffer.albedo) : vec3(0);
    omiyaOutput = vec4(illumination,1.0);
    vec4 pane =''')
            s = change(s,'color *= texelFetch(awWindowFilter', 'omiyaOutput.rgb *= texelFetch(awWindowFilter, texelCoord, 0).rgb*(1.0-pane.w);\n        color *= texelFetch(awWindowFilter')
            t = change(read(b),'void main(){','#ifdef DIMENSION_MAIN\nuniform sampler2D colortex11;\n/*\nconst int colortex11Format = RGBA16F;\n*/\n#endif\nvoid main(){')
            t = change(t,'float bloomGuide = 0.0;', '#ifdef DIMENSION_MAIN\n    color += texelFetch(colortex11,texelCoord,0).rgb * (0.004 / MAIN_OUTPUT_FACTOR);\n#endif\n    float bloomGuide = 0.0;')
        else:
            root = ROOT
            hull = (SHADERS / 'vehicle_shadow.glsl').read_text(encoding='utf-8-sig')
            a,b = root+'program/IntegrateScene.frag',root+'program/post/Grade.frag'
            s = change(read(a), 'void main() {', light_section() + 'void main() {')
            # The water pass replaces colortex6 with the front window. Sample the
            # opaque receiver at the same refracted pixel as Revelation's scene.
            s = change(s,'vec3 sceneColor = loadSceneMain(refractedTexel);',
                       'vec3 cabinTransmission = vec3(1.0);\n\tvec3 sceneColor = loadSceneMain(refractedTexel);')
            absorption = 'exp2(log2(albedo * oms(0.125 * translucentColor.a)) * approxSqrt(translucentColor.a + 0.25))'
            s = change(s,'bool glassMask = materialID == 2u;', 'bool doorPane = materialID == 60001u;\n\tbool glassMask = doorPane || materialID == 2u;')
            s = change(s,'sceneColor *= '+absorption+';', 'cabinTransmission = doorPane ? mix(vec3(1.0),albedo,translucentColor.a) : '+absorption+';\n\t\t\t\tsceneColor *= cabinTransmission;')
            s = change(s,'sceneColor += (2.0 * EMISSIVE_BRIGHTNESS)', 'if (!doorPane) sceneColor += (2.0 * EMISSIVE_BRIGHTNESS)')
            s = change(s,'sceneColor = sceneColor * specularLight.a', 'cabinTransmission *= specularLight.a;\n\t\t\tsceneColor = sceneColor * specularLight.a')
            # Give TAA and upscalers one scene colour with the same subpixel
            # coverage. The pane's tint and reflection then affect both terms.
            s = use_composite_images(change(s, 'vec4 pane =', RECEIVE + ADD_LIGHT + '\n    vec4 pane ='))
            t = read(b)
            block = root+'program/gbuffers/Block.frag'
            door = change(read(block),'uniform int aw_MatrixFlags', 'uniform int omiyaDoorGlass;\nuniform int aw_MatrixFlags')
            for bit in (65536,131072):
                door = change(door,f'(aw_MatrixFlags & {bit}) != 0', f'(omiyaDoorGlass != 0 || (aw_MatrixFlags & {bit}) != 0)')
            # AW glass often has no PBR specular texture. Keep its sky reflection
            # path active instead of reducing the Fresnel weight to zero.
            door = change(
                door,
                '''float weight = f * smoothstep(0.3, 0.8, lightmap.y) * smoothstep(0.55, 0.95, specularTex.r)
                       * (1.0 - step(0.9, specularTex.g));''',
                '''float materialReflection = smoothstep(0.55, 0.95, specularTex.r)
                              * (1.0 - step(0.9, specularTex.g));
        float glassReflection = omiyaDoorGlass != 0 || (aw_MatrixFlags & 65536) != 0
                              ? max(materialReflection, 0.72) : materialReflection;
        float weight = f * smoothstep(0.3, 0.8, lightmap.y) * glassReflection;''')
            additional[block] = door.encode()
            water = root+'program/gbuffers/Water.frag'
            w = change(read(water),'uniform sampler2D tex;', 'uniform int omiyaDoorGlass;\nuniform sampler2D tex;')
            additional[water] = change(w,'materialOut.y = materialID;', 'materialOut.y = omiyaDoorGlass != 0 ? 60001u : materialID;').encode()
            translucent = root+'program/Translucent.comp'
            additional[translucent] = change(read(translucent),'uint materialID = materialPack.y;',
                                              'uint materialID = materialPack.y == 60001u ? 2u : materialPack.y;').encode()
            temporal = root+'program/post/TemporalAA.frag'
            # The previous hull is expressed relative to this frame's camera. A ray
            # reaching the old silhouette needs fresh colour even for exposed sky.
            reject = """uniform mat4 omiyaCabin0, omiyaCabin1, omiyaPrevious0, omiyaPrevious1;
bool omiyaIntersects(mat4 m, vec3 eye, vec3 end) {
    vec3 p=(m*vec4(eye,1)).xyz, d=mat3(m)*(end-eye);
    vec3 inv=mix(vec3(-1),vec3(1),greaterThanEqual(d,vec3(0)))/max(abs(d),vec3(1e-6));
    vec3 a=(vec3(-1.55,-.55,-6.7)-p)*inv, b=(vec3(1.55,3.25,6.7)-p)*inv;
    vec3 lo=min(a,b),hi=max(a,b);
    return max(0.0,max(lo.x,max(lo.y,lo.z))) <= min(1.0,min(hi.x,min(hi.y,hi.z)));
}
bool omiyaReject(mat4 curr,mat4 prev,vec3 eye,vec3 end) {
    return prev[3].w>.5 && (omiyaIntersects(curr,eye,end)||omiyaIntersects(prev,eye,end));
}
"""
            taa = change(read(temporal),'vec4 TemporalReprojection(',reject+'\nvec4 TemporalReprojection(')
            taa = change(taa,'vec2 prevCoord = screenCoord + motionVector;', """vec3 eye=gbufferModelViewInverse[3].xyz;
    float depth=loadDepth0(uvToTexelScaled(screenCoord));
    vec3 end=eye+mat3(gbufferModelViewInverse)*ScreenToViewPos(vec3(screenCoord,depth));
    if(omiyaReject(omiyaCabin0,omiyaPrevious0,eye,end)||omiyaReject(omiyaCabin1,omiyaPrevious1,eye,end))
        """+MOVING_COLOR+"""
    vec2 prevCoord = screenCoord + motionVector;""")
            additional[temporal] = taa.encode()
            diffuse=root+'program/diffuse/Accumulate.frag'
            gi=change(read(diffuse),'void TemporalFilter(',reject+'\nvoid TemporalFilter(')
            gi=change(gi,'if (saturate(prevCoord) == prevCoord && !historyReset)',"""vec3 eye=gbufferModelViewInverse[3].xyz;
    bool movingHull=omiyaReject(omiyaCabin0,omiyaPrevious0,eye,worldPos)||omiyaReject(omiyaCabin1,omiyaPrevious1,eye,worldPos);
    if (movingHull) {
        integratedDiffuse = vec4(texelFetch(colortex3,texelPos,0).rgb,1.0);
        return;
    }
    if (saturate(prevCoord) == prevCoord && !historyReset)""")
            additional[diffuse]=gi.encode()
            prop = root+'shaders.properties'
            additional[prop] = (read(prop)+'\ncustomTexture.omiyaWindowsTex = texture/omiya_windows.bin TEXTURE_3D RGB8 128 18 144 RGB UNSIGNED_BYTE\n'
                                'image.omiyaReceiverImg = omiyaReceiverTex RG_INTEGER RG32UI UNSIGNED_INT false true 1.0 1.0\n').encode()
            combine = root+'program/CombineLighting.frag'
            shadow = change(read(combine),'void main() {',hull+'\nlayout(rg32ui) writeonly uniform uimage2D omiyaReceiverImg;\nvoid main() {')
            shadow = change(shadow,'vec3 albedo = FetchBaseColor(texelPos);',
                            STORE+'\n\tvec3 albedo = FetchBaseColor(texelPos);')
            marker = 'float contactShadow = ScreenSpaceShadow'
            assert marker in shadow
            shadow = change(shadow,'// PCSS', SUN + '\n            // PCSS')
            # Keep shadow bias on the triangle plane. A PBR normal can vary
            # across a flat face and make contact-shadow rays start at varying
            # depths, which produces stepped self-shadow bands.
            shadow = change(shadow,
                            'float normalOffsetBase = (viewDist * 2e-3 + 2e-2) * (2.0 - NdotL);',
                            '''float shadowNdotL = saturate(dot(geoNormal, shadowDirWorld));
            float normalOffsetBase = (viewDist * 2e-3 + 2e-2) * (2.0 - shadowNdotL);''')
            shadow = change(shadow,
                            'viewPos + viewNormal * normalOffsetBase',
                            'viewPos + mat3(gbufferModelView) * geoNormal * normalOffsetBase')
            shadow = change(shadow,'// Subsurface scattering','shadow = min(shadow, vec3(hullTransmission));\n            // Subsurface scattering')
            additional[combine] = replace_native_light(shadow,False).encode()
            for name in LENS_FILES:
                path = root + name
                source = additional[path].decode() if path in additional else read(path)
                additional[path] = patch_lens_source(name, source).encode()
            for name in SURFACE_FRAGMENTS:
                path = root + name
                source = additional[path].decode() if path in additional else read(path)
                additional[path] = patch_surface_fragment(source).encode()
            variance = root+'program/diffuse/VarianceEstimate.comp'
            additional[variance] = replace_native_light(read(variance),True).encode()
            eawf = root+'program/diffuse/EAWF.comp'
            additional[eawf] = correct_indirect_filter(read(eawf)).encode()
        with pack_output(src, target, bool(additional)) as out:
            replacements={a:s.encode(),b:t.encode(),**additional}
            for entry in z.infolist():
                data = replacements[entry.filename] if entry.filename in replacements else z.read(entry)
                out.writestr(entry,world_lighting_option(entry.filename,data) if additional else data)
            if additional:
                add_windows(out)

    options=Path(str(src)+'.txt')
    if options.exists(): shutil.copyfile(options,str(target)+'.txt')
    return target


if __name__ == '__main__':
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('source',type=Path)
    parser.add_argument('output',type=Path)
    args=parser.parse_args()
    args.output.mkdir(parents=True, exist_ok=True)
    if args.source.name.endswith(('-AW-train.zip', '-AW-train-pbrfix.zip')):
        print(patch_pbr_shadow(args.source, args.output))
    else:
        print(build(args.source,args.output))
