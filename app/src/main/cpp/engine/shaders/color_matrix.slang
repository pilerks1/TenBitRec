// Stage 3.1: camera RGB to linear output RGB. The matrix is built on the CPU and also removes the
// mosaic scale and applies the exposure scale.
module color_matrix;

public float3 applyColorMatrix(float3 cameraRgb, float4 row0, float4 row1, float4 row2)
{
    return float3(dot(row0.xyz, cameraRgb), dot(row1.xyz, cameraRgb), dot(row2.xyz, cameraRgb));
}
