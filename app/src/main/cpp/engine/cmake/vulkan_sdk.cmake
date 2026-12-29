# Finds the pinned Vulkan SDK (headers, slangc, spirv-val) and refuses any other Slang version.
engine_tool_version(vulkanSdk vulkan_sdk_version)
engine_tool_version(slang slang_version)

if(DEFINED ENV{VULKAN_SDK})
    file(TO_CMAKE_PATH "$ENV{VULKAN_SDK}" ENGINE_VULKAN_SDK)
else()
    set(ENGINE_VULKAN_SDK "C:/VulkanSDK/${vulkan_sdk_version}")
endif()

foreach(tool slangc spirv-dis spirv-as spirv-val)
    string(MAKE_C_IDENTIFIER "ENGINE_${tool}" variable)
    set(${variable} "${ENGINE_VULKAN_SDK}/Bin/${tool}.exe")
    if(NOT EXISTS "${${variable}}")
        message(FATAL_ERROR "${tool} was not found in ${ENGINE_VULKAN_SDK}. "
            "Install Vulkan SDK ${vulkan_sdk_version} or set VULKAN_SDK to its folder.")
    endif()
endforeach()

execute_process(COMMAND "${ENGINE_slangc}" -version
    OUTPUT_VARIABLE installed_slang ERROR_VARIABLE installed_slang COMMAND_ERROR_IS_FATAL ANY)
string(STRIP "${installed_slang}" installed_slang)
if(NOT installed_slang STREQUAL slang_version)
    message(FATAL_ERROR "slangc ${installed_slang} is installed; gradle/libs.versions.toml pins ${slang_version}")
endif()
