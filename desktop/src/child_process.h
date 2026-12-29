#pragma once

#include <filesystem>
#include <stop_token>
#include <string>
#include <vector>

#include "core/error.h"

namespace tenbitrec::engine::desktop {

struct ProcessResult {
    unsigned long exitCode = 0;
    std::string output; // standard output and standard error together
};

enum class ProcessOutput { Capture, Discard };

// Runs a program without a console window and waits for it. Arguments are UTF-8. A stop request ends the
// program.
Result<ProcessResult> runProcess(const std::filesystem::path& program,
                                 const std::vector<std::string>& arguments, const std::stop_token& stop,
                                 ProcessOutput output = ProcessOutput::Capture);

} // namespace tenbitrec::engine::desktop
