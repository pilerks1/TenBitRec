# Desktop toolchain: llvm-mingw (Clang, libc++, LLD). Set LLVM_MINGW_ROOT to use a copy that
# winget did not install.
include("${CMAKE_CURRENT_LIST_DIR}/../../app/src/main/cpp/engine/cmake/tool_versions.cmake")
engine_tool_version(llvmMingw llvm_mingw_version)

if(DEFINED ENV{LLVM_MINGW_ROOT})
    file(TO_CMAKE_PATH "$ENV{LLVM_MINGW_ROOT}" llvm_mingw_root)
else()
    file(TO_CMAKE_PATH "$ENV{LOCALAPPDATA}/Microsoft/WinGet/Packages" winget_packages)
    file(GLOB llvm_mingw_root
        "${winget_packages}/MartinStorsjo.LLVM-MinGW.UCRT_*/llvm-mingw-${llvm_mingw_version}-ucrt-x86_64")
endif()
if(NOT EXISTS "${llvm_mingw_root}/bin/clang++.exe")
    message(FATAL_ERROR
        "llvm-mingw ${llvm_mingw_version} was not found. Install it with\n"
        "  winget install MartinStorsjo.LLVM-MinGW.UCRT --version <LLVM version>-${llvm_mingw_version}\n"
        "or set LLVM_MINGW_ROOT to its folder.")
endif()

set(CMAKE_SYSTEM_NAME Windows)
set(CMAKE_SYSTEM_PROCESSOR x86_64)
set(CMAKE_C_COMPILER "${llvm_mingw_root}/bin/x86_64-w64-mingw32-clang.exe")
set(CMAKE_CXX_COMPILER "${llvm_mingw_root}/bin/x86_64-w64-mingw32-clang++.exe")
set(CMAKE_RC_COMPILER "${llvm_mingw_root}/bin/x86_64-w64-mingw32-windres.exe")
set(ENGINE_LLVM_MINGW_ROOT "${llvm_mingw_root}")
