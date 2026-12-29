#include "phone_connection.h"

#include <sstream>
#include <string_view>

#include "child_process.h"
#include "windows_paths.h"

namespace tenbitrec::engine::desktop {

Result<PhoneConnection> PhoneConnection::open(const std::stop_token& stop) {
    auto adb = findAdb();
    if (!adb) {
        return fail(ErrorCode::InvalidInput, "adb was not found. Install the Android SDK Platform-Tools");
    }
    // Started on its own because the server stays running and would hold on to our pipe. If it can't
    // start, the next command says why.
    if (const auto started = runProcess(*adb, {"start-server"}, stop, ProcessOutput::Discard); !started) {
        return std::unexpected(started.error());
    }
    PhoneConnection phone(std::move(*adb));
    if (const auto ready = phone.check(stop); !ready) {
        return std::unexpected(ready.error());
    }
    return phone;
}

Result<void> PhoneConnection::check(const std::stop_token& stop) const {
    const auto listed = run({"devices"}, stop);
    if (!listed) {
        return std::unexpected(listed.error());
    }
    int ready = 0;
    int unauthorized = 0;
    int other = 0;
    std::istringstream lines(*listed);
    for (std::string line; std::getline(lines, line);) {
        if (line.ends_with('\r')) {
            line.pop_back();
        }
        if (line.ends_with("\tdevice")) {
            ++ready;
        } else if (line.ends_with("\tunauthorized")) {
            ++unauthorized;
        } else if (line.contains('\t')) { // offline, authorizing, recovery and so on
            ++other;
        }
    }
    if (ready == 1) {
        return {};
    }
    if (ready > 1) {
        return fail(ErrorCode::InvalidInput,
                    "Several phones or emulators are connected. Leave only one connected");
    }
    if (unauthorized > 0) {
        return fail(ErrorCode::InvalidInput, "Unlock the phone and allow USB debugging for this PC");
    }
    if (other > 0) {
        return fail(ErrorCode::InvalidInput, "The phone isn't ready yet. Unlock it and try again");
    }
    return fail(ErrorCode::InvalidInput, "No phone found. Plug it in and turn on USB debugging");
}

Result<std::string> PhoneConnection::run(const std::vector<std::string>& arguments,
                                         const std::stop_token& stop) const {
    auto finished = runProcess(adb_, arguments, stop);
    if (stop.stop_requested()) {
        return fail(ErrorCode::Internal, "Stopped");
    }
    if (!finished) {
        return std::unexpected(finished.error());
    }
    if (finished->exitCode != 0) {
        const std::size_t end = finished->output.find_last_not_of("\r\n");
        return fail(ErrorCode::Internal, "adb reported a problem: " + finished->output.substr(0, end + 1));
    }
    return std::move(finished->output);
}

} // namespace tenbitrec::engine::desktop
