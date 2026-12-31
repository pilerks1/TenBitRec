# Third-party sources, pinned to exact commits. Only the sources are fetched: the targets are defined
# here, so no dependency's own build files run.
include(FetchContent)

# SOURCE_SUBDIR names a folder without a CMakeLists.txt, which stops FetchContent from adding it.
function(engine_fetch name repository commit)
    FetchContent_Declare(${name}
        URL "https://github.com/${repository}/archive/${commit}.tar.gz"
        DOWNLOAD_EXTRACT_TIMESTAMP FALSE
        SOURCE_SUBDIR sources-only)
    FetchContent_MakeAvailable(${name})
    set(${name}_SOURCE_DIR "${${name}_SOURCE_DIR}" PARENT_SCOPE)
endfunction()

# Vulkan headers: the NDK has its own; the desktop uses the pinned Vulkan SDK's.
add_library(vulkan_headers INTERFACE)
if(NOT ANDROID)
    target_include_directories(vulkan_headers SYSTEM INTERFACE "${ENGINE_VULKAN_SDK}/Include")
endif()
target_compile_definitions(vulkan_headers INTERFACE VK_NO_PROTOTYPES
    $<$<BOOL:${ANDROID}>:VK_USE_PLATFORM_ANDROID_KHR>)

engine_fetch(volk zeux/volk 14a0f437cd0991f7615044b0664d2fc297e95363) # vulkan-sdk-1.4.370.0
add_library(volk STATIC "${volk_SOURCE_DIR}/volk.c")
target_include_directories(volk SYSTEM PUBLIC "${volk_SOURCE_DIR}")
target_link_libraries(volk PUBLIC vulkan_headers)
engine_third_party_flags(volk)

engine_fetch(vma GPUOpen-LibrariesAndSDKs/VulkanMemoryAllocator 0f1a757da579831283413295cc7f3b47eb521c77) # v3.5.0
add_library(vma INTERFACE)
target_include_directories(vma SYSTEM INTERFACE "${vma_SOURCE_DIR}/include")
target_compile_definitions(vma INTERFACE VMA_STATIC_VULKAN_FUNCTIONS=0 VMA_DYNAMIC_VULKAN_FUNCTIONS=1)
target_link_libraries(vma INTERFACE vulkan_headers)
