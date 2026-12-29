// Stage 1.1: reads one 2x2 Bayer quad of 16-bit RAW and applies the black and white level.
// Quad order everywhere is [p00, p10, p01, p11]: x first, then y.
module unpack_normalize;

public uint4 loadRaw16Quad(ByteAddressBuffer rawPixels, uint2 px00, uint rowStrideBytes)
{
    let offset = px00.y * rowStrideBytes + px00.x * 2u; // px00.x is even, so this is 4-byte aligned
    let top = rawPixels.Load(offset);
    let bottom = rawPixels.Load(offset + rowStrideBytes);
    return uint4(top & 0xFFFFu, top >> 16u, bottom & 0xFFFFu, bottom >> 16u);
}

// Stays signed: noise below the black level must stay negative.
public float4 normalizeQuad(uint4 rawQuad, float4 blackLevel, float4 invRangeScaled)
{
    return (float4(rawQuad) - blackLevel) * invRangeScaled;
}
