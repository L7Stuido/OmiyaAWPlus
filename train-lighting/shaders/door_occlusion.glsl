// Doors supplies the same meshes, UVs and animated poses as its block renderer.
uniform usampler2D omiyaDoors;
uniform usampler2D omiyaDoorMeshes;
uniform int omiyaDoorCount;

uvec4 omiyaDoorFetch(usampler2D table, int width, int i) {
    return texelFetch(table, ivec2(i % width, i / width), 0);
}

bool omiyaDoorBounds(vec3 a, vec3 d, vec3 lo, vec3 hi) {
    // Handle rays parallel to a face, including thin/planar model elements.
    vec3 inv = mix(vec3(-1), vec3(1), greaterThanEqual(d,vec3(0))) / max(abs(d),vec3(1e-12));
    vec3 t0 = (lo - .0001 - a) * inv, t1 = (hi + .0001 - a) * inv;
    vec3 nearT = min(t0,t1), farT = max(t0,t1);
    return max(0.,max(nearT.x,max(nearT.y,nearT.z))) <= min(1.,min(farT.x,min(farT.y,farT.z)));
}

#define OMIYA_SURFACE_DOORS
bool omiyaDoorNearPath(vec3 source,vec3 ray,float padding) {
    int width=textureSize(omiyaDoors,0).x,header=0;
    for(int i=0;i<omiyaDoorCount;i++) {
        uvec4 h=omiyaDoorFetch(omiyaDoors,width,header);
        vec3 hi=uintBitsToFloat(omiyaDoorFetch(omiyaDoors,width,header+1).xyz);
        if(omiyaDoorBounds(source,ray,uintBitsToFloat(h.xyz)-padding,hi+padding)) return true;
        header+=2+6*int(h.w);
    }
    return false;
}

float omiyaDoorTriangle(vec3 a, vec3 d, int k, int width) {
    uvec4 first = omiyaDoorFetch(omiyaDoorMeshes,width,k);
    vec4 e1 = uintBitsToFloat(omiyaDoorFetch(omiyaDoorMeshes,width,k+1));
    vec4 e2 = uintBitsToFloat(omiyaDoorFetch(omiyaDoorMeshes,width,k+2));
    vec3 p = cross(d,e2.xyz);
    float det = dot(e1.xyz,p);
    if (abs(det) <= 1e-7*length(e1.xyz)*length(p)) return 0.;
    vec3 rel = a - uintBitsToFloat(first.xyz);
    float u = dot(rel,p)/det;
    vec3 q = cross(rel,e1.xyz);
    float v = dot(d,q)/det, t = dot(e2.xyz,q)/det;
    if (min(u,v)<0. || u+v>1. || t<=0. || t>=1.) return 0.;
    if (first.w==0u) return 1.; // fully opaque texture
    vec4 uvEdges = uintBitsToFloat(omiyaDoorFetch(omiyaDoorMeshes,width,k+3));
    vec2 uv = vec2(e1.w,e2.w) + u*uvEdges.xy + v*uvEdges.zw;
    uvec4 mat = omiyaDoorFetch(omiyaDoorMeshes,width,int(first.w));
    ivec2 size = ivec2(mat.xy);
    ivec2 pixel = ivec2(floor(uv*vec2(size)));
    pixel = mat.w!=0u ? clamp(pixel,ivec2(0),size-1) : (pixel%size+size)%size;
    int i = pixel.x+pixel.y*size.x;
    uvec4 packedAlpha = omiyaDoorFetch(omiyaDoorMeshes,width,int(mat.z)+(i>>4));
    return float((packedAlpha[(i>>2)&3] >> uint((i&3)*8)) & 255u)/255.;
}

// A cell contains every triangle whose projection touches this 2x2 footprint.
// Transforming the ray with the actual pose keeps cutout and glass edges continuous.
float omiyaDoorGridOpacity(vec3 origin,vec3 ray,int grid,int width) {
    uvec4 lower=omiyaDoorFetch(omiyaDoorMeshes,width,grid);
    uvec4 upper=omiyaDoorFetch(omiyaDoorMeshes,width,grid+1);
    vec3 lo=uintBitsToFloat(lower.xyz),hi=uintBitsToFloat(upper.xyz);
    int axis=int(lower.w),u=(axis+1)%3,v=(axis+2)%3,side=int(upper.w);
    vec2 interval=vec2(0,1);
    if (abs(ray[axis])>1e-12) {
        vec2 ends=(vec2(lo[axis],hi[axis])-origin[axis])/ray[axis];
        interval=vec2(max(0.,min(ends.x,ends.y)),min(1.,max(ends.x,ends.y)));
        if (interval.x>interval.y) return 0.;
    } else if (origin[axis]<lo[axis] || origin[axis]>hi[axis]) return 0.;
    vec2 inv=vec2(side)/(vec2(hi[u],hi[v])-vec2(lo[u],lo[v]));
    vec2 start=vec2(origin[u]-lo[u],origin[v]-lo[v]),delta=vec2(ray[u],ray[v]);
    ivec2 first=ivec2(clamp((start+interval.x*delta)*inv,vec2(0),vec2(side-1)));
    ivec2 last=ivec2(clamp((start+interval.y*delta)*inv,vec2(0),vec2(side-1)));
    if(any(greaterThan(abs(first-last),ivec2(1)))) return -1.;
    ivec2 cell=min(first,last);
    uvec4 entry=omiyaDoorFetch(omiyaDoorMeshes,width,grid+2+cell.x+side*cell.y);
    int count=int(entry.y);
    if(count<0) return -1.;
    float opacity=0.;
    for(int i=0;i<count;i+=4) {
        uvec4 tris=omiyaDoorFetch(omiyaDoorMeshes,width,int(entry.x)+(i>>2));
        for(int j=0;j<min(4,count-i);j++) {
            opacity=max(opacity,omiyaDoorTriangle(origin,ray,int(tris[j]),width));
            if(opacity>=1.) return 1.;
        }
    }
    return opacity;
}

