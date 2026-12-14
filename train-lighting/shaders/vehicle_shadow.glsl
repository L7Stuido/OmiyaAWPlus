// Matrices map camera-relative world coordinates to each loaded shell's own volume.
uniform mat4 omiyaGrid0, omiyaGrid1;
uniform sampler3D omiyaShell0, omiyaShell1;
uniform int omiyaShellLodAvailable;

#ifdef OMIYA_INDEPENDENT_BODIES
uniform int omiyaShellOwner0, omiyaShellOwner1;
// A world-to-world path may encounter any shell casting its shadow on the ground.
int omiyaReceiverOwnerId=0;
int omiyaPathOwnerId=0;
bool omiyaPathIncludesOwner(int owner) {
    return owner==0 || omiyaPathOwnerId==0 || owner==omiyaPathOwnerId;
}
#endif

// A one-voxel steel sheet can be viewed almost parallel to its surface. The
// interpolation plane of such a ray cuts across both empty sides of the sheet.
float omiyaHullCell(sampler3D hull,ivec3 cell,ivec3 size,int address) {
#ifdef OMIYA_PACKED_HULLS
    if(address>=0) return omiyaPackedCell(cell,size,address);
#endif
    return texelFetch(hull,cell,0).r;
}

bool omiyaSolidSheet(sampler3D hull, ivec3 cell, ivec3 size,int address) {
    if (omiyaHullCell(hull,cell,size,address) < .998) return false;
    int solidAxes = 0;
    for (int axis = 0; axis < 3; ++axis) {
        if (cell[axis] <= 0 || cell[axis] + 1 >= size[axis]) continue;
        ivec3 stepDir = ivec3(0);
        stepDir[axis] = 1;
        if (omiyaHullCell(hull,cell-stepDir,size,address) >= .998 &&
            omiyaHullCell(hull,cell+stepDir,size,address) >= .998) ++solidAxes;
    }
    return solidAxes >= 2;
}

int omiyaShellSkipLevel(float viewDistance) {
    if(omiyaShellLodAvailable==0) return 3;
    if (OMIYA_SHELL_32_DISTANCE > 0 && viewDistance >= float(OMIYA_SHELL_32_DISTANCE)) return 5;
    if (OMIYA_SHELL_16_DISTANCE > 0 && viewDistance >= float(OMIYA_SHELL_16_DISTANCE)) return 4;
    return 3;
}

