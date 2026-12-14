uniform usampler2D omiyaFixedRoundMaps;

vec3 omiyaBodyOcclusion(int mode,vec3 source,vec3 endpoint,vec3 normal) {
    int body=mode>>9;
    float hull=1.;
    if ((mode&16)!=0) hull=omiyaLampShell(omiyaGrid0,omiyaShell0,source,endpoint,normal,true,0);
    if (hull>0. && (mode&32)!=0) hull*=omiyaLampShell(omiyaGrid1,omiyaShell1,source,endpoint,normal,true,1);
#ifdef OMIYA_PACKED_HULLS
    if (hull>0. && (mode&64)!=0) hull*=omiyaExtraTransmission(source,endpoint,normal,true,body);
#endif
    if (hull>0. && (mode&128)!=0) hull*=omiyaDoorTransmission(source,endpoint,(mode&1)!=0 ? -1 : body);
#ifdef OMIYA_BLOCK_LIGHTING_1
    if (hull>0. && (mode&256)!=0) return hull*omiyaGlassTransmission(source,endpoint,body);
#endif
    return vec3(hull);
}

vec3 omiyaLayerTint(uint packedTint) {
    return vec3(uvec3(packedTint,packedTint>>8,packedTint>>16)&255u)/255.;
}

vec3 omiyaRoundStored(ivec2 uv,int face,int sampleIndex,int slot,float facing,float d,float radius) {
    const int side=64;
    ivec2 tileSize=ivec2(6,4)*side;
    int columns=textureSize(omiyaFixedRoundMaps,0).x/tileSize.x;
    ivec2 tile=ivec2(slot%columns,slot/columns)*tileSize;
    int index=uv.x+side*(uv.y+side*(face+6*sampleIndex));
    uvec4 data=texelFetch(omiyaFixedRoundMaps,tile+ivec2(index%tileSize.x,index/tileSize.x),0);
    float normalBias=float(data.z>>24)/1024.;
    if (d>uintBitsToFloat(data.x)+.004+normalBias/max(.2,-facing)) return vec3(0);
    uvec2 depths=uvec2(data.y & 65535u,data.y>>16);
    float scaled=max(d-.004,0.)*(65534./radius);
    if (scaled>float(depths.y) && depths.y!=65535u) return omiyaLayerTint(data.w);
    if (scaled>float(depths.x) && depths.x!=65535u) return omiyaLayerTint(data.z);
    return vec3(1);
}

// Both the live door and the bake sample the centre of the same angular
// texel. Intersect its ray with the receiver plane before testing its depth.
vec3 omiyaRoundCompare(ivec2 uv,int face,int sampleIndex,int slot,vec3 n,float plane,
                       float receiverDistance,float radius,int mode,mat3 lampToWorld,vec3 source) {
    int major=face/2;
    vec2 st=(vec2(uv)+.5)*(2./64.)-1.;
    vec3 dir;
    dir[major]=(face%2==0)?1.:-1.;
    dir[(major+1)%3]=st.x;
    dir[(major+2)%3]=st.y;
    dir=normalize(dir);
    float facing=dot(n,dir);
    float d=facing < -.001 ? clamp(plane/facing,.85*receiverDistance,1.15*receiverDistance) : receiverDistance;
    vec3 path=slot>=0 ? omiyaRoundStored(uv,face,sampleIndex,slot,facing,d,radius) : vec3(1.);
    if (mode==0) return path;
    if (all(equal(path,vec3(0)))) return path;
    vec3 endpoint=source+(lampToWorld*dir)*d;
    if (mode>=16) return path*omiyaBodyOcclusion(mode,source,endpoint,lampToWorld*n);
    if (mode==2) {
        // While a static base is first being baked, retain the same angular
        // filter and trace shells, doors and glass at their current poses.
        vec3 normal=lampToWorld*n;
        float hull=omiyaLampShell(omiyaGrid0,omiyaShell0,source,endpoint,normal,true,0);
        if (hull>0.) hull*=omiyaLampShell(omiyaGrid1,omiyaShell1,source,endpoint,normal,true,1);
#ifdef OMIYA_PACKED_HULLS
        if (hull>0.) hull*=omiyaExtraTransmission(source,endpoint,normal,true);
#endif
        if (hull<=0.) return vec3(0.);
        path*=hull;
#ifdef OMIYA_BLOCK_LIGHTING_1
        path*=omiyaGlassTransmission(source,endpoint);
#endif
    }
    return path*omiyaDoorTransmission(source,endpoint);
}

