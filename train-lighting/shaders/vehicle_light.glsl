// The input position is camera relative in world axes. Static transport and
// mounted lamp transport stay in the bus frame, including the window spill.
uniform sampler3D omiyaCabinFields;
uniform sampler2D omiyaCabinTable;
uniform int omiyaCabinCount;
uniform sampler2D omiyaLights;
uniform int omiyaLightCount;
uniform int omiyaProjectionCount;
uniform vec3 omiyaFieldCamera;
#ifdef OMIYA_INDEPENDENT_BODIES
uniform int omiyaLightOwnerBase;
#endif

float omiyaVisibility(vec3 origin, vec3 destination) {
    // Depth is a single camera view. Use it only as a soft contact term;
    // transparent surfaces and off-screen blockers need the 3D geometry.
    float occlusion = 0.;
    for (int i=1; i<=2; ++i) {
        vec3 p = mix(origin,destination,float(i)/3.0);
        vec4 projected = gbufferProjection * (gbufferModelView * vec4(p,1.0));
        if (projected.w <= 0.0) continue;
        vec3 uv = projected.xyz/projected.w*.5+.5;
        vec2 depthUv = uv.xy;
#ifdef AW_CONTACT_UV
        // The depth buffer was rasterized with this frame's projection jitter.
        depthUv = AW_CONTACT_UV(depthUv);
#endif
        if (any(lessThan(depthUv,vec2(0.0))) || any(greaterThanEqual(depthUv,vec2(1.0)))) continue;
        float depth = AW_DEPTH_AT(depthUv);
#if defined(OMIYA_INDEPENDENT_BODIES) && defined(AW_CONTACT_OWNER)
        if (!omiyaPathIncludesOwner(AW_CONTACT_OWNER(depthUv))) continue;
#endif
        // A screen-visible object in the small depth interval near the ray.
        vec4 surface = gbufferProjectionInverse * vec4(uv.xy*2.0-1.0,depth*2.0-1.0,1.0);
        float difference = projected.w + surface.z/surface.w;
        float nearFace = smoothstep(.08,.28,difference) * (1.-smoothstep(.38,.80,difference));
        vec2 border = min(depthUv,1.-depthUv);
        occlusion += nearFace * smoothstep(0.,.035,min(border.x,border.y));
    }
    return 1.-.22*occlusion;
}

vec3 omiyaBaked(mat4 basis, int tile, vec3 p, vec3 normal) {
    vec3 local = (basis*vec4(p,1.0)).xyz;
    vec3 uv = (local + mat3(basis)*normal*.14 + vec3(5,2,10))/vec3(10,7,20);
    if (any(lessThan(uv,vec3(0.0))) || any(greaterThan(uv,vec3(1.0)))) return vec3(0);
    // A thin opaque wall has opposite receiving hemispheres on its two sides.
    // Each slab stores colour incident on one of the six vehicle-local normals.
    vec3 n = normalize(transpose(inverse(mat3(basis)))*normal);
    vec3 boundary = min(uv,1.-uv)*vec3(20,14,40);
    float edgeFade = smoothstep(0.,1.,min(boundary.x,min(boundary.y,boundary.z)));
    uv = clamp(uv,vec3(.025,.5/14.0,.0125),vec3(.975,1.0-.5/14.0,.9875));
    vec3 light = vec3(0.0);
    ivec3 tileSize=ivec3(20,14,240);
    ivec3 atlasSize=textureSize(omiyaCabinFields,0);
    ivec3 tiles=atlasSize/tileSize;
    ivec3 origin=tileSize*ivec3(tile%tiles.x,(tile/tiles.x)%tiles.y,tile/(tiles.x*tiles.y));
    for (int axis=0; axis<3; ++axis) {
        float slab = float(2*axis) + (n[axis]<0.0 ? 1.0 : 0.0);
        vec3 texel=vec3(uv.xy,(uv.z+slab)/6.0)*vec3(tileSize);
        light += n[axis]*n[axis]*textureLod(omiyaCabinFields,(vec3(origin)+texel)/vec3(atlasSize),0.0).rgb;
    }
    vec3 hull = clamp(local,vec3(-1.55,-.40,-6.5),vec3(1.55,3.1,6.5));
    vec3 outside = local-hull;
    if (dot(outside,outside)>.01 && max(max(light.r,light.g),light.b)>0.) {
        vec3 exitPoint = p-inverse(mat3(basis))*outside;
        light *= mix(1.,omiyaVisibility(exitPoint,p),smoothstep(.1,.5,length(outside)));
    }
    return light*edgeFade;
}

