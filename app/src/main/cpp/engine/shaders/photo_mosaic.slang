// Dispatch A of the photo graph: RAW to a white-balanced mosaic (stages 1.1 to 1.8).
// One thread handles one 2x2 quad. Per-channel values are in quad order, so no CFA variants.
import precision;
import unpack_normalize;
import lens_shading;
import neutral_clamp;

// Mirrored by MosaicPushConstants in core/graph/push_constants.h.
struct MosaicPushConstants
{
    float4 blackLevel;
    float4 invRangeScaled; // mosaic scale / (white level - black level)
    float4 satNormScaled;  // the saturation code after normalizing
    uint4 rawDims;         // width, height, row stride in bytes, mosaic stride in pairs
    float4 shadingUvScaleBias;
    uint4 tileRect; // x, y, width, height in pixels
};

// How a photosite is stored: 0 is 16 bits, 1 is RAW10, 2 is RAW12, 3 is RAW14.
[[vk::constant_id(0)]] const uint kPacking = 0;

[[vk::push_constant]] ConstantBuffer<MosaicPushConstants> pc;
[[vk::binding(0)]] ByteAddressBuffer rawPixels;
[[vk::binding(1)]] Sampler2D<float4> shadingMap;
[[vk::binding(2)]] RWStructuredBuffer<MosaicPair> mosaic;

[shader("compute")]
[numthreads(16, 8, 1)]
void main(uint3 thread: SV_DispatchThreadID)
{
    let inTile = thread.xy * 2u;
    if (any(inTile >= pc.tileRect.zw))
        return;
    let px00 = pc.tileRect.xy + inTile;

    let rawQuad = loadRawQuad(rawPixels, px00, pc.rawDims.z, kPacking == 0u ? 16u : 8u + 2u * kPacking);
    let normalized = normalizeQuad(rawQuad, pc.blackLevel, pc.invRangeScaled);
    let gains = sampleShadingGains(shadingMap, px00, pc.shadingUvScaleBias);
    let quad = applyGainsAndNeutralClamp(normalized, gains, pc.satNormScaled);

    let index = px00.y * pc.rawDims.w + (px00.x >> 1u);
    mosaic[index] = MosaicPair(quad.xy);
    mosaic[index + pc.rawDims.w] = MosaicPair(quad.zw);
}
