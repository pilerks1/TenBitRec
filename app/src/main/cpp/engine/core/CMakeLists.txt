# The portable engine, shared by the desktop app and the Android app. No platform headers.
find_package(Threads REQUIRED)

add_library(engine_core STATIC
    calibration/frame_measurement.cpp
    color/color_temperature.cpp
    color/color_transform.cpp
    color/shading_texture.cpp
    engine.cpp
    graph/photo_graph.cpp
    graph/photo_parameters.cpp
    photo_developer.cpp
    photo_memory.cpp
    pipeline_test.cpp
    vulkan/buffer.cpp
    vulkan/command_queue.cpp
    vulkan/compute_kernel.cpp
    vulkan/device.cpp
    vulkan/device_capabilities.cpp
    vulkan/device_description.cpp
    vulkan/device_selection.cpp
    vulkan/instance.cpp
    vulkan/pipeline_cache.cpp
    vulkan/sampled_image.cpp
    vulkan/vma_implementation.cpp)
target_include_directories(engine_core PUBLIC "${PROJECT_SOURCE_DIR}")
target_link_libraries(engine_core PRIVATE engine_shaders volk vma PUBLIC Threads::Threads)
if(ENGINE_PRECISION STREQUAL "fp32")
    target_compile_definitions(engine_core PRIVATE ENGINE_FP32_MOSAIC=1)
endif()
engine_flags(engine_core)
