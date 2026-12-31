# libtenbitrec_engine.so: the engine and its JNI bridge. Only JNI_OnLoad is exported.
add_library(engine_android SHARED
    android_engine.cpp
    calibration_bridge.cpp
    compatibility_bridge.cpp
    camera_image_reader.cpp
    description_packer.cpp
    engine_bridge.cpp
    engine_log.cpp
    frame_contract_reader.cpp
    frame_loop_bridge.cpp
    hardware_buffer_import.cpp
    jni_bridge.cpp
    jni_result.cpp
    photo_events.cpp
    photo_test.cpp
    raw_frame_loop.cpp
    raw_unpacker.cpp)
set_target_properties(engine_android PROPERTIES OUTPUT_NAME tenbitrec_engine)
target_include_directories(engine_android PRIVATE "${CMAKE_CURRENT_SOURCE_DIR}")
target_link_libraries(engine_android PRIVATE engine_core volk vma android log mediandk)
target_link_options(engine_android PRIVATE -Wl,--exclude-libs,ALL -Wl,--gc-sections)
engine_flags(engine_android)
