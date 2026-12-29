# Validates one compiled kernel and writes it as a header: the SPIR-V words, plus static_asserts that
# the C++ push constants match the layout Slang reports.
# Inputs: WORK (path without extension), KERNEL, HEADER, SPIRV_DIS, SPIRV_AS, SPIRV_VAL.

# Slang declares UniformAndStorageBuffer16BitAccess for every 16-bit buffer, but the engine's Vulkan
# baseline has only storageBuffer16BitAccess, which covers the storage buffers the shaders use.
# spirv-val fails if a shader ever needs the wider capability.
execute_process(COMMAND "${SPIRV_DIS}" --raw-id "${WORK}.spv" -o "${WORK}.spvasm" COMMAND_ERROR_IS_FATAL ANY)
file(READ "${WORK}.spvasm" assembly)
string(REPLACE "OpCapability UniformAndStorageBuffer16BitAccess" "OpCapability StorageBuffer16BitAccess"
    assembly "${assembly}")
file(WRITE "${WORK}.spvasm" "${assembly}")
execute_process(COMMAND "${SPIRV_AS}" --preserve-numeric-ids --target-env spv1.3
    "${WORK}.spvasm" -o "${WORK}.final.spv" COMMAND_ERROR_IS_FATAL ANY)
execute_process(COMMAND "${SPIRV_VAL}" --target-env vulkan1.1 "${WORK}.final.spv" COMMAND_ERROR_IS_FATAL ANY)

# "photo_mosaic" becomes "PhotoMosaic".
set(name "")
string(REPLACE "_" ";" parts "${KERNEL}")
foreach(part ${parts})
    string(SUBSTRING "${part}" 0 1 first)
    string(SUBSTRING "${part}" 1 -1 rest)
    string(TOUPPER "${first}" first)
    string(APPEND name "${first}${rest}")
endforeach()

file(READ "${WORK}.final.spv" hex HEX)
string(REGEX REPLACE "(..)(..)(..)(..)" "0x\\4\\3\\2\\1," words "${hex}")
string(REGEX REPLACE "(0x[0-9a-f]+,0x[0-9a-f]+,0x[0-9a-f]+,0x[0-9a-f]+,0x[0-9a-f]+,0x[0-9a-f]+,0x[0-9a-f]+,0x[0-9a-f]+,)"
    "\\1\n" words "${words}")

file(READ "${WORK}.json" reflection)
string(JSON parameter_count LENGTH "${reflection}" parameters)
math(EXPR last_parameter "${parameter_count} - 1")
set(checks "")
foreach(i RANGE ${last_parameter})
    string(JSON kind GET "${reflection}" parameters ${i} binding kind)
    if(NOT kind STREQUAL "pushConstantBuffer")
        continue()
    endif()
    string(JSON struct GET "${reflection}" parameters ${i} type elementType name)
    string(JSON field_count LENGTH "${reflection}" parameters ${i} type elementType fields)
    math(EXPR last_field "${field_count} - 1")
    foreach(f RANGE ${last_field})
        string(JSON field GET "${reflection}" parameters ${i} type elementType fields ${f} name)
        string(JSON offset GET "${reflection}" parameters ${i} type elementType fields ${f} binding offset)
        string(JSON size GET "${reflection}" parameters ${i} type elementType fields ${f} binding size)
        string(APPEND checks
            "static_assert(offsetof(${struct}, ${field}) == ${offset} && sizeof(${struct}::${field}) == ${size});\n")
    endforeach()
    math(EXPR struct_size "${offset} + ${size}")
    string(APPEND checks "static_assert(sizeof(${struct}) == ${struct_size});\n")
endforeach()
if(checks STREQUAL "")
    message(FATAL_ERROR "No push constants found in ${WORK}.json")
endif()

file(WRITE "${HEADER}" "// Generated from ${KERNEL}.slang by embed_shader.cmake.
#pragma once

#include <cstddef>
#include <cstdint>

#include \"core/graph/push_constants.h\"

namespace tenbitrec::engine {

${checks}
inline constexpr std::uint32_t k${name}Spirv[] = {
${words}
};

} // namespace tenbitrec::engine
")