float omiyaDoorTransmission(vec3 lamp, vec3 receiver,int bakedBody) {
    if (omiyaDoorCount==0) return 1.;
    vec3 ray=receiver-lamp;
    float len=length(ray);
    if (len<=.006) return 1.;
    vec3 a=lamp+.002*ray/len, d=ray*(1.-.006/len);
    int width=textureSize(omiyaDoors,0).x, meshWidth=textureSize(omiyaDoorMeshes,0).x;
    float transmission=1.;
    int header=0;
    for (int door=0; door<omiyaDoorCount; ++door) {
        uvec4 h=omiyaDoorFetch(omiyaDoors,width,header);
        uvec4 hi=omiyaDoorFetch(omiyaDoors,width,header+1);
        int nodes=int(h.w);
        if (int(hi.w)!=bakedBody
#ifdef OMIYA_INDEPENDENT_BODIES
            && omiyaPathIncludesOwner(int(hi.w))
#endif
            && omiyaDoorBounds(a,d,uintBitsToFloat(h.xyz),uintBitsToFloat(hi.xyz))) {
            float opacity=0.;
            for (int i=0;i<nodes;++i) {
                int k=header+2+6*i;
                uvec4 lo=omiyaDoorFetch(omiyaDoors,width,k), top=omiyaDoorFetch(omiyaDoors,width,k+1);
                if (!omiyaDoorBounds(a,d,uintBitsToFloat(lo.xyz),uintBitsToFloat(top.xyz))) continue;
                mat4 inv=mat4(uintBitsToFloat(omiyaDoorFetch(omiyaDoors,width,k+2)),
                              uintBitsToFloat(omiyaDoorFetch(omiyaDoors,width,k+3)),
                              uintBitsToFloat(omiyaDoorFetch(omiyaDoors,width,k+4)),
                              uintBitsToFloat(omiyaDoorFetch(omiyaDoors,width,k+5)));
                vec3 orig=(inv*vec4(a,1.)).xyz, dir=mat3(inv)*d;
                uvec4 index=omiyaDoorFetch(omiyaDoorMeshes,meshWidth,int(lo.w)+2);
                int grid=int(index.y);
                if(index.z==1u) {
                    vec3 boxLo=uintBitsToFloat(omiyaDoorFetch(omiyaDoorMeshes,meshWidth,grid).xyz);
                    vec3 boxHi=uintBitsToFloat(omiyaDoorFetch(omiyaDoorMeshes,meshWidth,grid+1).xyz);
                    vec3 end=orig+dir;
                    bool outside=any(lessThan(min(orig,end),boxLo-.0003)) || any(greaterThan(max(orig,end),boxHi+.0003));
                    if(outside && omiyaDoorBounds(orig,dir,boxLo+.0004,boxHi-.0004)) return 0.;
                } else if(grid!=0) {
                    float cached=omiyaDoorGridOpacity(orig,dir,grid,meshWidth);
                    if(cached>=1.) return 0.;
                    if(cached>=0.) { opacity=max(opacity,cached); continue; }
                }
                int branch=0;
                while (branch<int(top.w)) {
                    int leaf=int(lo.w)+branch*3;
                    uvec4 lower=omiyaDoorFetch(omiyaDoorMeshes,meshWidth,leaf);
                    uvec4 upper=omiyaDoorFetch(omiyaDoorMeshes,meshWidth,leaf+1);
                    if (!omiyaDoorBounds(orig,dir,uintBitsToFloat(lower.xyz),uintBitsToFloat(upper.xyz))) {
                        branch=int(lower.w);
                        continue;
                    }
                    ++branch;
                    if (upper.w==0u) continue;
                    int tri=int(omiyaDoorFetch(omiyaDoorMeshes,meshWidth,leaf+2).x);
                    for (int j=0;j<int(upper.w);++j) {
                        opacity=max(opacity,omiyaDoorTriangle(orig,dir,tri+4*j,meshWidth));
                        if (opacity>=1.) return 0.;
                    }
                }
            }
            // A pane is usually modelled with two skins. Attenuate once per door.
            transmission*=1.-opacity;
        }
        header+=2+6*nodes;
    }
    return transmission;
}

float omiyaDoorTransmission(vec3 lamp,vec3 receiver) {
    return omiyaDoorTransmission(lamp,receiver,-1);
}
