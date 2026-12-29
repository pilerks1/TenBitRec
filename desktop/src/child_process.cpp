#include "child_process.h"

#include <windows.h>

#include <array>
#include <utility>

#include "windows_paths.h"

namespace tenbitrec::engine::desktop {
namespace {

class WindowsHandle {
public:
    explicit WindowsHandle(HANDLE handle = nullptr) : handle_(handle) {}
    WindowsHandle(const WindowsHandle&) = delete;
    WindowsHandle& operator=(const WindowsHandle&) = delete;
    WindowsHandle(WindowsHandle&&) = delete;
    WindowsHandle& operator=(WindowsHandle&&) = delete;
    ~WindowsHandle() { close(); }

    HANDLE get() const { return handle_; }
    void close() {
        if (HANDLE handle = std::exchange(handle_, nullptr);
            handle != nullptr && handle != INVALID_HANDLE_VALUE) {
            CloseHandle(handle);
        }
    }

private:
    HANDLE handle_;
};

// Quotes one argument by the rules that C programs on Windows use to split their command line.
void appendArgument(std::wstring& commandLine, const std::wstring& argument) {
    commandLine += L" \"";
    std::size_t backslashes = 0;
    for (const wchar_t c : argument) {
        if (c == L'"') {
            commandLine.append(backslashes + 1, L'\\');
        }
        backslashes = c == L'\\' ? backslashes + 1 : 0;
        commandLine += c;
    }
    commandLine.append(backslashes, L'\\');
    commandLine += L'"';
}

std::string readAll(HANDLE pipe) {
    std::string output;
    std::array<char, 4096> chunk{};
    DWORD count = 0;
    while (ReadFile(pipe, chunk.data(), static_cast<DWORD>(chunk.size()), &count, nullptr) != 0 &&
           count > 0) {
        output.append(chunk.data(), count);
    }
    return output;
}

} // namespace

Result<ProcessResult> runProcess(const std::filesystem::path& program,
                                 const std::vector<std::string>& arguments, const std::stop_token& stop,
                                 ProcessOutput output) {
    SECURITY_ATTRIBUTES inheritable{.nLength = sizeof(SECURITY_ATTRIBUTES), .bInheritHandle = TRUE};
    HANDLE readEnd = nullptr;
    HANDLE writeEnd = nullptr;
    if (output == ProcessOutput::Capture) {
        if (CreatePipe(&readEnd, &writeEnd, &inheritable, 0) == 0) {
            return fail(ErrorCode::Internal, "Windows couldn't create a pipe");
        }
        SetHandleInformation(readEnd, HANDLE_FLAG_INHERIT, 0);
    } else {
        writeEnd = CreateFileW(L"NUL", GENERIC_WRITE, FILE_SHARE_READ | FILE_SHARE_WRITE, &inheritable,
                               OPEN_EXISTING, 0, nullptr);
    }
    const WindowsHandle reader(readEnd);
    WindowsHandle writer(writeEnd);

    std::wstring commandLine = L"\"" + program.wstring() + L"\"";
    for (const std::string& argument : arguments) {
        appendArgument(commandLine, toWide(argument));
    }
    STARTUPINFOW startup{.cb = sizeof(STARTUPINFOW),
                         .dwFlags = STARTF_USESTDHANDLES,
                         .hStdOutput = writer.get(),
                         .hStdError = writer.get()};
    PROCESS_INFORMATION process{};
    if (CreateProcessW(program.c_str(), commandLine.data(), nullptr, nullptr, TRUE, CREATE_NO_WINDOW, nullptr,
                       nullptr, &startup, &process) == 0) {
        return fail(ErrorCode::Internal, program.filename().string() + " can't be started");
    }
    const WindowsHandle processHandle(process.hProcess);
    const WindowsHandle threadHandle(process.hThread);
    writer.close(); // so reading ends when the child's copy closes

    const std::stop_callback endProcess(stop, [&] { TerminateProcess(processHandle.get(), 1); });
    ProcessResult result;
    if (output == ProcessOutput::Capture) {
        result.output = readAll(reader.get());
    }
    WaitForSingleObject(processHandle.get(), INFINITE);
    GetExitCodeProcess(processHandle.get(), &result.exitCode);
    return result;
}

} // namespace tenbitrec::engine::desktop
