// Stages 3.1 to 5.1 for one pixel, shared by the develop kernels: camera RGB to finished R'G'B'.
module develop_color;

import color_matrix;
import gamut_pull_in;
import bt709_curve;

public float3 developColor(float3 cameraRgb, float4 row0, float4 row1, float4 row2)
{
    return encodeBt709(pullInAndClipBt709(applyColorMatrix(cameraRgb, row0, row1, row2)));
}
