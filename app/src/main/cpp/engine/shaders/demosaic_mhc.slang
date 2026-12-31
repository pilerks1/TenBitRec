// Stage 2.1: Malvar-He-Cutler demosaic of one 2x2 quad. Halo: 2 photosites.
module demosaic_mhc;

import precision;

// The photosites around a quad, as [y + 2][x + 2]. Only the 24 that the kernels use are filled.
public struct QuadNeighborhood
{
    public DemosaicScalar samples[6][6];
}

// Mirrors without repeating the edge photosite, which keeps the Bayer phase.
int mirrorIndex(int i, int n)
{
    if (i < 0)
        return -i;
    if (i >= n)
        return 2 * (n - 1) - i;
    return i;
}

public DemosaicScalar loadMirroredSample(
    StructuredBuffer<MosaicPair> mosaic, int x, int y, uint2 size, uint stridePairs)
{
    let column = uint(mirrorIndex(x, int(size.x)));
    let row = uint(mirrorIndex(y, int(size.y)));
    return DemosaicScalar(mosaic[row * stridePairs + (column >> 1u)][column & 1u]);
}

QuadNeighborhood loadInterior(StructuredBuffer<MosaicPair> mosaic, uint2 px00, uint stridePairs)
{
    QuadNeighborhood n = {};
    let pair = px00.x >> 1u;
    [ForceUnroll]
    for (int row = 0; row < 6; row++)
    {
        let index = (px00.y + uint(row) - 2u) * stridePairs + pair;
        let center = mosaic[index];
        n.samples[row][2] = DemosaicScalar(center.x);
        n.samples[row][3] = DemosaicScalar(center.y);
        if (row == 0 || row == 5)
            continue;
        let left = mosaic[index - 1u];
        let right = mosaic[index + 1u];
        n.samples[row][1] = DemosaicScalar(left.y);
        n.samples[row][4] = DemosaicScalar(right.x);
        if (row == 2 || row == 3)
        {
            n.samples[row][0] = DemosaicScalar(left.x);
            n.samples[row][5] = DemosaicScalar(right.y);
        }
    }
    return n;
}

QuadNeighborhood loadMirrored(StructuredBuffer<MosaicPair> mosaic, uint2 px00, uint2 size, uint stridePairs)
{
    QuadNeighborhood n = {};
    for (int row = 0; row < 6; row++)
        for (int column = 0; column < 6; column++)
            n.samples[row][column] = loadMirroredSample(
                mosaic, int(px00.x) + column - 2, int(px00.y) + row - 2, size, stridePairs);
    return n;
}

public QuadNeighborhood loadNeighborhood(
    StructuredBuffer<MosaicPair> mosaic, uint2 px00, uint2 size, uint stridePairs)
{
    if (any(px00 < 2u) || any(px00 + 3u >= size))
        return loadMirrored(mosaic, px00, size, stridePairs);
    return loadInterior(mosaic, px00, stridePairs);
}

// The color at one photosite, from its value and the sums around it: the neighbors beside (h1) and above and
// below (v1), those two away (h2, v2), and the diagonal ones (d). The result is signed and may exceed the
// clip level.
public float3 combine(DemosaicScalar c, DemosaicScalar h1, DemosaicScalar v1, DemosaicScalar h2, DemosaicScalar v2,
    DemosaicScalar d, bool inRedColumn, bool inRedRow)
{
    typealias S = DemosaicScalar;
    if (inRedColumn == inRedRow)
    {
        // A red or blue photosite.
        let green = S(0.5) * c + S(0.25) * (h1 + v1) - S(0.125) * (h2 + v2);
        let opposite = S(0.75) * c + S(0.25) * d - S(0.1875) * (h2 + v2);
        return inRedRow ? float3(c, green, opposite) : float3(opposite, green, c);
    }
    // A green photosite: one color lies left and right of it, the other above and below.
    let beside = S(0.625) * c + S(0.5) * h1 - S(0.125) * (d + h2) + S(0.0625) * v2;
    let stacked = S(0.625) * c + S(0.5) * v1 - S(0.125) * (d + v2) + S(0.0625) * h2;
    return inRedRow ? float3(beside, c, stacked) : float3(stacked, c, beside);
}

// Demosaics the quad's pixel (X, Y). cfaPattern: bit 0 is red's column in the quad, bit 1 its row.
public float3 demosaicPixel<let X : int, let Y : int>(QuadNeighborhood n, uint cfaPattern)
{
    let row = Y + 2;
    let column = X + 2;
    let c = n.samples[row][column];
    let h1 = n.samples[row][column - 1] + n.samples[row][column + 1];
    let v1 = n.samples[row - 1][column] + n.samples[row + 1][column];
    let h2 = n.samples[row][column - 2] + n.samples[row][column + 2];
    let v2 = n.samples[row - 2][column] + n.samples[row + 2][column];
    let d = n.samples[row - 1][column - 1] + n.samples[row - 1][column + 1]
        + n.samples[row + 1][column - 1] + n.samples[row + 1][column + 1];
    return combine(c, h1, v1, h2, v2, d, uint(X) == (cfaPattern & 1u), uint(Y) == (cfaPattern >> 1u));
}