vec4 omiyaCabinData(int offset,int width) {
    return texelFetch(omiyaCabinTable,ivec2(offset%width,offset/width),0);
}

vec3 omiyaCabinLighting(vec3 p,vec3 normal) {
    int width=textureSize(omiyaCabinTable,0).x;
    vec3 result=vec3(0);
    for(int group=0;group<omiyaCabinCount;group+=8) {
        int header=(group/8)*50;
        vec3 groupLo=omiyaCabinData(header,width).xyz;
        vec3 groupHi=omiyaCabinData(header+1,width).xyz;
        if(any(lessThan(p,groupLo))||any(greaterThan(p,groupHi))) continue;
        for(int j=0;j<min(8,omiyaCabinCount-group);++j) {
            int start=header+2+j*6;
            vec4 lo=omiyaCabinData(start,width);
            vec4 hi=omiyaCabinData(start+1,width);
#ifdef OMIYA_INDEPENDENT_BODIES
            if(omiyaReceiverOwnerId!=0 && hi.w!=0. && int(hi.w)!=omiyaReceiverOwnerId) continue;
            omiyaPathOwnerId=int(hi.w)!=0 ? int(hi.w) : omiyaReceiverOwnerId;
#endif
            if(any(lessThan(p,lo.xyz))||any(greaterThan(p,hi.xyz))) continue;
            mat4 basis=mat4(omiyaCabinData(start+2,width),omiyaCabinData(start+3,width),
                            omiyaCabinData(start+4,width),omiyaCabinData(start+5,width));
            result+=omiyaBaked(basis,group+j,p,normal);
#ifdef OMIYA_WINDOW_SPILL
            if(lo.w>.5) result+=omiyaWindows(basis,p,normal);
#endif
        }
    }
    return result;
}

int omiyaAreaSampleCount(float viewDistance) {
    if (OMIYA_AREA_1SAMPLE_DISTANCE > 0 && viewDistance >= float(OMIYA_AREA_1SAMPLE_DISTANCE)) return 1;
    if (OMIYA_AREA_2SAMPLE_DISTANCE > 0 && viewDistance >= float(OMIYA_AREA_2SAMPLE_DISTANCE)) return 2;
    return 4;
}

#ifdef OMIYA_VEHICLE_SHADOW
// The header mask is zero with older light tables. Bounds are inset inside completely empty voxels.
vec4 omiyaClearanceLow;
vec3 omiyaClearanceHigh;
float omiyaLampShell(mat4 grid,sampler3D shell,vec3 source,vec3 p,vec3 normal,bool areaLight,int slot) {
    if(grid[3].w<.5) return 1.;
#ifdef OMIYA_INDEPENDENT_BODIES
    if(!omiyaPathIncludesOwner(slot==0 ? omiyaShellOwner0 : omiyaShellOwner1)) return 1.;
#endif
    // A ray ending on a grazing triangle otherwise visits the receiver's own
    // opaque voxel for a long distance. Offset in its geometric normal.
    vec3 bias = transpose(inverse(mat3(grid)))*normal/vec3(textureSize(shell,0));
    vec3 receiver = p+normal*min(.16,1.02*dot(abs(bias),vec3(1.)));
    vec3 segment = receiver-source;
    float len = length(segment);
    vec3 ray = segment/max(len,.001);
    vec3 origin=source+ray*.008;
    float limit=max(0.,len-.012);
    if(int(omiyaClearanceLow.w)==slot) {
        vec3 start=(grid*vec4(origin,1.)).xyz;
        vec3 stepUV=mat3(grid)*ray;
        if(all(greaterThanEqual(start,omiyaClearanceLow.xyz)) && all(lessThanEqual(start,omiyaClearanceHigh))) {
            vec3 distanceToFace=mix(start-omiyaClearanceLow.xyz,omiyaClearanceHigh-start,greaterThanEqual(stepUV,vec3(0.)));
            vec3 lengths=distanceToFace/max(abs(stepUV),vec3(1e-12));
            float skip=max(0.,min(lengths.x,min(lengths.y,lengths.z)));
            if(skip>=limit) return 1.;
            origin+=ray*skip;
            limit-=skip;
        }
    }
    return omiyaTrace(grid,shell,origin,ray,limit,areaLight,omiyaShellSkipLevel(length(p)));
}

