# The portable engine and its shaders, shared by the desktop app and later the Android app. Each adds this
# folder to its own build; on its own it builds only the library.
cmake_minimum_required(VERSION 4.0)
project(TenBitRecEngine LANGUAGES C CXX)

include(cmake/tool_versions.cmake)
include(cmake/vulkan_sdk.cmake)
include(cmake/compile_flags.cmake)
include(cmake/dependencies.cmake)

add_subdirectory(shaders)
add_subdirectory(core)
