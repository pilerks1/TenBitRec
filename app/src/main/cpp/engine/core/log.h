#pragma once

#include <cstdio>
#include <string_view>

namespace tenbitrec::engine {

// Diagnostics only; failures are returned as EngineError.
inline void logMessage(std::string_view message) {
    std::fprintf(stderr, "[engine] %.*s\n", static_cast<int>(message.size()), message.data());
}

} // namespace tenbitrec::engine