int omiyaFixedMapStride(float viewDistance) {
    if (OMIYA_MAP_16_DISTANCE > 0 && viewDistance >= float(OMIYA_MAP_16_DISTANCE)) return 4;
    if (OMIYA_MAP_32_DISTANCE > 0 && viewDistance >= float(OMIYA_MAP_32_DISTANCE)) return 2;
    return 1;
}

vec3 omiyaRoundVisibility(int slot,int sampleIndex,vec3 ray,vec3 normal,float d,float radius,
                          int mode,mat3 lampToWorld,vec3 source,float viewDistance) {
    vec3 a=abs(ray);
    int major=a.x>=max(a.y,a.z) ? 0 : (a.y>=a.z ? 1 : 2);
    int face=2*major+int(ray[major]<0.);
    vec2 st=vec2(ray[(major+1)%3],ray[(major+2)%3])/max(1.e-8,a[major]);
    vec2 uv=(st+1.)*32.-.5;
    int stride=omiyaFixedMapStride(viewDistance);
    if (stride>1) {
        ivec2 coarse=ivec2(floor((uv+.5)/float(stride)))*stride+ivec2(stride/2);
        coarse=clamp(coarse,ivec2(0),ivec2(63));
        return omiyaRoundCompare(coarse,face,sampleIndex,slot,normal,dot(normal,ray),d,radius,
                                 mode,lampToWorld,source);
    }
    ivec2 base=ivec2(floor(uv));
    ivec2 lo=clamp(base,ivec2(0),ivec2(63)), hi=clamp(base+1,ivec2(0),ivec2(63));
    vec2 w=fract(uv);
    float plane=dot(normal,ray);
    // Keep the common settled case on its four independent atlas reads.
    if (mode==0) {
        vec3 a=omiyaRoundCompare(lo,face,sampleIndex,slot,normal,plane,d,radius,0,lampToWorld,source);
        vec3 b=omiyaRoundCompare(ivec2(hi.x,lo.y),face,sampleIndex,slot,normal,plane,d,radius,0,lampToWorld,source);
        vec3 c=omiyaRoundCompare(ivec2(lo.x,hi.y),face,sampleIndex,slot,normal,plane,d,radius,0,lampToWorld,source);
        vec3 e=omiyaRoundCompare(hi,face,sampleIndex,slot,normal,plane,d,radius,0,lampToWorld,source);
        return mix(mix(a,b,w.x),mix(c,e,w.x),w.y);
    }
    vec3 result=vec3(0.);
    for (int j=0;j<4;++j) {
        ivec2 uv=ivec2((j&1)!=0?hi.x:lo.x,(j&2)!=0?hi.y:lo.y);
        float weight=((j&1)!=0?w.x:1.-w.x)*((j&2)!=0?w.y:1.-w.y);
        result+=weight*omiyaRoundCompare(uv,face,sampleIndex,slot,normal,plane,d,radius,mode,lampToWorld,source);
    }
    return result;
}

float omiyaSurfaceLight(int slot,vec3 p,vec3 n) {
    vec3 a=abs(n);
    int axis=a.x>=max(a.y,a.z) ? 0 : (a.y>=a.z ? 1 : 2);
    int u=(axis+1)%3,v=(axis+2)%3;
    if(max(a[u],a[v])>.0004) return -1.;
    int side=axis*2+int(n[axis]<0.);
    int columns=textureSize(omiyaFixedRoundMaps,0).x/384;
    ivec2 tile=ivec2(slot%columns,slot/columns)*ivec2(384,256);
    ivec2 header=tile+ivec2(4*side,0);
    uint tag=texelFetch(omiyaFixedRoundMaps,header,0).w;
    if((tag&0xffff0000u)!=0xa5310000u) return -1.;
    float depth=uintBitsToFloat(texelFetch(omiyaFixedRoundMaps,header+ivec2(1,0),0).w);
    if(abs(p[axis]-depth)>.00045) return -1.;
    u=int(tag&3u);v=3-axis-u;
    vec2 start=uintBitsToFloat(uvec2(texelFetch(omiyaFixedRoundMaps,header+ivec2(2,0),0).w,
                                     texelFetch(omiyaFixedRoundMaps,header+ivec2(3,0),0).w));
    vec2 uv=(vec2(p[u],p[v])-start)*32.;
    if(any(lessThan(uv,vec2(0)))||any(greaterThanEqual(uv,vec2(383,83)))) return -1.;
    ivec2 base=tile+ivec2(0,4+84*int((tag>>4)&3u))+ivec2(uv);
    uvec4 bits=uvec4(texelFetch(omiyaFixedRoundMaps,base,0).w,texelFetch(omiyaFixedRoundMaps,base+ivec2(1,0),0).w,
                     texelFetch(omiyaFixedRoundMaps,base+ivec2(0,1),0).w,texelFetch(omiyaFixedRoundMaps,base+ivec2(1),0).w);
    if((bits.x&bits.y&bits.z&bits.w&0x80000000u)==0u) return -1.;
    vec4 values=uintBitsToFloat(bits&0x7fffffffu);
    // Preserve high-contrast silhouette detail and thin shadow edges.
    if(max(max(values.x,values.y),max(values.z,values.w))-min(min(values.x,values.y),min(values.z,values.w))>.015) return -1.;
    vec2 f=fract(uv);
    return mix(mix(values.x,values.y,f.x),mix(values.z,values.w,f.x),f.y);
}

