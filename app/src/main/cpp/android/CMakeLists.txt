# libtenbitrec_engine.so: the engine and its JNI bridge. Only JNI_OnLoad is exported.
add_library(engine_android SHARED
    description_packer.cpp
    engine_log.cpp
    jni_bridge.cpp)
set_target_properties(engine_android PROPERTIES OUTPUT_NAME tenbitrec_engine)
target_include_directories(engine_android PRIVATE "${CMAKE_CURRENT_SOURCE_DIR}")
target_link_libraries(engine_android PRIVATE engine_core log)
target_link_options(engine_android PRIVATE -Wl,--exclude-libs,ALL -Wl,--gc-sections)
engine_flags(engine_android)
