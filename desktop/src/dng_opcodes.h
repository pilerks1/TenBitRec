#pragma once

#include <cstddef>
#include <cstdint>
#include <optional>
#include <span>

#include "core/contract/frame_descriptor.h"
#include "core/error.h"
#include "dng_photo.h"

namespace tenbitrec::engine::desktop {

// Checks a DNG opcode list that the engine applies nothing from (OpcodeList1 and OpcodeList3). Fails
// when it holds a correction the DNG marks as mandatory.
Result<void> checkSkippedOpcodes(std::span<const std::byte> list);

// Reads the lens shading map from OpcodeList2's GainMap entries. Empty when there are none. Entries the
// engine can't apply are skipped when the DNG marks them optional; otherwise the call fails. The map is
// converted from the active area to the frame.
Result<std::optional<LensShadingMap>> readShadingMap(std::span<const std::byte> list, const ActiveArea& area,
                                                     const FrameDescriptor& frame);

} // namespace tenbitrec::engine::desktop