vec3 omiyaFixedDisk(vec4 lamp,vec4 colour,vec4 beam,vec3 p,vec3 normal,vec4 metadata,int mode,vec2 rectHalfSize) {
    // A unit tangent is the original lamp range. The tangent length scales
    // the falloff distance together with the geometric range sent in lamp.w.
    float inverseRangeScale=inversesqrt(dot(metadata.xyz,metadata.xyz));
    vec3 z=normalize(beam.xyz), x=metadata.xyz*inverseRangeScale, y=cross(z,x);
    mat3 lampToWorld=mat3(x,y,z), worldToLamp=transpose(lampToWorld);
    vec3 end=worldToLamp*(p-lamp.xyz), n=worldToLamp*normal;
    float offset=.70710678*max(0.,length(beam.xyz)-1.);
    bool rectangular=rectHalfSize.x>0.;
    // All samples lie on z=0. Reject only when even the most
    // favourable point of the emitter is behind the receiver.
    float maxOffset=rectangular ? .5*dot(abs(n.xy),rectHalfSize) : offset*max(abs(n.x),abs(n.y));
    if(dot(n,end)>maxOffset+.0001) return vec3(0.);
    if(beam.w>=0. && end.z<=0.) return vec3(0.);
    if (rectangular) lamp.w-=.5*length(rectHalfSize);
    float viewDistance=length(p);
    int sampleCount=omiyaAreaSampleCount(viewDistance);
    int slot=-3-int(metadata.w);
#ifdef OMIYA_SURFACE_DOORS
    if(mode==1) {
        float reach=rectangular ? .5*length(rectHalfSize) : offset;
        // Bounds include shifted source samples, snapped angular texels and
        // the receiver-plane distance clamp, even at the coarsest 16x16 LOD.
        if (!omiyaDoorNearPath(lamp.xyz,p-lamp.xyz,reach+.45*(length(end)+reach)+.015)) mode=0;
    }
#endif
    if (slot>=0 && mode==0 && sampleCount==4 && omiyaFixedMapStride(viewDistance)==1) {
        float cached=omiyaSurfaceLight(slot,end,n);
        if(cached>=0.) return cached*colour.rgb*colour.w*omiyaVisibility(lamp.xyz,p);
    }
    vec3 light=vec3(0);
    for (int i=0;i<4;++i) {
        bool useSample=sampleCount==1 ? i==0 :
                sampleCount==2 ? (rectangular ? (i==0 || i==3) : i<2) : true;
        if (!useSample) continue;
        // Reuse the same authored emitter sample as the fixed direction map.
        vec2 source=rectangular ? rectHalfSize*vec2((i&1)==0?-.5:.5,(i&2)==0?-.5:.5) :
                vec2(i==0?offset:i==1?-offset:0.,i==2?offset:i==3?-offset:0.);
        vec3 ray=end-vec3(source,0.);
        float d=length(ray);
        if (d>=lamp.w) continue;
        vec3 dir=ray/max(.001,d);
        float incidence=max(0.,-dot(n,dir))*smoothstep(beam.w,1.,dir.z);
        if (incidence<=0.) continue;
        float tail=1.-smoothstep(0.,1.,d/lamp.w);
        vec3 transmission=vec3(1.);
        if (slot>=0 || mode!=0)
            transmission=omiyaRoundVisibility(slot,i,ray,n,d,lamp.w,mode,lampToWorld,
                    lamp.xyz+lampToWorld*vec3(source,0.),viewDistance);
        float falloffDistance=d*inverseRangeScale;
        light+=transmission*(incidence*tail*tail/(1.+.4*falloffDistance*falloffDistance));
    }
    if (all(equal(light,vec3(0)))) return vec3(0.);
    return light/float(sampleCount)*colour.rgb*colour.w*omiyaVisibility(lamp.xyz,p);
}
