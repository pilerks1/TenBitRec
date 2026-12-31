// Stage 6.1: finished R'G'B' to 8-bit Y'CbCr with one color sample per 2x2 pixels.
module ycbcr_420;

// Where the color sample lies, by HEVC's chroma_sample_loc_type.
public static const uint kChromaLeft = 0;    // on the left pixels, between the rows
public static const uint kChromaCenter = 1;  // in the middle
public static const uint kChromaTopLeft = 2; // on the top left pixel

// The finished pixels of a 4x2 block, as [y + 1][x + 1], with the column left of it and the row above it.
public struct DisplayBlock
{
    public float3 pixels[3][5];
}

uint quantize(float value, float scale, float offset)
{
    return uint(clamp(value * scale + offset + 0.5f, 0.0f, 255.0f));
}

// quantization: luma scale and offset, then those of the color samples.
public uint lumaCode(float3 rgb, float3 weights, float4 quantization)
{
    return quantize(dot(rgb, weights), quantization.x, quantization.y);
}

// Cb and Cr of the quad whose left column is x. The filter is centered where the sample lies. Averaging
// R'G'B' first gives the same result as averaging Cb and Cr, because both are linear in it.
public uint2 chromaCodes(DisplayBlock block, int x, uint location, float3 weights, float4 quantization)
{
    let left = x + 1;
    float3 rgb;
    if (location == kChromaCenter)
    {
        rgb = 0.25f * (block.pixels[1][left] + block.pixels[1][left + 1] + block.pixels[2][left]
            + block.pixels[2][left + 1]);
    }
    else
    {
        float3 rows[3];
        [ForceUnroll]
        for (int row = 0; row < 3; row++)
            rows[row] = 0.25f * (block.pixels[row][left - 1] + block.pixels[row][left + 1])
                + 0.5f * block.pixels[row][left];
        rgb = location == kChromaLeft ? 0.5f * (rows[1] + rows[2])
                                      : 0.25f * (rows[0] + rows[2]) + 0.5f * rows[1];
    }
    let luma = dot(rgb, weights);
    let cb = (rgb.b - luma) / (2.0f * (1.0f - weights.b));
    let cr = (rgb.r - luma) / (2.0f * (1.0f - weights.r));
    return uint2(quantize(cb, quantization.z, quantization.w), quantize(cr, quantization.z, quantization.w));
}
