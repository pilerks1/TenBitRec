// Stage 1.1: reads one 2x2 Bayer quad of RAW and applies the black and white level.
// Quad order everywhere is [p00, p10, p01, p11]: x first, then y.
module unpack_normalize;

uint4 loadRaw16Quad(ByteAddressBuffer rawPixels, uint2 px00, uint rowStrideBytes)
{
    let offset = px00.y * rowStrideBytes + px00.x * 2u; // px00.x is even, so this is 4-byte aligned
    let top = rawPixels.Load(offset);
    let bottom = rawPixels.Load(offset + rowStrideBytes);
    return uint4(top & 0xFFFFu, top >> 16u, bottom & 0xFFFFu, bottom >> 16u);
}

// The 8 bytes at any offset, first byte lowest. Reads up to 11 bytes further.
uint2 loadBytes(ByteAddressBuffer rawPixels, uint offset)
{
    let words = rawPixels.Load3(offset & ~3u);
    let shift = (offset & 3u) * 8u;
    if (shift == 0u)
        return words.xy;
    return (words.xy >> shift) | (words.yz << (32u - shift));
}

// Two neighboring pixels of Android's RAW10, RAW12 or RAW14; x is even. A group holds the high 8 bits of each
// pixel, then their low bits one after the other, first pixel lowest.
uint2 loadPackedPair(ByteAddressBuffer rawPixels, uint rowOffset, uint x, uint bits)
{
    let lowBits = bits - 8u;
    let group = bits == 12u ? 2u : 4u;
    let bytes = loadBytes(rawPixels, rowOffset + x / group * (group * bits / 8u));
    let low = bits == 12u ? bytes.x >> 16u : bytes.y;
    let first = x % group;
    let index = uint2(first, first + 1u);
    let high = (bytes.xx >> (index * 8u)) & 0xFFu;
    return (high << lowBits) | ((low >> (index * lowBits)) & ((1u << lowBits) - 1u));
}

// bits is how many one photosite takes: 10, 12, 14 or 16.
public uint4 loadRawQuad(ByteAddressBuffer rawPixels, uint2 px00, uint rowStrideBytes, uint bits)
{
    if (bits == 16u)
        return loadRaw16Quad(rawPixels, px00, rowStrideBytes);
    let top = px00.y * rowStrideBytes;
    return uint4(loadPackedPair(rawPixels, top, px00.x, bits),
        loadPackedPair(rawPixels, top + rowStrideBytes, px00.x, bits));
}

// Stays signed: noise below the black level must stay negative.
public float4 normalizeQuad(uint4 rawQuad, float4 blackLevel, float4 invRangeScaled)
{
    return (float4(rawQuad) - blackLevel) * invRangeScaled;
}
