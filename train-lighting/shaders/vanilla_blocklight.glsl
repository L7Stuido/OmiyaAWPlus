uniform sampler2D omiyaLights;
uniform int omiyaLightCount;
#ifdef OMIYA_WORLD_LIGHT_COUNT
uniform int omiyaWorldLightCount;
#else
// Earlier clients place every sampled world source in the shared table.
#define omiyaWorldLightCount omiyaLightCount
#endif
#ifndef OMIYA_WORLD_LIGHTING
// Native light is never replaced in the body-only profile.
#define omiyaHasWorldLight false
#else
#define omiyaHasWorldLight (omiyaWorldLightCount>0)
#endif
// Omiya spatial lookup

vec4 omiyaLightTexel(int i,int width) {
    return texelFetch(omiyaLights,ivec2(i%width,i/width),0);
}

float omiyaNativeBlocklightShare(vec3 p,float blocklight) {
    if (!omiyaHasWorldLight || blocklight<=0.) return 0.;
    int width=textureSize(omiyaLights,0).x;
    float share=0.;
    vec3 tablePos=p+omiyaTableOffset;
    OmiyaLightGroups groups=omiyaGroups(tablePos,width);
    int start,candidates;
    while(omiyaNextGroup(groups,width,start,candidates)) {
        int header=start/16*50;
        vec4 lo=omiyaLightTexel(header,width);
        int mask=int(lo.w)&candidates;
        if(mask==0 || any(lessThan(tablePos,lo.xyz)) || any(greaterThan(tablePos,omiyaLightTexel(header+1,width).xyz))) continue;
        for(int j=0;j<min(16,omiyaLightCount-start);++j) {
            if((mask&(1<<j))==0) continue;
            vec4 lamp=omiyaLightTexel(header+2+j*3,width);
            lamp.xyz-=omiyaTableOffset;
            vec3 delta=abs(lamp.xyz-p);
            float d=length(delta);
            if(d>=lamp.w) continue;
            // Vanilla takes the maximum propagated block level. A brighter,
            // untracked neighbouring source still owns its part of the lightmap.
            float level=round(lamp.w/.55);
            float expected=clamp((level+.5-dot(delta,vec3(1.)))/15.,0.,1.);
            float edge=1.-smoothstep(.75*lamp.w,lamp.w,d);
#ifdef OMIYA_WORLD_LIGHT_COUNT
            float beamTag=omiyaLightTexel(header+4+j*3,width).w;
            if (beamTag<=-2.) edge*=clamp(-2.-beamTag,0.,1.);
#endif
            share=max(share,edge*min(1.,expected/max(blocklight,1./15.)));
            if (share==1.) return share;
        }
    }
    return share;
}