float omiyaTraceHull(mat4 grid,sampler3D hull,ivec3 size,int address,vec3 source,vec3 ray,float limit,
                     bool areaLight,int requestedSkipLevel,int brickAddress) {
    if (grid[3].w<.5) return 1.0;
    vec3 p=(grid*vec4(source,1)).xyz, dir=mat3(grid)*ray;
    vec3 inv=mix(vec3(-1),vec3(1),greaterThanEqual(dir,vec3(0)))/max(abs(dir),vec3(1e-9));
    vec3 a=-p*inv, b=(1.0-p)*inv;
    vec3 enter=min(a,b), leave=max(a,b);
    float first=max(0.0,max(enter.x,max(enter.y,enter.z)));
    float last=min(limit,min(leave.x,min(leave.y,leave.z)));
    if(first>=last) return 1.0;

    vec3 pos=clamp((p+(first+.00005)*dir)*vec3(size),vec3(0),vec3(size)-.0001);
    ivec3 cell=ivec3(pos), stepDir=ivec3(sign(dir));
    vec3 delta=abs(inv)/vec3(size);
    vec3 edge=(mix(vec3(0),vec3(1),greaterThanEqual(dir,vec3(0)))+floor(pos)-pos)*inv/vec3(size);
    float transmission=1.0, previous=0.0;
    float entry=0.0;
    vec3 speed=abs(dir*vec3(size));
    int major=speed.x>max(speed.y,speed.z) ? 0 : (speed.y>speed.z ? 1 : 2);
    int maxSteps=size.x+size.y+size.z;
#ifdef OMIYA_SHELL_BRICKS
    int skipLevel=clamp(requestedSkipLevel,3,5);
    ivec3 brickSize=brickAddress>=0 || (address<0 && all(greaterThanEqual(size,ivec3(8)))) ?
            max(size>>skipLevel,ivec3(1)) : ivec3(0);
    ivec3 lastBrick=ivec3(-1);
#endif
    for(int j=0;j<maxSteps;j++) {
#ifdef OMIYA_SHELL_BRICKS
        ivec3 brick=cell>>skipLevel;
        if(any(notEqual(brick,lastBrick)) && all(lessThan(brick,brickSize))) {
            lastBrick=brick;
            bool emptyBrick;
#ifdef OMIYA_PACKED_HULLS
            if(brickAddress>=0) emptyBrick=!omiyaExtraBrickOccupied(brickAddress,size,brick,skipLevel);
            else
#endif
            emptyBrick=texelFetch(hull,brick,skipLevel).r==0.;
            if(emptyBrick) {
                int brickWidth=1<<skipLevel;
                ivec3 endCell=min(size,(brick+1)*brickWidth);
                ivec3 startCell=brick*brickWidth;
                previous=0.;
                // edge is the next voxel boundary. Count the crossings up to
                // and including the first brick exit, including tied axes.
                ivec3 steps=mix(cell-startCell+1,endCell-cell,greaterThan(stepDir,ivec3(0)));
                vec3 exitEdge=edge+vec3(steps-1)*delta;
                exitEdge=mix(exitEdge,vec3(1e30),equal(stepDir,ivec3(0)));
                entry=min(exitEdge.x,min(exitEdge.y,exitEdge.z));
                if(first+entry>=last) return transmission;
                vec3 crossed=ceil((entry-edge)/delta);
                crossed=clamp(crossed,vec3(0),vec3(steps-1));
                // An exact tie must advance every crossing axis.
                crossed+=vec3(lessThanEqual(edge+crossed*delta,vec3(entry)));
                crossed=mix(crossed,vec3(steps),lessThanEqual(exitEdge,vec3(entry)));
                crossed=mix(crossed,vec3(0),equal(stepDir,ivec3(0)));
                cell+=ivec3(crossed)*stepDir;
                edge=max(edge+crossed*delta,vec3(entry));
                if(any(lessThan(cell,ivec3(0)))||any(greaterThanEqual(cell,size))) break;
                continue;
            }
        }
#endif
        float d=min(edge.x,min(edge.y,edge.z));
        float alpha;
        if (areaLight) {
            // Reconstruct transverse voxel coverage at the ray, keeping the
            // travelled slice exact so a single-voxel solid wall still blocks.
            float middle=.5*(entry+min(d,last-first));
            vec3 samplePos=pos+dir*vec3(size)*middle;
            samplePos[major]=float(cell[major])+.5;
#ifdef OMIYA_PACKED_HULLS
            if(address>=0) alpha=omiyaPackedLinear(samplePos,size,address,major);
            else
#endif
            alpha=textureLod(hull,samplePos/vec3(size),0.).r;
            if (alpha > 0. && alpha < .998 && omiyaSolidSheet(hull,cell,size,address)) return 0.;
        } else {
            alpha=omiyaHullCell(hull,cell,size,address);
        }
        if(alpha>=.998) return 0.0;
        if(alpha>previous) transmission*=(1.0-alpha)/max(.001,1.0-previous);
        previous=alpha;
        if(first+d>=last) break;
        entry=d;
        ivec3 pick=ivec3(lessThanEqual(edge,vec3(d)));
        cell+=pick*stepDir;
        if(any(lessThan(cell,ivec3(0)))||any(greaterThanEqual(cell,size))) break;
        edge+=vec3(pick)*delta;
    }
    return transmission;
}

float omiyaTrace(mat4 grid,sampler3D hull,vec3 source,vec3 ray,float limit,bool areaLight,int requestedSkipLevel) {
    return omiyaTraceHull(grid,hull,textureSize(hull,0),-1,source,ray,limit,areaLight,requestedSkipLevel,-1);
}

float omiyaSunTransmission(mat4 grid, sampler3D hull, vec3 receiver, vec3 normal, vec3 sunRay) {
    if (grid[3].w < .5) return 1.0;
    float normalBias = .045;
    vec3 uv = (grid * vec4(receiver, 1.0)).xyz;
    bool interior = all(greaterThanEqual(uv,vec3(0))) && all(lessThanEqual(uv,vec3(1)));
    if (interior) {
        // An occupied cell can extend a full projected voxel beyond the triangle.
        vec3 cellProjection = transpose(inverse(mat3(grid))) * normal / vec3(textureSize(hull, 0));
        normalBias = max(normalBias, 1.02 * dot(abs(cellProjection), vec3(1.0)));
    }
    // Reconstruct the silhouette of close cabin equipment on interior receivers.
    return omiyaTrace(grid, hull, receiver + normal * normalBias + sunRay * .02, sunRay, 256.0, interior,
                      omiyaShellSkipLevel(length(receiver)));
}
