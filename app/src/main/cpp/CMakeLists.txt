# The app's native library. Gradle builds this; the desktop app has its own project in desktop/.
cmake_minimum_required(VERSION 4.0)
project(TenBitRecAndroid LANGUAGES C CXX)

include(engine/cmake/compile_flags.cmake)
add_subdirectory(engine)
add_subdirectory(android)
