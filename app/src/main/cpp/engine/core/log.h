#pragma once

#include <string_view>

namespace tenbitrec::engine {

// Diagnostics only; failures are returned as EngineError. The program that links the engine defines this:
// the desktop app writes to standard error, the Android app to the system log.
void logMessage(std::string_view message);

} // namespace tenbitrec::engine
