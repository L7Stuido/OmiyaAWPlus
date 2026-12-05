#version 150
in vec3 localPos;
uniform vec3 BeamColor;
uniform float Strength;
out vec4 fragColor;
void main() {
    float z=abs(localPos.z);
    float width=mix(.32,.96,smoothstep(0.,.84,z));
    float radial=dot(localPos.xy,localPos.xy)/(width*width);
    float density=exp(-3.8*radial)*(1.-smoothstep(.54,1.,radial))*
                  (1.-smoothstep(.18,1.,z))*(1.-smoothstep(.82,1.,dot(localPos,localPos)));
    if (density<=0.) discard;
    fragColor=vec4(BeamColor,density*Strength);
}
