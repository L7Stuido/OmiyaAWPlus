// Both poses are relative to the current camera. Reproject only a surface
// inside the cabin, never the whole view ray through a window.
float omiyaSurfaceMotion(mat4 curr,mat4 prev,vec3 eye,vec3 end) {
    if (prev[3].w<.5 || curr[3].w<.5) return 0.;
    vec3 here=(curr*vec4(end,1.)).xyz;
    vec3 old=(prev*vec4(end,1.)).xyz;
    vec3 center=vec3(0.,1.35,0.);
    vec3 extent=vec3(1.8,2.1,7.);
    if (any(greaterThan(abs(here-center),extent)) && any(greaterThan(abs(old-center),extent))) return 0.;
    vec3 delta=inverse(mat3(prev))*(here-old);
    float scale=.5*scaledViewSize.y*abs(gbufferProjection[1][1])/max(.7,length(end-eye));
    return smoothstep(.45,3.0,length(delta)*scale);
}
float omiyaHistoryMotion(vec3 eye,vec3 end) {
    return max(omiyaSurfaceMotion(omiyaCabin0,omiyaPrevious0,eye,end),
               omiyaSurfaceMotion(omiyaCabin1,omiyaPrevious1,eye,end));
}
