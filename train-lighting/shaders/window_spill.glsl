uniform sampler3D omiyaWindowsTex;
#define OMIYA_WINDOW_SPILL
vec3 omiyaWindows(mat4 basis, vec3 receiver, vec3 normal) {
    if (basis[3].w < .5) return vec3(0);
    vec3 p=(basis*vec4(receiver,1)).xyz;
    vec3 uv=(p+vec3(8,3,9))/vec3(16,4.5,18);
    if(any(lessThanEqual(uv,vec3(0))) || any(greaterThanEqual(uv,vec3(1)))) return vec3(0);
    vec3 n=normalize(transpose(inverse(mat3(basis)))*normal);
    return textureLod(omiyaWindowsTex,uv,0).rgb*smoothstep(.2,.9,n.y);
}

