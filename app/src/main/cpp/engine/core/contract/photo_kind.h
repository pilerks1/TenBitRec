#pragma once

#include "core/contract/develop_request.h"
#include "core/contract/raw_packing.h"
#include "core/contract/sensor_profile.h"

namespace tenbitrec::engine {

// What decides which shader variants a photo needs.
struct PhotoKind {
    RawPacking packing = RawPacking::Unpacked;
    CfaPattern cfaPattern = CfaPattern::Rggb;
    OutputDescription output;
};

} // namespace tenbitrec::engine
