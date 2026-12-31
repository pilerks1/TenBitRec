# The Windows desktop app. It builds the engine from the Android app's folder and links it in. Nothing in
# the Android app refers to this folder.
cmake_minimum_required(VERSION 4.0)
project(TenBitRecDesktop LANGUAGES C CXX RC)

set(engine_dir "${CMAKE_CURRENT_SOURCE_DIR}/../app/src/main/cpp/engine")
include("${engine_dir}/cmake/compile_flags.cmake")
add_subdirectory("${engine_dir}" engine)
include(cmake/desktop_dependencies.cmake)

add_executable(engine_desktop
    src/app_screen.cpp
    src/app_window.cpp
    src/batch_text.cpp
    src/child_process.cpp
    src/command_line.cpp
    src/d3d11_surface.cpp
    src/device_files.cpp
    src/dng_metadata.cpp
    src/dng_opcodes.cpp
    src/dng_reader.cpp
    src/engine_log.cpp
    src/file_dialogs.cpp
    src/harness.rc
    src/main.cpp
    src/phone_connection.cpp
    src/phone_source.cpp
    src/photo_batch.cpp
    src/photo_processor.cpp
    src/png_writer.cpp
    src/raw_packer.cpp
    src/renderdoc_capture.cpp
    src/rgb_image.cpp
    src/windows_paths.cpp)
set_target_properties(engine_desktop PROPERTIES
    OUTPUT_NAME harness
    RUNTIME_OUTPUT_DIRECTORY "${CMAKE_BINARY_DIR}")
set_source_files_properties(src/harness.rc PROPERTIES
    OBJECT_DEPENDS "${CMAKE_CURRENT_SOURCE_DIR}/src/harness.manifest")
engine_flags(engine_desktop)
target_compile_definitions(engine_desktop PRIVATE UNICODE _UNICODE NOMINMAX WIN32_LEAN_AND_MEAN _WIN32_WINNT=0x0A00)
target_link_libraries(engine_desktop PRIVATE engine_core raw lodepng imgui ole32 shell32 uuid)

if(ENGINE_SANITIZE)
    # The sanitizer exists only as a DLL, and Windows looks for it beside the program.
    file(COPY "${ENGINE_LLVM_MINGW_ROOT}/x86_64-w64-mingw32/bin/libclang_rt.asan_dynamic-x86_64.dll"
        DESTINATION "${CMAKE_BINARY_DIR}")
endif()
# Everything else is linked in, so the program runs without the compiler installed.
target_link_options(engine_desktop PRIVATE -static -Wl,--gc-sections)
