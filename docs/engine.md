# Engine and Desktop App

Status: current. What exists: the C++/Vulkan engine core, its Slang shaders for one photo in BT.709 SDR, as RGB or as the Y'CbCr an encoder takes, and a Windows desktop app that turns DNGs into PNGs with them. The Android app runs the same engine beside its RAW camera ([engine-android.md](engine-android.md)). What comes next (the RAW camera, video, HDR curves, denoise) is in [plan/raw/design.md](plan/raw/design.md).

The desktop app exists so that shaders can be written, debugged and judged on a PC. It runs the same `core/` and `shaders/` as the phone.

## Layout

The engine is built by two CMake projects, the desktop app's and the Android app's (`app/src/main/cpp/`, in [engine-android.md](engine-android.md)). Nothing in the engine or the Android app refers to the desktop app.

**`app/src/main/cpp/engine/`**, called `engine/` below: the code that the desktop app shares with the Android app. `cpp` is where an Android app keeps its native code.

| Folder | Holds |
| --- | --- |
| `core/` | Portable C++, namespace `tenbitrec::engine`. No Android, JNI or Windows headers |
| `core/contract/` | What the engine takes and returns: `SensorProfile`, `FrameDescriptor`, `CaptureSet`, `DevelopRequest`, `DevelopedImage` |
| `core/calibration/` | Measures the noise, levels and hot pixels of two equal frames, on the CPU ([calibration.md](calibration.md)) |
| `core/color/` | CPU color math in double precision: color temperature, the DNG color transform, the shading texture |
| `core/graph/` | The pass declaration, the photo graph, its push constants and tiles |
| `core/vulkan/` | Device choice, the description of a GPU, and move-only wrappers for Vulkan objects |
| `core/engine.*`, `photo_developer.*` | The worker thread and its job queue; one photo on one Vulkan device |
| `core/photo_buffer.h`, `photo_memory.*` | The memory for photos' pixels, lent out and reused |
| `core/pipeline_test.*` | Builds every shader pipeline once, for the Android app's compatibility report |
| `shaders/` | One Slang module per pass, and the kernels that call them |
| `cmake/` | Pinned dependencies, compiler flags, the shader build step |

**`desktop/`** at the repository root: the desktop app, for PCs only.

| Folder | Holds |
| --- | --- |
| `src/` | The app, namespace `tenbitrec::engine::desktop` |
| `cmake/` | The PC toolchain, and the libraries only the desktop app uses |
| `build.ps1`, `CMakePresets.json` | The build |
| `build/` | All build output and fetched sources. Ignored by Git |

**The desktop app is never in the APK or the AAB.** The engine and its shaders ship inside the app's native library. The desktop app and its libraries can't, because only `desktop/CMakeLists.txt` names them.

## Building

This is the desktop build; the app's is in [engine-android.md](engine-android.md#building). Needed on a Windows PC: the Android SDK's CMake package (which includes Ninja), the Vulkan SDK (which includes `slangc` and the SPIR-V tools), and llvm-mingw. Visual Studio isn't used. The exact versions are the `cmake`, `vulkanSdk`, `slang` and `llvmMingw` entries of `gradle/libs.versions.toml`; the build stops with a message when one is missing or `slangc` is a different version.

```powershell
.\desktop\build.ps1                 # desktop-release
.\desktop\build.ps1 desktop-debug   # another preset
```

The result is `desktop\build\<preset>\harness.exe`. It is linked statically, so it runs without the compiler installed.

| Preset | Use |
| --- | --- |
| `desktop-release` | Everyday use |
| `desktop-debug` | Vulkan validation messages on standard error, named objects and shader source in GPU captures, warnings are errors |
| `desktop-asan` | Debug with AddressSanitizer and UndefinedBehaviorSanitizer |

- `build.ps1` finds the SDK through `ANDROID_HOME`, else the default folder, and puts its CMake and Ninja on PATH for the build only. With both on PATH, `cmake --preset <name>` and `cmake --build --preset <name>` in `desktop/` do the same.
- The Vulkan SDK comes from `VULKAN_SDK`, else `C:/VulkanSDK/<version>`. llvm-mingw comes from `LLVM_MINGW_ROOT`, else the folder winget installs it to.
- **Dependencies** are downloaded from GitHub at exact commits on each preset's first build, into its build folder: volk and Vulkan Memory Allocator for the core; LibRaw, lodepng and Dear ImGui for the desktop only. Only sources are fetched. The targets are defined in the two `cmake/` folders, so no dependency's own build files run.

