// Stage 1.8: clamps every photosite to the lowest clip level of the quad, so highlights where only
// some channels clipped stay neutral instead of turning magenta.
module neutral_clamp;

public float4 applyGainsAndNeutralClamp(float4 mosaicQuad, float4 gains, float4 satNormScaled)
{
    let clipLevels = satNormScaled * gains;
    let lowestClip = min(min(clipLevels.x, clipLevels.y), min(clipLevels.z, clipLevels.w));
    return min(mosaicQuad * gains, float4(lowestClip));
}
