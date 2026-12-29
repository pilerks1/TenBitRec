#pragma once

#include <filesystem>
#include <stop_token>
#include <string>
#include <utility>
#include <vector>

#include "core/error.h"

namespace tenbitrec::engine::desktop {

// The one phone connected over USB, reached through adb. A stop request ends any of its calls early.
class PhoneConnection {
public:
    static Result<PhoneConnection> open(const std::stop_token& stop);

    // Fails with a message for each way the phone may be unavailable.
    Result<void> check(const std::stop_token& stop) const;

    // What a finished adb command printed, or why it failed.
    Result<std::string> run(const std::vector<std::string>& arguments, const std::stop_token& stop) const;

private:
    explicit PhoneConnection(std::filesystem::path adb) : adb_(std::move(adb)) {}

    std::filesystem::path adb_;
};

} // namespace tenbitrec::engine::desktop
