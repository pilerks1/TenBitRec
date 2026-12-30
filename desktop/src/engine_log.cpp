#include "core/log.h"

#include <cstdio>

namespace tenbitrec::engine {

void logMessage(std::string_view message) {
    std::fprintf(stderr, "[engine] %.*s\n", static_cast<int>(message.size()), message.data());
}

} // namespace tenbitrec::engine
