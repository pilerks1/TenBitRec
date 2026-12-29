#pragma once

#include <span>

namespace tenbitrec::engine::desktop {

// Develops a file, a folder, or a folder on the phone ("--phone"), and returns the process exit code: 0 when
// every photo was developed.
int runCommandLine(std::span<char* const> arguments);

} // namespace tenbitrec::engine::desktop
