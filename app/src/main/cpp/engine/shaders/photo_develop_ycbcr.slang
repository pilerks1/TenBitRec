// Dispatch B of the photo graph for encoders: mosaic to finished NV12 (stages 2.1 to 6.1).
// One thread handles 4x2 pixels, because the 8-bit values are written as whole 32-bit words.
import precision;
import demosaic_mhc_block;
import develop_color;
import ycbcr_420;

// Mirrored by DevelopYcbcrPushConstants in core/graph/push_constants.h.
struct DevelopYcbcrPushConstants
{
    float4 colorRow0;
    float4 colorRow1;
    float4 colorRow2;
    float4 lumaWeights;  // of R', G' and B'
    float4 quantization; // luma scale and offset, color scale and offset
    uint4 source; // where the image starts in the mosaic (x, y), and the mosaic's width and height
    uint4 dims;          // width, height, mosaic stride in pairs, output stride in bytes
    uint4 tileRect;      // x, y, width, height in pixels
};

[[vk::constant_id(0)]] const uint kCfaPattern = 0;
[[vk::constant_id(1)]] const uint kChromaLocation = 0;

[[vk::push_constant]] ConstantBuffer<DevelopYcbcrPushConstants> pc;
[[vk::binding(0)]] StructuredBuffer<MosaicPair> mosaic;
[[vk::binding(1)]] RWByteAddressBuffer developed;

uint packBytes(uint4 codes)
{
    return codes.x | (codes.y << 8u) | (codes.z << 16u) | (codes.w << 24u);
}

// px00 is the block's place in the mosaic.
DisplayBlock developBlock(uint2 px00, bool withLeft, bool withTop)
{
    let neighborhood = loadBlock(mosaic, px00, pc.source.zw, pc.dims.z, withLeft, withTop);
    DisplayBlock block = {};
    [ForceUnroll]
    for (int y = -1; y < 2; y++)
    {
        if (y < 0 && !withTop)
            continue;
        [ForceUnroll]
        for (int x = -1; x < 4; x++)
        {
            if (x < 0 && !withLeft)
                continue;
            let camera = demosaicBlockPixel(neighborhood, x, y, kCfaPattern);
            block.pixels[y + 1][x + 1] = developColor(camera, pc.colorRow0, pc.colorRow1, pc.colorRow2);
        }
    }
    // Outside the mosaic, the edge pixels repeat.
    if (px00.x == 0u)
    {
        [ForceUnroll]
        for (int row = 0; row < 3; row++)
            block.pixels[row][0] = block.pixels[row][1];
    }
    if (px00.y == 0u)
        block.pixels[0] = block.pixels[1];
    return block;
}

[shader("compute")]
[numthreads(8, 8, 1)]
void main(uint3 thread: SV_DispatchThreadID)
{
    let inTile = thread.xy * uint2(4u, 2u);
    if (any(inTile >= pc.tileRect.zw))
        return;
    let px00 = pc.tileRect.xy + inTile;

    let withTop = kChromaLocation == kChromaTopLeft;
    let block = developBlock(pc.source.xy + px00, kChromaLocation != kChromaCenter, withTop);
    let weights = pc.lumaWeights.xyz;
    let stride = pc.dims.w;
    [ForceUnroll]
    for (int y = 0; y < 2; y++)
    {
        uint4 codes;
        [ForceUnroll]
        for (int x = 0; x < 4; x++)
            codes[x] = lumaCode(block.pixels[y + 1][x + 1], weights, pc.quantization);
        developed.Store((px00.y + uint(y)) * stride + px00.x, packBytes(codes));
    }
    let left = chromaCodes(block, 0, kChromaLocation, weights, pc.quantization);
    let right = chromaCodes(block, 2, kChromaLocation, weights, pc.quantization);
    developed.Store((pc.dims.y + (px00.y >> 1u)) * stride + px00.x, packBytes(uint4(left, right)));
}
