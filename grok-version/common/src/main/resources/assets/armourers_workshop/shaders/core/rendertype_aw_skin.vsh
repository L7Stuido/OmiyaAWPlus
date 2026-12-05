#version 150

#moj_import <light.glsl>
#moj_import <fog.glsl>

in vec3 Position;
in vec4 Color;
in vec2 UV0;
in ivec2 UV1;
in ivec2 UV2;
in vec3 Normal;

uniform sampler2D Sampler1;
uniform sampler2D Sampler2;

uniform mat4 ModelViewMat;
uniform mat4 ProjMat;
uniform int FogShape;

uniform vec3 Light0_Direction;
uniform vec3 Light1_Direction;

uniform int aw_MatrixFlags;
uniform mat4 aw_ModelViewMatrix;
uniform mat3 aw_NormalMatrix;
uniform mat4 aw_TextureMatrix;
uniform mat4 aw_OverlayTextureMatrix;
uniform mat4 aw_LightmapTextureMatrix;
uniform vec4 aw_ColorModulator;

out float vertexDistance;
out vec4 vertexColor;
out vec4 lightMapColor;
out vec4 overlayColor;
out vec2 texCoord0;

void main() {
    vec4 viewPos;
    vec3 viewNormal;
    vec4 tint;
    vec2 uv0;
    ivec2 uv1;
    ivec2 uv2;
    if ((aw_MatrixFlags & 0x01) != 0) {
        viewPos = aw_ModelViewMatrix * vec4(Position, 1.0);
        viewNormal = aw_NormalMatrix * Normal;
        if ((aw_MatrixFlags & 0x02) != 0) {
            viewNormal = normalize(viewNormal);
        }
        tint = aw_ColorModulator * Color;
        uv0 = vec2(aw_TextureMatrix * vec4(UV0, 1.0, 1.0));
        uv1 = ivec2(aw_OverlayTextureMatrix * vec4(UV1, 1.0, 1.0));
        uv2 = ivec2(aw_LightmapTextureMatrix * vec4(UV2, 1.0, 1.0));
    } else {
        viewPos = ModelViewMat * vec4(Position, 1.0);
        viewNormal = Normal;
        tint = Color;
        uv0 = UV0;
        uv1 = UV1;
        uv2 = UV2;
    }
    gl_Position = ProjMat * viewPos;
    vertexDistance = fog_distance(viewPos.xyz, FogShape);
    vertexColor = minecraft_mix_light(Light0_Direction, Light1_Direction, viewNormal, tint);
    lightMapColor = texelFetch(Sampler2, uv2 / 16, 0);
    overlayColor = texelFetch(Sampler1, uv1, 0);
    texCoord0 = uv0;
}
