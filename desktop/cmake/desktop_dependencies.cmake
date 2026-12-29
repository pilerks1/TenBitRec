# Libraries that only the desktop app uses. engine_fetch and the flags come from the engine's cmake folder.

# LibRaw reads DNGs. Built without its optional codecs, so lossy and deflate DNGs are refused.
engine_fetch(libraw LibRaw/LibRaw cf02d66eb5c19d4e46df7aee0582e47a4918509a) # 0.22.3
file(GLOB_RECURSE libraw_sources CONFIGURE_DEPENDS "${libraw_SOURCE_DIR}/src/*.cpp")
# The *_ph.cpp files are placeholders for builds without postprocessing.
list(FILTER libraw_sources EXCLUDE REGEX "_ph\\.cpp$")
add_library(raw STATIC ${libraw_sources})
target_include_directories(raw SYSTEM PUBLIC "${libraw_SOURCE_DIR}")
target_compile_definitions(raw PUBLIC LIBRAW_NODLL PRIVATE NO_JASPER NO_JPEG NO_LCMS
    LIBRAW_CALLOC_RAWSTORE) # parts missing from a damaged file are black, not leftover memory
target_link_libraries(raw PUBLIC ws2_32)
engine_third_party_flags(raw)

engine_fetch(lodepng lvandeve/lodepng fd467c099360e7f35e9be8a5d5041d91f7d2f905)
add_library(lodepng STATIC "${lodepng_SOURCE_DIR}/lodepng.cpp")
target_include_directories(lodepng SYSTEM PUBLIC "${lodepng_SOURCE_DIR}")
engine_third_party_flags(lodepng)

engine_fetch(imgui ocornut/imgui 1ddd7ee13d12cf2663ca175141e38398fab39711) # v1.93.1
add_library(imgui STATIC
    "${imgui_SOURCE_DIR}/imgui.cpp"
    "${imgui_SOURCE_DIR}/imgui_draw.cpp"
    "${imgui_SOURCE_DIR}/imgui_tables.cpp"
    "${imgui_SOURCE_DIR}/imgui_widgets.cpp"
    "${imgui_SOURCE_DIR}/backends/imgui_impl_dx11.cpp"
    "${imgui_SOURCE_DIR}/backends/imgui_impl_win32.cpp")
target_include_directories(imgui SYSTEM PUBLIC "${imgui_SOURCE_DIR}" "${imgui_SOURCE_DIR}/backends")
target_link_libraries(imgui PUBLIC d3d11 dxgi d3dcompiler dwmapi gdi32)
engine_third_party_flags(imgui)