## Trying your own shaders

Edit a `.slang` file in `engine/shaders/`, build again, and process a photo. Slang compiles during the build, never at run time.

A new pass is a new module, one `.slang` file named after it, plus two edits: its entry in `core/graph/photo_passes.h` and its call in the kernel that runs it (`photo_mosaic.slang` for work on the mosaic, `photo_develop.slang` and `photo_develop_ycbcr.slang` from demosaic on; what both do to each pixel after the demosaic is in `develop_color.slang`). The entry declares what the pass takes and produces, and the build fails when neighboring passes don't fit. A value from the CPU goes into the kernel's push constants, declared in both the `.slang` file and `core/graph/push_constants.h`.

## From RAW to finished image

### Input

A `CaptureSet` holds a `SensorProfile` and its frames. Each frame has pixels without row padding, and a `FrameDescriptor`: even width and height, black levels, white level, neutral, digital gain, and an optional lens shading map and crop. It also carries the noise model, green split and hot pixels, for passes that don't exist yet. The pixels are 16-bit or in Android's RAW10, RAW12 or RAW14 (`RawPacking`), which the shader reads directly. The engine develops the set's reference frame.

`DevelopRequest` holds:

- the grey point, with the meaning and range of the app's `GammaSettings.aeGreyPoint`
- whether to use the sensor profile's static levels instead of the frame's own, to correct lens shading, and to clamp highlights
- the output: 16-bit RGB, or NV12 (8-bit full-range BT.709 Y'CbCr 4:2:0) with the place of its color samples: left, center or top left

Values per photosite are always in **quad order**, `[p00, p10, p01, p11]`: x first, within each 2×2 quad. `CfaPattern` numbers say where red is in the quad: bit 0 is its column, bit 1 its row.

### CPU math, once per photo

- **Neutral.** Scaled so its green (the geometric mean of both greens) is 1. The white balance and the color matrix both use this one value. A missing or damaged neutral fails the photo; it never falls back to 1, 1, 1.
- **Shading texture.** The shading map times the white balance gains, uploaded as a small `RGBA16F` texture in quad order. Without a map, or with the correction off, it is 1×1 and holds the white balance alone, so the shader has one path. Outside the map the edge gains apply.
- **Color transform.** White-balanced camera RGB to linear BT.709, by the DNG 1.6 color model:
  - The scene's white point comes from the neutral by iteration, its temperature by Robertson's method. Calibration, color and forward matrices are each blended linearly in 1 / temperature.
  - The forward matrices are used when present, scaled so that white is exactly D50, then adapted to D65. Otherwise the inverted color matrix is used, adapted from the scene's white to D65. Both adaptations are Bradford.
  - The exposure scale, 0.18 divided by the grey point and times the digital gain, is multiplied in.
  - Neutral input must come out neutral, or the photo fails.
  - **Fallbacks:** with two calibrations whose light sources are unknown or have the same temperature, only calibration 1 is used. With one forward matrix, it serves every temperature.

### Passes

| Stage | Module | Does |
| --- | --- | --- |
| `1.1` | `unpack_normalize` | Reads 16-bit RAW, RAW10, RAW12 or RAW14, subtracts black, divides by the range. Values below black stay negative |
| `1.5`–`1.6` | `lens_shading` | One bilinear texture read per quad, at its middle, gives the shading and white balance gains |
| `1.8` | `neutral_clamp` | Clamps all four photosites to the quad's lowest clip level, so highlights where only some channels clipped stay neutral instead of magenta. This gives up unclipped red and blue detail above that level. Turned off, the clip level is set out of reach |
| `2.1` | `demosaic_mhc` | Malvar–He–Cutler, a 5×5 kernel (halo 2). Signed, not limited to 1. `demosaic_mhc_block` runs it for NV12, whose color samples also need pixels outside the thread's own |
| `3.1` | `color_matrix` | The 3×3 matrix from the CPU |
| `4.1` | `gamut_pull_in` | Moves colors outside BT.709 toward grey of the same luminance until no channel is negative, then clips at 1 |
| `5.1` | `bt709_curve` | The BT.709 OETF, computed directly, without a table |
| `6.1` | `ycbcr_420` | NV12 only: the BT.709 matrix, full range, rounded to 8 bits. The color samples are averaged around the place the request names: 2×2 for center, `[1, 2, 1]` across and both rows for left, `[1, 2, 1]` both ways for top left. The image's edge pixels repeat outside it |

Stage numbers follow [plan/raw/color.md](plan/raw/color.md), which also has the stages between them that don't exist yet. `pass.h` defines the image type between passes: RAW, mosaic, camera linear, working linear, display linear, display, Y'CbCr. The linear types are signed and may exceed 1; no pass before `4.1` clips, except the neutral clamp.

### Two dispatches

- **`photo_mosaic`** runs `1.1` to `1.8` and writes a full-size mosaic buffer. Its values are per photosite, so it has no CFA variants. The RAW packing is a specialization constant.
- **`photo_develop`** runs `2.1` to `5.1` and writes packed 16-bit RGB, 6 bytes per pixel. The CFA pattern is a specialization constant, with one pipeline for each of the four.
- **`photo_develop_ycbcr`** takes its place for NV12 and runs `2.1` to `6.1`. The CFA pattern and the color sample's place are specialization constants. One thread handles 4×2 pixels, because the baseline has no 8-bit storage and so whole 32-bit words are written. Rows are a multiple of 4 bytes long.
- In the other two, one thread handles one 2×2 quad. A group always covers 32×16 pixels. The demosaic reads each of the quad's 24 neighboring samples once, in 14 loads, and shares them between the four pixels. Quads at the image edge mirror without repeating the edge photosite, which keeps the Bayer phase.
- Both cover the image in 512×512 tiles, all mosaic tiles first. The mosaic is full size (about 25 MB at 12 MP), so no tile recomputes its neighbors. One buffer barrier lies between the two dispatches, and another makes the output readable by the CPU.
- A submission holds 8 tiles, so none runs long enough to hit the driver's GPU timeout.

### Precision

- The mosaic is stored in 16-bit floats, scaled by 64 so that the smallest RAW steps stay clear of the range where GPUs may flush to zero. The color matrix divides the scale out again.
- All arithmetic is 32-bit, because texture coordinates pass the largest exact 16-bit integer, demosaic sums round, and small differences near black cancel. Values are rounded to 16 bits once, when the mosaic is stored.
- `build.ps1 -Precision` builds two other versions for comparison: `fp32` (32-bit mosaic, the reference) and `fp16` (16-bit mosaic and demosaic). The default is `fp16-storage`.

## Engine and Vulkan

- **Thread.** `Engine` has one worker thread, which owns the Vulkan queue and takes photos in order. `develop` calls back on that thread, exactly once per photo. Destroying the engine finishes the current photo and fails the waiting ones.
- **Photo memory.** `takeBuffer` lends memory for a frame's pixels, and the finished image comes in the same kind (`PhotoBuffer`). The GPU works in it directly and the CPU reads it fast, so nothing is copied in between. A buffer goes back to the pool when it is destroyed, on any thread. The pool keeps up to four for the next photo. The mosaic and the shading map are kept from photo to photo while the size stays the same.
- **Baseline.** Vulkan 1.1 with `storageBuffer16BitAccess`, `shaderFloat16` and `timelineSemaphore`. Only these features are enabled, on the PC too, so a shader that needs more fails validation here rather than on a phone. A discrete GPU is preferred; a GPU without the baseline is skipped.
- **Loader and memory.** volk and Vulkan Memory Allocator, with no Vulkan prototypes linked. Buffers the CPU reads use cached memory.
- **Pipelines** are created with the engine, so a photo compiles nothing. `EngineConfig.photoKinds` names the kinds of photo to expect (RAW packing, CFA pattern, output), and only their pipelines are built. The desktop app names none and gets all of them. The pipeline cache is a file whose path the caller gives; an unusable file is replaced.
- **Errors.** Everything that can fail returns `Result<T>`, a `std::expected` with an `ErrorCode` and a message for the user. After a lost device, or GPU work that takes over 30 seconds, every photo that uses its memory fails. New ones are refused until all of that memory has been given back, because two Vulkan instances can't exist at once. Then the next photo gets a new device.
- **Validation** is on in debug builds when the Khronos layer is installed; otherwise the log says that nothing is validated. The desktop app logs to standard error, the Android app to the system log.

## Build rules

### C++

- C++23 with libc++ on both platforms: llvm-mingw's Clang on the PC, the NDK's on Android.
- Our targets use `-Wall -Wextra -Wpedantic -Wshadow -Wconversion`, and `-Werror` in debug builds. `-Wmissing-designated-field-initializers` is off: Vulkan structs are filled by field name, and the fields left out are meant to be zero.
- Third-party targets are built without warnings, always at `-O2` (decoding a RAW takes many seconds at `-O0`), and with compiler extensions on, because LibRaw needs `M_PI`.
- `-ffunction-sections -fdata-sections` with `-Wl,--gc-sections` removes unused code.
- `.clang-format` and `.clang-tidy` are at the repository root and run by hand.
- CMake is target-based only: no global flags, no `include_directories`. Engine includes start at `engine/` (`"core/engine.h"`); the desktop app's own are plain file names.

### Slang

- Flags: `-target spirv -profile spirv_1_3 -O2 -fp-mode default -matrix-layout-row-major`, all warnings as errors, and `-g` in debug builds. The default floating-point mode keeps fused multiply-adds.
- **16-bit capability.** Slang declares `UniformAndStorageBuffer16BitAccess` for every 16-bit buffer, which the baseline doesn't include. `cmake/embed_shader.cmake` disassembles each module, replaces it with `StorageBuffer16BitAccess`, and assembles it again. The shaders use 16-bit types only in storage buffers, and `spirv-val` stops the build if one ever needs the wider capability.
- The mosaic is a storage buffer, not an `R16F` image, because writing that image format isn't in the baseline. The shading map is a `Sampler2D<float4>`: Vulkan requires 32-bit sampled types, while the texture itself stays `RGBA16F`.
- `spirv-val` checks every module. The SPIR-V is embedded in a generated header with `static_assert`s that compare each push-constant field's offset and size with what Slang reports.
- Push constants hold only 4-component members and at most 128 bytes, which is all Vulkan guarantees.

## Desktop app

Started without arguments, `harness.exe` opens a small window:

- **What to develop:** Open Files (one or more DNGs from one folder) or Open Folder, each on this PC or on a phone, which Windows shows under This PC. Get Latest From Phone and Open Phone Folder, which lists the phone's folders that have DNGs and how many, need USB debugging.
- **Output Folder:** where the PNGs go. Use Default returns to the default below.
- **Grey Point** (0.553% to 36%, 18% by default), **Process** and **Stop**.
- **Status:** the photo being processed, then where the results are and why any photo failed.

It doesn't show images: view and compare the results in an image viewer. Work runs in the background, one task at a time. Stop and closing the window end a copy, but a photo being developed is still saved.

With arguments it runs in the terminal and exits with 0 when every photo was developed:

```powershell
.\desktop\build\desktop-release\harness.exe C:\Photos\IMG_0001.dng --grey 12
.\desktop\build\desktop-release\harness.exe C:\Photos --out C:\Developed
.\desktop\build\desktop-release\harness.exe --phone DCIM/Camera --out C:\Developed
```

It also prints what it read from the tags: size, CFA pattern, crop, levels, neutral, illuminants and shading map. A phone folder without a leading slash starts at the internal storage; one on an SD card needs its full path, as Open Phone Folder shows it.

**Folders** are developed one photo after another, only the DNGs directly in them. A photo that fails doesn't stop the rest. An unplugged phone does.

**To test the engine,** three more options, for the command line only:

- `--raw <10, 12, 14 or 16>` packs the pixels like the phone's camera before the engine reads them. RAW10 drops the lowest bits of a deeper photo.
- `--nv12 <left, center or top-left>` develops to NV12 and turns that back into RGB for the PNG.
- `--skip <shading or highlights>` turns that step off.

### Getting a photo

- **From the phone, in Windows' file dialogs:** the phone only has to be unlocked and set to transfer files. It has no path on the PC, so the app keeps Windows' ID of each item (`DeviceItem`) and reads it through the shell.
- **From the phone, with the other two buttons and `--phone`:** through `adb`, so USB debugging has to be on. `adb` comes from PATH, else the Android SDK (`ANDROID_HOME` or the default folder). It finds photos in internal storage and on an SD card. No phone, a phone that isn't ready or hasn't allowed USB debugging, several phones, and no DNG each have their own message.
  - Get Latest From Phone copies the newest DNG under `DCIM` to `Pictures\TenBitRec Desktop`. The copy keeps the phone's modified time, and one with the same name, size and time is reused.
- **Either way,** the app only reads from the phone and leaves out photos in the trash. Photos chosen on it are copied one by one to a temporary folder, and each copy is deleted once developed. Only the PNGs stay on the PC.
- **From the PC:** any DNG that meets the rules below. Other RAW formats (CR3, NEF, ARW) are first converted with Adobe DNG Converter, which also writes the color calibration the engine needs.

### What a DNG must have

LibRaw decodes the sensor data, and the app builds the `CaptureSet` from the DNG's tags. Accepted are Bayer DNGs, uncompressed or losslessly compressed. Refused with a reason:

- X-Trans and other color filter patterns, monochrome, floating-point, and already demosaiced (linear) DNGs. Some phone camera apps save linear DNGs, among them files from a Galaxy S24 (`PhotometricInterpretation` 34892, three samples per pixel)
- lossy, deflate and JPEG XL compression
- lossless files stored as exactly two columns of tiles, because LibRaw returns scrambled pixels for most of them
- a missing white balance (`AsShotNeutral`) or missing color matrices
- a correction marked mandatory that the engine doesn't have
- damaged files, as far as LibRaw notices: a lossless file with a broken tile header develops with that tile black

How the tags are read:

- The whole active area is developed. The engine works on whole quads, so an odd first or last row or column is left out. The black pattern, shading map and crop count from the area as the DNG states it, so the reader shifts them to match (`ActiveArea`).
- `GainMap` entries in `OpcodeList2`, which is how phones store lens shading, become the shading map when they cover the active area for all photosites or one of each quad. Every other correction is skipped if marked optional.
- **Black level:** a pattern larger than the quad is averaged per photosite, and LibRaw averages per-row and per-column values over the image.
- `BaselineExposure` isn't applied. Set the brightness with Grey Point.

### Output

A 16-bit RGB PNG with the DNG's name, in the chosen output folder, which is created when missing. By default that is next to the DNG, or `Pictures\TenBitRec Desktop` for photos chosen on a phone. The image is cropped to the DNG's default crop and turned upright. It carries no color tag, so viewers treat it as ordinary SDR. An existing file is never replaced: the name gets a number instead, as in `name (2).png`.

### Window and program

The window is Dear ImGui with its Win32 and Direct3D 11 backends, separate from the engine's Vulkan device, because the engine's worker owns the only Vulkan queue. It redraws only after input or when work finishes. On a PC without a Direct3D 11 GPU it draws in software; if the graphics driver is reset, it says so and closes. The program's manifest makes UTF-8 the encoding of all file names. The pipeline cache is `%LOCALAPPDATA%\TenBitRec Desktop\pipeline.cache`; nothing else stays outside the photo and output folders, except a phone photo's temporary copy when the program is killed.

## Debugging

- **Shaders:** launch `harness.exe` of a debug build from RenderDoc and press Process. Each photo becomes one capture, with labeled dispatches and Slang source. The app starts and ends the capture itself through RenderDoc's in-application API, because the engine never presents a frame. The API header is in `desktop/src/third_party/` with its MIT license.
- **C++:** LLDB from llvm-mingw, `lldb desktop/build/desktop-debug/harness.exe -- photo.dng`. Android Studio can't debug a Windows program.
- **Memory bugs:** the `desktop-asan` preset.

The desktop app says nothing about phone speed, phone memory limits, or how the phones' GPU drivers behave. Only the phones can show that.
