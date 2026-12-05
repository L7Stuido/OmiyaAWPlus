#version 150
in vec3 Position;
uniform mat4 BeamTransform;
out vec3 localPos;
void main() {
    localPos=Position;
    gl_Position=BeamTransform*vec4(Position,1.);
}
