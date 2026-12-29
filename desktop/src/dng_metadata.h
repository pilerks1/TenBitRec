#pragma once

#include <libraw/libraw.h>

#include "core/contract/frame_descriptor.h"
#include "core/contract/sensor_profile.h"
#include "core/error.h"
#include "dng_photo.h"

namespace tenbitrec::engine::desktop {

// These turn LibRaw's parsed DNG tags into the frame contract.

Result<SensorProfile> readSensorProfile(LibRaw& raw);

// Size, levels and white balance. The shading map is added from the DNG opcodes.
Result<FrameDescriptor> readFrameDescriptor(const LibRaw& raw, const ActiveArea& area);

CropRect readDefaultCrop(const libraw_dng_levels_t& levels, const ActiveArea& area,
                         const FrameDescriptor& frame);

Orientation readOrientation(const LibRaw& raw);

} // namespace tenbitrec::engine::desktop