#ifdef OMIYA_PACKED_HULLS
float omiyaExtraTransmission(vec3 source,vec3 p,vec3 normal,bool areaLight,int bakedBody) {
    vec3 rayMin=min(source,p)-.17, rayMax=max(source,p)+.17;
    float transmission=1.;
    for (int part=0;part<omiyaExtraShellCount;part++) {
        int base=part*6;
        uvec4 low=omiyaShellRecord(omiyaExtraShellPoses,base);
        uvec4 top=omiyaShellRecord(omiyaExtraShellPoses,base+1);
        if (int(top.w)==bakedBody) continue;
#ifdef OMIYA_INDEPENDENT_BODIES
        if (!omiyaPathIncludesOwner(int(top.w))) continue;
#endif
        vec3 high=uintBitsToFloat(top.xyz);
        if(any(greaterThan(uintBitsToFloat(low.xyz),rayMax)) || any(lessThan(high,rayMin))) continue;
        ivec3 size=ivec3(omiyaShellRecord(omiyaExtraShellPoses,base+2).xyz);
        mat4 grid=transpose(mat4(uintBitsToFloat(omiyaShellRecord(omiyaExtraShellPoses,base+3)),
                                 uintBitsToFloat(omiyaShellRecord(omiyaExtraShellPoses,base+4)),
                                 uintBitsToFloat(omiyaShellRecord(omiyaExtraShellPoses,base+5)),vec4(0,0,0,1)));
        vec3 bias=transpose(inverse(mat3(grid)))*normal/vec3(size);
        vec3 delta=p+normal*min(.16,1.02*dot(abs(bias),vec3(1.)))-source;
        float len=length(delta);
        vec3 ray=delta/max(len,.001);
        int brickAddress=omiyaShellLodAvailable!=0 ? int(low.w)+(size.x*size.y*size.z+15)/16 : -1;
        transmission*=omiyaTraceHull(grid,omiyaShell0,size,int(low.w),source+.008*ray,ray,
                max(0.,len-.012),areaLight,omiyaShellSkipLevel(length(p)),brickAddress);
        if(transmission==0.) break;
    }
    return transmission;
}
float omiyaExtraTransmission(vec3 source,vec3 p,vec3 normal,bool areaLight) {
    return omiyaExtraTransmission(source,p,normal,areaLight,-1);
}
#endif

// Fixed round lamp lookup
#endif

// Two rotor lobes can use one optical path. Keep their attenuation in separate lanes
// so their contributions are multiplied and accumulated in the original slot order.
vec3 omiyaTransmit(vec3 source,vec3 p,vec3 normal,bool areaLight,inout vec2 power) {
#ifdef OMIYA_VEHICLE_SHADOW
    power*=omiyaLampShell(omiyaGrid0,omiyaShell0,source,p,normal,areaLight,0);
    if(any(greaterThan(power,vec2(0)))) power*=omiyaLampShell(omiyaGrid1,omiyaShell1,source,p,normal,areaLight,1);
#ifdef OMIYA_PACKED_HULLS
    if(any(greaterThan(power,vec2(0)))) power*=omiyaExtraTransmission(source,p,normal,areaLight);
#endif
    if(any(greaterThan(power,vec2(0)))) power*=omiyaDoorTransmission(source,p);
#ifdef OMIYA_BLOCK_LIGHTING_1
    if(any(greaterThan(power,vec2(0)))) return omiyaGlassTransmission(source,p);
#endif
#endif
    return vec3(1.);
}

