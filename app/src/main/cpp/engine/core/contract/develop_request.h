#pragma once

namespace tenbitrec::engine {

// The user's settings for one photo. The output is BT.709 SDR.
struct DevelopRequest {
    // Same meaning and range as GammaSettings.aeGreyPoint in the app: where 18% grey sits on the
    // sensor, as a fraction of clipping. Lower values give a brighter image.
    static constexpr double kMinGreyPoint = 0.00553;
    static constexpr double kMaxGreyPoint = 0.36;
    static constexpr double kDefaultGreyPoint = 0.18;

    double greyPoint = kDefaultGreyPoint;
};

} // namespace tenbitrec::engine
