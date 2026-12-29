#pragma once

#include "core/color/matrix3.h"
#include "core/contract/frame_descriptor.h"
#include "core/contract/sensor_profile.h"
#include "core/error.h"

namespace tenbitrec::engine {

// The neutral scaled so that its green (the geometric mean of both greens) is 1. The mosaic's white
// balance and the color matrix must both use this value. Fails when the neutral is missing or damaged.
Result<CameraNeutral> normalizeNeutral(const CameraNeutral& neutral);

// White-balanced camera RGB to linear BT.709 (D65), scaled by exposureScale. Follows the DNG 1.6 color
// model: both calibrations blended by the scene's color temperature, the forward matrices when present,
// the color matrices otherwise. A neutral input comes out neutral, or the call fails.
Result<Matrix3> cameraToBt709(const SensorProfile& profile, const CameraNeutral& normalizedNeutral,
                              double exposureScale);

} // namespace tenbitrec::engine
