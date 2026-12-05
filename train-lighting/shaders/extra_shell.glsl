uniform usampler2D omiyaExtraShellPoses;
uniform usampler2D omiyaExtraShellVoxels;
uniform int omiyaExtraShellCount;

uvec4 omiyaShellRecord(usampler2D table,int index) {
    int width=textureSize(table,0).x;
    return texelFetch(table,ivec2(index%width,index/width),0);
}

bool omiyaExtraBrickOccupied(int address,ivec3 size,ivec3 brick,int level) {
    ivec3 brickSize=max(size>>level,ivec3(1));
    int index=brick.x+brickSize.x*(brick.y+brickSize.y*brick.z);
    int levelAddress=address;
    if(level>=4) levelAddress+=(max(1,size.x>>3)*max(1,size.y>>3)*max(1,size.z>>3)+15)/16;
    if(level>=5) levelAddress+=(max(1,size.x>>4)*max(1,size.y>>4)*max(1,size.z>>4)+15)/16;
    uvec4 words=omiyaShellRecord(omiyaExtraShellVoxels,levelAddress+(index>>4));
    return ((words[(index>>2)&3]>>uint((index&3)*8))&255u)!=0u;
}

float omiyaPackedCell(ivec3 cell,ivec3 size,int address) {
    int index=cell.x+size.x*(cell.y+size.y*cell.z);
    uvec4 words=omiyaShellRecord(omiyaExtraShellVoxels,address+(index>>4));
    uint alpha=(words[(index>>2)&3]>>uint((index&3)*8))&255u;
    return float(alpha)/255.;
}

// Match GL_LINEAR on the native R8 hull. The traversal places the major-axis
// coordinate at the centre of its slice, leaving four transverse neighbours.
float omiyaPackedLinear(vec3 pos,ivec3 size,int address,int major) {
    vec3 voxel=pos-.5;
    ivec3 base=ivec3(floor(voxel));
    ivec3 hi=size-1;
    int u=(major+1)%3, v=(major+2)%3;
    ivec3 du=ivec3(0),dv=ivec3(0);
    du[u]=1; dv[v]=1;
    vec3 f=fract(voxel);
    return mix(mix(omiyaPackedCell(clamp(base,ivec3(0),hi),size,address),
                   omiyaPackedCell(clamp(base+du,ivec3(0),hi),size,address),f[u]),
               mix(omiyaPackedCell(clamp(base+dv,ivec3(0),hi),size,address),
                   omiyaPackedCell(clamp(base+du+dv,ivec3(0),hi),size,address),f[u]),f[v]);
}
