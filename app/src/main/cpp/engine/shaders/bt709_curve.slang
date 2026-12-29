// Stage 5.1: the BT.709 OETF. The input is already within [0, 1].
module bt709_curve;

float encodeChannel(float linear)
{
    return linear < 0.018f ? 4.5f * linear : 1.099f * pow(linear, 0.45f) - 0.099f;
}

public float3 encodeBt709(float3 linear)
{
    return float3(encodeChannel(linear.r), encodeChannel(linear.g), encodeChannel(linear.b));
}
