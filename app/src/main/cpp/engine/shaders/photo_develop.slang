// Dispatch B of the photo graph: mosaic to finished 16-bit R'G'B' (stages 2.1 to 5.1).
// One thread handles one 2x2 quad and writes packed RGB, 6 bytes per pixel.
import precision;
import demosaic_mhc;
import develop_color;

// Mirrored by DevelopPushConstants in core/graph/push_constants.h.
struct DevelopPushConstants
{
    float4 colorRow0;
    float4 colorRow1;
    float4 colorRow2;
    uint4 source; // where the image starts in the mosaic (x, y), and the mosaic's width and height
    uint4 dims;     // width, height, mosaic stride in pairs, output stride in bytes
    uint4 tileRect; // x, y, width, height in pixels
};

[[vk::constant_id(0)]] const uint kCfaPattern = 0;

[[vk::push_constant]] ConstantBuffer<DevelopPushConstants> pc;
[[vk::binding(0)]] StructuredBuffer<MosaicPair> mosaic;
[[vk::binding(1)]] RWByteAddressBuffer developed;

uint3 developPixel<let X : int, let Y : int>(QuadNeighborhood neighborhood)
{
    let camera = demosaicPixel<X, Y>(neighborhood, kCfaPattern);
    let encoded = developColor(camera, pc.colorRow0, pc.colorRow1, pc.colorRow2);
    return uint3(encoded * 65535.0f + 0.5f);
}

void storePixelPair(uint offset, uint3 left, uint3 right)
{
    developed.Store3(offset,
        uint3(left.r | (left.g << 16u), left.b | (right.r << 16u), right.g | (right.b << 16u)));
}

[shader("compute")]
[numthreads(16, 8, 1)]
void main(uint3 thread: SV_DispatchThreadID)
{
    let inTile = thread.xy * 2u;
    if (any(inTile >= pc.tileRect.zw))
        return;
    let px00 = pc.tileRect.xy + inTile;

    let neighborhood = loadNeighborhood(mosaic, pc.source.xy + px00, pc.source.zw, pc.dims.z);
    let offset = px00.y * pc.dims.w + px00.x * 6u;
    storePixelPair(offset, developPixel<0, 0>(neighborhood), developPixel<1, 0>(neighborhood));
    storePixelPair(offset + pc.dims.w, developPixel<0, 1>(neighborhood), developPixel<1, 1>(neighborhood));
}
