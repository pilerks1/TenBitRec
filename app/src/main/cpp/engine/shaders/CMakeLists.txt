# Compiles the kernels to SPIR-V and embeds them as headers.
set(ENGINE_PRECISION "fp16-storage" CACHE STRING "Shader precision: fp32, fp16-storage or fp16")
set_property(CACHE ENGINE_PRECISION PROPERTY STRINGS fp32 fp16-storage fp16)
if(NOT ENGINE_PRECISION MATCHES "^(fp32|fp16-storage|fp16)$")
    message(FATAL_ERROR "ENGINE_PRECISION must be fp32, fp16-storage or fp16")
endif()
string(TOUPPER "ENGINE_PRECISION_${ENGINE_PRECISION}" precision_define)
string(MAKE_C_IDENTIFIER "${precision_define}" precision_define)

set(kernels photo_mosaic photo_develop photo_develop_ycbcr)
set(generated_dir "${CMAKE_CURRENT_BINARY_DIR}/generated")
file(MAKE_DIRECTORY "${generated_dir}/shaders")

foreach(kernel ${kernels})
    set(work "${CMAKE_CURRENT_BINARY_DIR}/${kernel}")
    add_custom_command(
        OUTPUT "${work}.spv" "${work}.json"
        COMMAND "${ENGINE_slangc}" "${CMAKE_CURRENT_SOURCE_DIR}/${kernel}.slang"
            -I "${CMAKE_CURRENT_SOURCE_DIR}" "-D${precision_define}"
            -target spirv -profile spirv_1_3 -O2 -fp-mode default -matrix-layout-row-major
            -warnings-as-errors all "$<$<CONFIG:Debug>:-g>"
            -entry main -stage compute
            -reflection-json "${work}.json" -depfile "${work}.d" -o "${work}.spv"
        MAIN_DEPENDENCY "${kernel}.slang"
        DEPFILE "${work}.d"
        COMMENT "Compiling ${kernel}.slang (${ENGINE_PRECISION})"
        COMMAND_EXPAND_LISTS VERBATIM)

    set(header "${generated_dir}/shaders/${kernel}.h")
    add_custom_command(
        OUTPUT "${header}"
        COMMAND "${CMAKE_COMMAND}" "-DWORK=${work}" "-DKERNEL=${kernel}" "-DHEADER=${header}"
            "-DSPIRV_DIS=${ENGINE_spirv_dis}" "-DSPIRV_AS=${ENGINE_spirv_as}" "-DSPIRV_VAL=${ENGINE_spirv_val}"
            -P "${PROJECT_SOURCE_DIR}/cmake/embed_shader.cmake"
        DEPENDS "${work}.spv" "${work}.json" "${PROJECT_SOURCE_DIR}/cmake/embed_shader.cmake"
        COMMENT "Validating and embedding ${kernel}"
        VERBATIM)
    list(APPEND headers "${header}")
endforeach()

add_custom_target(engine_shader_headers DEPENDS ${headers})
add_library(engine_shaders INTERFACE)
add_dependencies(engine_shaders engine_shader_headers)
target_include_directories(engine_shaders INTERFACE "${generated_dir}")