vec3 omiyaLampSample(vec3 source, vec3 axis, float cone, float radius, float inverseRangeScale,
                     vec3 p, vec3 normal,bool areaLight,float peak) {
    vec3 delta = source-p;
    float d = length(delta);
    vec3 incoming = delta/max(d,.001);
    float incidence = max(0.,dot(normal,incoming));
    // A zero-length direction marks a bare bulb. Negative cutoff angles are
    // valid for the broad forward lobe of the round lenses.
    float lobe = dot(axis,axis)<.5 ? 1. : smoothstep(cone,1.,dot(axis,-incoming));
    if(incidence*lobe<=0. || d>=radius) return vec3(0.);
    float tail = 1.-smoothstep(0.,1.,d/radius);
    float falloffDistance=d*inverseRangeScale;
    vec2 power=vec2(incidence*lobe*tail*tail/(1.+.4*falloffDistance*falloffDistance));
    // Bound the final contribution before tracing shells, doors and glass.
    if (!areaLight && radius>2.) {
        float upper=peak*power.x;
        if (upper<=.00012) return vec3(0.);
        power*=smoothstep(.00012,.00036,upper);
    }
    vec3 tint=omiyaTransmit(source,p,normal,areaLight,power);
    return power.x*tint;
}

vec3 omiyaDirect(vec4 lamp, vec4 colour, vec4 beam, vec3 p, vec3 normal) {
    float axisLength = length(beam.xyz);
    vec3 axis = beam.xyz/max(axisLength,.001);
    float lensRadius = max(0.,axisLength-1.);
    vec3 light;
    if(lensRadius>.001) {
        // Reduce emitter samples only after the receiver reaches the selected LOD distance.
        vec3 tangent = normalize(cross(axis,abs(axis.y)<.9 ? vec3(0,1,0) : vec3(1,0,0)));
        vec3 x = tangent*(.707107*lensRadius);
        vec3 y = cross(axis,x);
        int sampleCount=omiyaAreaSampleCount(length(p));
        light=vec3(0.);
        for (int i=0;i<4;++i) {
            if (i>=sampleCount) continue;
            vec3 offset=sampleCount==1 ? vec3(0.) : (i<2 ? x : y);
            if (sampleCount!=1 && (i&1)!=0) offset=-offset;
            light+=omiyaLampSample(lamp.xyz+offset,axis,beam.w,lamp.w,1.,p,normal,true,0.);
        }
        light/=float(sampleCount);
    } else {
        // LightTable encodes a variable point beam as .25 / (1 + rangeScale).
        float inverseRangeScale = axisLength>0. && axisLength<.25 ? axisLength/(.25-axisLength) : 1.;
        float peak=max(colour.r,max(colour.g,colour.b))*colour.w;
        light = omiyaLampSample(lamp.xyz,axis,beam.w,lamp.w,inverseRangeScale,p,normal,false,peak);
    }
    if (all(equal(light,vec3(0)))) return vec3(0.);
    return colour.rgb*colour.w*light*omiyaVisibility(lamp.xyz,p);
}

void omiyaRotorPair(vec4 lamp,vec4 colour,vec4 beam,vec3 p,vec3 normal,inout vec3 light) {
    vec3 delta=lamp.xyz-p;
    float d=length(delta);
    vec3 incoming=delta/max(d,.001);
    float incidence=max(0.,dot(normal,incoming));
    if (incidence==0. || d>=lamp.w) return;
    float axisLength=length(beam.xyz);
    vec3 axis=beam.xyz/max(axisLength,.001);
    float cosine=dot(axis,-incoming);
    vec2 lobes=dot(axis,axis)<.5 ? vec2(1.) : smoothstep(vec2(beam.w),vec2(1.),vec2(cosine,-cosine));
    if (all(equal(lobes,vec2(0)))) return;
    float inverseRangeScale=axisLength>0. && axisLength<.25 ? axisLength/(.25-axisLength) : 1.;
    float tail=1.-smoothstep(0.,1.,d/lamp.w);
    float falloffDistance=d*inverseRangeScale;
    vec2 power=incidence*lobes*tail*tail/(1.+.4*falloffDistance*falloffDistance);
    vec3 tint=omiyaTransmit(lamp.xyz,p,normal,false,power);
    if (all(equal(power,vec2(0))) || all(equal(tint,vec3(0)))) return;
    float visible=omiyaVisibility(lamp.xyz,p);
    light+=colour.rgb*colour.w*(power.x*tint)*visible;
    light+=colour.rgb*colour.w*(power.y*tint)*visible;
}

