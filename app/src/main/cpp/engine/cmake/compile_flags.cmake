# Flags for our own targets. Third-party targets use engine_third_party_flags instead.
option(ENGINE_SANITIZE "Build with AddressSanitizer and UndefinedBehaviorSanitizer (desktop)" OFF)
set(CMAKE_CXX_EXTENSIONS OFF)
set(CMAKE_CXX_SCAN_FOR_MODULES OFF) # no C++ modules are used

function(engine_sanitizer_flags target)
    if(ENGINE_SANITIZE)
        target_compile_options(${target} PRIVATE -fsanitize=address,undefined -fno-omit-frame-pointer)
        target_link_options(${target} PUBLIC -fsanitize=address,undefined)
    endif()
endfunction()

function(engine_flags target)
    target_compile_features(${target} PUBLIC cxx_std_23)
    target_compile_options(${target} PRIVATE
        -Wall -Wextra -Wpedantic -Wshadow -Wconversion
        # Vulkan structs are filled by name; the fields left out are meant to be zero.
        -Wno-missing-designated-field-initializers
        $<$<CONFIG:Debug>:-Werror>
        -ffunction-sections -fdata-sections)
    target_compile_definitions(${target} PRIVATE $<$<CONFIG:Debug>:ENGINE_DEBUG=1>)
    if(ANDROID)
        target_compile_options(${target} PRIVATE
            -fvisibility=hidden -fvisibility-inlines-hidden
            -mbranch-protection=standard -fno-omit-frame-pointer)
    endif()
    engine_sanitizer_flags(${target})
endfunction()

# Always optimized: decoding a RAW and writing a PNG take many seconds at -O0.
function(engine_third_party_flags target)
    target_compile_features(${target} PRIVATE cxx_std_17)
    set_target_properties(${target} PROPERTIES CXX_EXTENSIONS ON) # LibRaw needs M_PI
    target_compile_options(${target} PRIVATE -w -O2 -ffunction-sections -fdata-sections)
endfunction()
