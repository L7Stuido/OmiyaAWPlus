uniform int omiyaGridEnabled;
uniform vec3 omiyaTableOffset;
uniform int omiyaBodyTableBase;

// Body IDs and affine rows live after the optional cell index. IDs are positive for rigid mounts.
mat4x3 omiyaLampPose(int index,int width,out bool mounted) {
    mounted=false;
    if (omiyaBodyTableBase==0) return mat4x3(1.);
    int addr=omiyaBodyTableBase+(index>>2);
    int body=int(texelFetch(omiyaLights,ivec2(addr%width,addr/width),0)[index&3]);
    if (body==0) return mat4x3(1.);
    mounted=true;
    addr=omiyaBodyTableBase+4*((omiyaLightCount+15)/16)+3*(body-1);
    vec4 x=texelFetch(omiyaLights,ivec2(addr%width,addr/width),0);
    ++addr;
    vec4 y=texelFetch(omiyaLights,ivec2(addr%width,addr/width),0);
    ++addr;
    vec4 z=texelFetch(omiyaLights,ivec2(addr%width,addr/width),0);
    return transpose(mat3x4(x,y,z));
}

ivec4 omiyaGridRecord(int offset,int width) {
    return ivec4(texelFetch(omiyaLights,ivec2(offset%width,offset/width),0));
}

struct OmiyaLightGroups {
    int localPos, localEnd, globalPos, globalEnd;
    bool indexed;
};

OmiyaLightGroups omiyaGroups(vec3 tablePos,int width) {
    int groupCount=(omiyaLightCount+15)/16;
    OmiyaLightGroups full=OmiyaLightGroups(0,groupCount,0,0,false);
    if (omiyaGridEnabled==0) return full;
    int base=5*omiyaLightCount+2*groupCount;
    ivec4 header=omiyaGridRecord(base,width);
    ivec3 cell=ivec3(floor(tablePos/16.));
    uint hash=uint(cell.x)*73856093u ^ uint(cell.y)*19349663u ^ uint(cell.z)*83492791u;
    int bucket=int(hash & uint(header.x));
    int localPos=0, localCount=0;
    for (int probe=0;probe<16;++probe) {
        ivec4 record=omiyaGridRecord(base+1+bucket,width);
        if (record.w==0) break;
        if (all(equal(record.xyz,cell))) {
            localPos=base+record.w;
            localCount=omiyaGridRecord(localPos,width).z;
            break;
        }
        if (probe==15) return full;
        bucket=(bucket+1)&header.x;
    }
    if (localCount+header.z>=groupCount) return full;
    return OmiyaLightGroups(localPos,localPos+localCount,base+header.y,base+header.y+header.z,true);
}

// Merge the two ordered group streams. A light is local or long-range, never both.
bool omiyaNextGroup(inout OmiyaLightGroups cursor,int width,out int start,out int mask) {
    if (!cursor.indexed) {
        if (cursor.localPos==cursor.localEnd) return false;
        start=16*cursor.localPos++;
        mask=65535;
        return true;
    }
    bool hasLocal=cursor.localPos<cursor.localEnd;
    bool hasGlobal=cursor.globalPos<cursor.globalEnd;
    if (!hasLocal && !hasGlobal) return false;
    ivec2 local=hasLocal ? omiyaGridRecord(cursor.localPos,width).xy : ivec2(2147483647,0);
    ivec2 global=hasGlobal ? omiyaGridRecord(cursor.globalPos,width).xy : ivec2(2147483647,0);
    int groupIndex=min(local.x,global.x);
    mask=0;
    if (local.x==groupIndex) { ++cursor.localPos; mask=local.y; }
    if (global.x==groupIndex) { ++cursor.globalPos; mask|=global.y; }
    start=16*groupIndex;
    return true;
}
