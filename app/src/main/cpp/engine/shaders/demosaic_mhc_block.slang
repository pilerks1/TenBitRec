// Stage 2.1 for output with fewer color samples than pixels: the same demosaic for a block of 4x2 pixels and,
// where asked for, the column to its left and the row above it. Halo: 3 photosites, 4 to the left.
module demosaic_mhc_block;

import precision;
import demosaic_mhc;

// The photosites around a block, as [y + 3][x + 4]. The first two columns and the first row are filled only
// when the pixels left of and above the block are needed.
public struct BlockNeighborhood
{
    public DemosaicScalar samples[7][10];
}

public BlockNeighborhood loadBlock(
    StructuredBuffer<MosaicPair> mosaic, uint2 px00, uint2 size, uint stridePairs, bool withLeft, bool withTop)
{
    let isInterior = px00.x >= 4u && px00.y >= 3u && px00.x + 5u < size.x && px00.y + 3u < size.y;
    BlockNeighborhood n = {};
    [ForceUnroll]
    for (int row = 0; row < 7; row++)
    {
        if (row == 0 && !withTop)
            continue;
        [ForceUnroll]
        for (int pair = 0; pair < 5; pair++)
        {
            if (pair == 0 && !withLeft)
                continue;
            let x = int(px00.x) + pair * 2 - 4;
            let y = int(px00.y) + row - 3;
            if (isInterior)
            {
                let values = mosaic[uint(y) * stridePairs + (uint(x) >> 1u)];
                n.samples[row][pair * 2] = DemosaicScalar(values.x);
                n.samples[row][pair * 2 + 1] = DemosaicScalar(values.y);
            }
            else
            {
                n.samples[row][pair * 2] = loadMirroredSample(mosaic, x, y, size, stridePairs);
                n.samples[row][pair * 2 + 1] = loadMirroredSample(mosaic, x + 1, y, size, stridePairs);
            }
        }
    }
    return n;
}

// Demosaics the block's pixel (x, y), where x is -1 to 3 and y is -1 to 1.
public float3 demosaicBlockPixel(BlockNeighborhood n, int x, int y, uint cfaPattern)
{
    let row = y + 3;
    let column = x + 4;
    let c = n.samples[row][column];
    let h1 = n.samples[row][column - 1] + n.samples[row][column + 1];
    let v1 = n.samples[row - 1][column] + n.samples[row + 1][column];
    let h2 = n.samples[row][column - 2] + n.samples[row][column + 2];
    let v2 = n.samples[row - 2][column] + n.samples[row + 2][column];
    let d = n.samples[row - 1][column - 1] + n.samples[row - 1][column + 1]
        + n.samples[row + 1][column - 1] + n.samples[row + 1][column + 1];
    return combine(
        c, h1, v1, h2, v2, d, uint(x & 1) == (cfaPattern & 1u), uint(y & 1) == (cfaPattern >> 1u));
}
