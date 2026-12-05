// colortex7 is RGBA16UI. These ranges are outside Revelation's ordinary material IDs.
// Leave its lightmap, normal and all texture alpha bits available to the original shaders.
bool omiyaBodyMaterial(uint code) {
    return (code>=32768u && code<36864u) || (code>=36864u && code<=37119u)
        || code==37120u || code==37121u;
}

uint omiyaDecodeMaterial(uint code) {
    if (code>=32768u && code<36864u) return code-32768u;
    if (code>=36864u && code<=37119u) return code-36864u+61000u;
    if (code==37120u) return 65535u;
    if (code==37121u) return 60001u;
    return code;
}

uint omiyaEncodeMaterial(uint id) {
    uint code=min(id,65535u);
    if (code<4096u) return 32768u+code;
    if (code>=61000u && code<=61255u) return 36864u+code-61000u;
    if (code==65535u) return 37120u;
    if (code==60001u) return 37121u;
    return code;
}
