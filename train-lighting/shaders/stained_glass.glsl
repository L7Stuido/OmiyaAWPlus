// Each material part owns the union of its collision/outline boxes. Its RGB filter
// applies once when a light-to-receiver segment passes through that union.
uniform usampler2D omiyaGlass;
uniform int omiyaGlassCount;

uvec4 omiyaGlassRead(int i,int width) {
    return texelFetch(omiyaGlass,ivec2(i%width,i/width),0);
}

bool omiyaGlassHit(vec3 start,vec3 ray,vec3 low,vec3 high,vec2 interval) {
    bvec3 parallel=lessThan(abs(ray),vec3(1e-8));
    if (any(bvec3(parallel.x && (start.x<low.x || start.x>=high.x),
                  parallel.y && (start.y<low.y || start.y>=high.y),
                  parallel.z && (start.z<low.z || start.z>=high.z)))) return false;
    vec3 divisor=mix(ray,vec3(1.),parallel);
    vec3 a=(low-start)/divisor,b=(high-start)/divisor;
    vec3 enter=mix(min(a,b),vec3(-1e30),parallel);
    vec3 exitT=mix(max(a,b),vec3(1e30),parallel);
    return max(interval.x,max(enter.x,max(enter.y,enter.z))) <
           min(interval.y,min(exitT.x,min(exitT.y,exitT.z)));
}

vec3 omiyaGlassTransmission(vec3 source,vec3 receiver,int bakedBody) {
    if (omiyaGlassCount==0) return vec3(1.);
    vec3 ray=receiver-source;
    float len=length(ray);
    if (len<=.006) return vec3(1.);
    vec2 t=vec2(.002/len,1.-.004/len);
    vec3 transmission=vec3(1.);
    int width=textureSize(omiyaGlass,0).x, header=0;
    for (int group=0;group<omiyaGlassCount;group+=8) {
        uvec4 low=omiyaGlassRead(header,width),high=omiyaGlassRead(header+1,width);
        int part=header+2;
        header=int(low.w);
        if (!omiyaGlassHit(source,ray,uintBitsToFloat(low.xyz)-.0001,uintBitsToFloat(high.xyz)+.0001,t)) continue;
        for(int j=0;j<int(high.w);++j) {
            int k=part;
            uvec4 lo=omiyaGlassRead(k,width), hi=omiyaGlassRead(k+1,width);
            part+=7+int(lo.w)*2;
            if (int(hi.w)==bakedBody) continue;
#ifdef OMIYA_INDEPENDENT_BODIES
            if (!omiyaPathIncludesOwner(int(hi.w))) continue;
#endif
            if (!omiyaGlassHit(source,ray,uintBitsToFloat(lo.xyz)-.0001,uintBitsToFloat(hi.xyz)+.0001,t)) continue;
            mat4 toBlock=mat4(uintBitsToFloat(omiyaGlassRead(k+3,width)),uintBitsToFloat(omiyaGlassRead(k+4,width)),
                              uintBitsToFloat(omiyaGlassRead(k+5,width)),uintBitsToFloat(omiyaGlassRead(k+6,width)));
            vec3 start=(toBlock*vec4(source,1.)).xyz,delta=mat3(toBlock)*ray;
            for(int box=k+7;box<part;box+=2) {
                if(omiyaGlassHit(start,delta,uintBitsToFloat(omiyaGlassRead(box,width).xyz),
                                            uintBitsToFloat(omiyaGlassRead(box+1,width).xyz),t)) {
                    transmission*=uintBitsToFloat(omiyaGlassRead(k+2,width).xyz);
                    break;
                }
            }
        }
    }
    return transmission;
}

vec3 omiyaGlassTransmission(vec3 source,vec3 receiver) {
    return omiyaGlassTransmission(source,receiver,-1);
}
