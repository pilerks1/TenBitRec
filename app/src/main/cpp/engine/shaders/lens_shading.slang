// Stages 1.5 and 1.6: lens shading and white balance, folded into one gain per photosite.
// The map holds shading gain * white balance gain in quad order. Without a shading map it is 1x1.
module lens_shading;

public float4 sampleShadingGains(Sampler2D<float4> shadingMap, uint2 px00, float4 uvScaleBias)
{
    let uv = (float2(px00) + 0.5f) * uvScaleBias.xy + uvScaleBias.zw;
    return shadingMap.SampleLevel(uv, 0.0f);
}
