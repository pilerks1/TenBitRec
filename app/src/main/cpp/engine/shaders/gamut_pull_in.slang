// Stage 4.1: moves colors outside BT.709 toward grey at the same luminance until no channel is
// negative, then clips at 1.
module gamut_pull_in;

public float3 pullInAndClipBt709(float3 rgb)
{
    let luminance = dot(rgb, float3(0.2126f, 0.7152f, 0.0722f));
    if (luminance <= 0.0f)
        return float3(0.0f);
    let lowest = min(rgb.r, min(rgb.g, rgb.b));
    if (lowest < 0.0f)
        rgb = luminance + (luminance / (luminance - lowest)) * (rgb - luminance);
    return clamp(rgb, 0.0f, 1.0f);
}