// WorldLightField packs two 8x4x8 rings at the end of the RGB cabin atlas.
// The one-block apron keeps filtering local even at a wrapped section boundary.
vec3 omiyaStationLight(vec3 p,vec3 normal) {
#ifdef OMIYA_WORLD_LIGHTING
    if (omiyaFieldCamera.x<0.) return vec3(0.);
#ifdef OMIYA_INDEPENDENT_BODIES
    if (omiyaReceiverOwnerId==0) return vec3(0.);
#else
    // Shared-body mode has no owner image. Limit the field to cabin bounds.
    bool nearCabin=false;
    int width=textureSize(omiyaCabinTable,0).x;
    for(int i=0;i<omiyaCabinCount;i++) {
        int base=(i/8)*50+2+(i%8)*6;
        if(all(greaterThanEqual(p,omiyaCabinData(base,width).xyz)) &&
           all(lessThanEqual(p,omiyaCabinData(base+1,width).xyz))) {nearCabin=true; break;}
    }
    if (!nearCabin) return vec3(0.);
#endif
    vec3 margin=vec3(48.,16.,48.)-abs(p);
    float fade=smoothstep(0.,6.,min(margin.x,min(margin.y,margin.z)));
    if (fade<=0.) return vec3(0.);
    vec3 size=vec3(textureSize(omiyaCabinFields,0));
    if (size.z<528.) return vec3(0.);
    vec3 pos=mod(omiyaFieldCamera+p,vec3(128.,64.,128.));
    vec3 uv=floor(pos/16.)*18.+mod(pos,16.)+1.;
    uv.z+=size.z-288.;
    vec3 strength=textureLod(omiyaCabinFields,uv/size,0.).rgb;
    if (max(strength.x,max(strength.y,strength.z))<=0.) return vec3(0.);
    vec3 incident=(textureLod(omiyaCabinFields,(uv+vec3(0,0,144))/size,0.).rgb*255.-128.)/15.;
    float cosine=dot(normal,incident)/max(.25,length(incident));
    float angular=mix(.35,max(0.,cosine),smoothstep(0.,.75,length(incident)));
    if (angular<=0.) return vec3(0.);
    // One representative path for the entire field, regardless of station size.
    omiyaClearanceLow.w=-1.;
    vec2 power=vec2(angular);
    vec3 tint=omiyaTransmit(p+incident,p,normal,false,power);
    return 4.*strength*strength*power.x*tint*fade;
#else
    return vec3(0.);
#endif
}

uniform sampler3D omiyaWindowAtlas;

// The two sides of each row occupy consecutive 16-slice regions.
float omiyaWindowSpill(vec3 local, float radius, float slot) {
    vec3 uvw=vec3(.5+.5*local.z/(radius-1.5),(abs(local.x)-1.)/6.,-local.y/6.);
    if (any(lessThan(uvw,vec3(0.))) || any(greaterThan(uvw,vec3(1.)))) return 0.;
    vec3 size=vec3(textureSize(omiyaWindowAtlas,0));
    vec3 pixel=uvw*vec3(size.xy-1.,15.)+.5;
    pixel.z+=16.*(2.*slot+step(0.,local.x));
    return textureLod(omiyaWindowAtlas,pixel/size,0.).r;
}

// Analytic footprints in the moving lamp frame. No shell, shadow-map or door samples.
float omiyaFootprint(vec3 delta, vec3 normal, vec4 beam, float radius) {
    if (normal.y <= .18 || delta.y <= .06) return 0.;
    float upward = smoothstep(.18,.82,normal.y);
    float forward = -dot(delta,beam.xyz);
    float lateral = abs(dot(delta.xz,vec2(-beam.z,beam.x)));
    if (beam.w < -5.5) {
        float end = radius - 4.;
        float windows = 1. - smoothstep(end-.7,end+.8,abs(forward));
        float side = smoothstep(1.35,2.05,lateral)*(1.-smoothstep(2.05,4.6,lateral));
        return upward * windows * side * smoothstep(.25,1.4,delta.y) * (1.-smoothstep(4.,6.,delta.y));
    }
    if (forward <= 0.) return 0.;
    float width = .82 + .21*forward;
    float across = 1.-smoothstep(.12,1.,lateral/width);
    float down = delta.y - forward*.13;
    float vertical = 1.-smoothstep(.5,2.4+.22*forward,abs(down));
    float reach = smoothstep(.15,2.4,forward)*(1.-smoothstep(.50*radius,radius,forward));
    return upward * across * vertical * reach * (3.2/(1.+.014*forward*forward));
}

// Omiya spatial lookup
vec3 omiyaLighting(vec3 p, vec3 normal, vec3 albedo, bool groundOnly) {
#ifdef OMIYA_INDEPENDENT_BODIES
    omiyaPathOwnerId=omiyaReceiverOwnerId;
#endif
    vec3 light = vec3(0.);
    if (groundOnly) {
        if (omiyaProjectionCount==0 || normal.y<=.18) return light;
    } else {
        light = omiyaStationLight(p,normal);
        light += omiyaCabinLighting(p,normal);
#ifndef OMIYA_WORLD_LIGHTING
        if (omiyaLightCount == omiyaProjectionCount) return albedo*light;
#endif
    }
    int width = textureSize(omiyaLights,0).x;
    vec3 tablePos=p+omiyaTableOffset;
    OmiyaLightGroups groups=omiyaGroups(tablePos,width);
    int start, candidates;
    while (omiyaNextGroup(groups,width,start,candidates)) {
        int header = (start/16)*50;
        vec3 lo = texelFetch(omiyaLights,ivec2(header%width,header/width),0).xyz;
        vec4 hi = texelFetch(omiyaLights,ivec2((header+1)%width,(header+1)/width),0);
        if (any(lessThan(tablePos,lo)) || any(greaterThan(tablePos,hi.xyz))) continue;
        for (int j=0; j<min(16,omiyaLightCount-start); ++j) {
            if ((candidates & (1<<j))==0) continue;
#ifdef OMIYA_INDEPENDENT_BODIES
            int index=start+j, ownerAddr=omiyaLightOwnerBase+(index>>2);
            int lampOwner=omiyaLightOwnerBase==0 ? 0 :
                int(texelFetch(omiyaLights,ivec2(ownerAddr%width,ownerAddr/width),0)[index&3]);
            // An opted-in panel lamp carries its body's negated ID and traces all occluders.
            bool omiyaExternalLamp=lampOwner<0;
            if (lampOwner>0 && omiyaReceiverOwnerId!=0 && lampOwner!=omiyaReceiverOwnerId) continue;
            omiyaPathOwnerId=omiyaExternalLamp ? 0 : (lampOwner==0 ? omiyaReceiverOwnerId : lampOwner);
#endif
            int base = header+2+j*3;
            vec4 beam = texelFetch(omiyaLights,ivec2((base+2)%width,(base+2)/width),0);
            bool projection=beam.w < -4.5;
#ifndef OMIYA_WORLD_LIGHTING
            if (groundOnly != projection) continue;
#endif
            vec4 lamp = texelFetch(omiyaLights,ivec2(base%width,base/width),0);
            bool mounted;
            mat4x3 pose=omiyaLampPose(start+j,width,mounted);
            if (mounted) lamp.xyz=pose*vec4(lamp.xyz,1.);
            lamp.xyz-=omiyaTableOffset;
            vec3 delta = lamp.xyz-p;
            if (dot(delta,delta)>=lamp.w*lamp.w) continue;
            vec4 colour = texelFetch(omiyaLights,ivec2((base+1)%width,(base+1)/width),0);
            // A powered flasher keeps its stable slot throughout its dark half-cycle.
            if (colour.w==0.) continue;
            if (mounted) beam.xyz=mat3(pose)*beam.xyz;
            if (projection) {
                float footprint=omiyaFootprint(delta,normal,beam,lamp.w);
                if (mounted && beam.w < -6.5) {
                    vec3 local=transpose(mat3(pose))*(-delta);
                    float baked=omiyaWindowSpill(local,lamp.w,-7.-beam.w)*smoothstep(.18,.82,normal.y);
                    footprint=mix(baked,footprint,smoothstep(48.,78.,length(lamp.xyz)));
                }
                light+=colour.rgb*colour.w*footprint;
                continue;
            }
#ifdef OMIYA_VEHICLE_SHADOW
            omiyaClearanceLow.w=-1.;
            if ((int(hi.w)&(1<<j))!=0) {
                int bounds=3*omiyaLightCount+2*((omiyaLightCount+15)/16)+2*(start+j);
                omiyaClearanceLow=texelFetch(omiyaLights,ivec2(bounds%width,bounds/width),0);
#ifdef OMIYA_FIXED_ROUND
                const float omiyaWorldPoint=4.;
                if (omiyaClearanceLow.w==omiyaWorldPoint) {
                    vec4 negative=texelFetch(omiyaLights,ivec2((bounds+1)%width,(bounds+1)/width),0);
                    float d=length(delta);
                    vec3 ray=-delta/max(.001,d);
                    vec3 weight=mix(negative.xyz,omiyaClearanceLow.xyz,greaterThanEqual(ray,vec3(0.)));
                    float power=clamp(-2.-beam.w,0.,1.)*max(0.,-dot(normal,ray))*dot(ray*ray,weight);
                    if (power<=0.) continue;
                    vec3 transmission=vec3(1.);
                    bool traceWorldPoint=negative.w==-1.;
#ifdef OMIYA_INDEPENDENT_BODIES
                    // A world's combined map includes every car. Resolve a body receiver's
                    // current path against that body's shell, doors and glass only.
                    int mapOwner=int(beam.x);
                    traceWorldPoint=traceWorldPoint || (omiyaReceiverOwnerId!=0 && negative.w>=0. &&
                                    mapOwner!=0 && mapOwner!=omiyaReceiverOwnerId);
#endif
                    if (negative.w>=0. && !traceWorldPoint) {
                        int id=int(negative.w);
                        transmission=omiyaRoundVisibility(id/4,id%4,-delta,normal,d,lamp.w,0,mat3(1.),lamp.xyz,length(p));
                    } else if (traceWorldPoint) {
                        vec2 path=vec2(1.);
                        transmission=omiyaTransmit(lamp.xyz,p,normal,false,path);
                        transmission*=path.x;
                    }
                    float tail=1.-smoothstep(0.,1.,d/lamp.w);
                    light+=colour.rgb*colour.w*(power*tail*tail/(1.+.4*d*d))*transmission;
                    continue;
                }
#endif
                // A tagged rotor pair shares an origin and radius, including across groups and cells.
                if (omiyaClearanceLow.w==3.) continue;
                if (omiyaClearanceLow.w==2. && start+j+1<omiyaLightCount) {
                    omiyaRotorPair(lamp,colour,beam,p,normal,light);
                    continue;
                }
#ifdef OMIYA_FIXED_ROUND
                if (omiyaClearanceLow.w<=-2.) {
                    if (mounted) omiyaClearanceLow.xyz=mat3(pose)*omiyaClearanceLow.xyz;
                    int mode=0;
#ifdef OMIYA_INDEPENDENT_BODIES
                    if (lampOwner==0 && omiyaReceiverOwnerId!=0 && omiyaClearanceLow.w<-2.) {
                        omiyaClearanceLow.w=-2.;
                        mode=2;
                    }
#endif
                    light+=omiyaFixedDisk(lamp,colour,beam,p,normal,omiyaClearanceLow,mode,vec2(0.));
                    continue;
                }
                if (omiyaClearanceLow.w==-1.) {
                    vec4 metadata=omiyaClearanceLow;
                    if (mounted) metadata.xyz=mat3(pose)*metadata.xyz;
                    vec4 state=texelFetch(omiyaLights,ivec2((bounds+1)%width,(bounds+1)/width),0);
                    metadata.w=state.x;
#ifdef OMIYA_INDEPENDENT_BODIES
                    if (lampOwner==0 && omiyaReceiverOwnerId!=0 && metadata.w<-2.) {
                        metadata.w=-2.;
                        state.w=2.;
                    }
#endif
                    light+=omiyaFixedDisk(lamp,colour,beam,p,normal,metadata,int(state.w),state.yz);
                    continue;
                }
#endif
                ++bounds;
                omiyaClearanceHigh=texelFetch(omiyaLights,ivec2(bounds%width,bounds/width),0).xyz;
            }
#endif
            light += omiyaDirect(lamp,colour,beam,p,normal);
        }
    }
    return albedo*light;
}
