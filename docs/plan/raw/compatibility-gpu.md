# RAW Mode: Compatibility Report, GPU

Status: planned, not implemented. The report already describes the GPU and tests that every shader builds ([../../app-structure.md](../../app-structure.md#compatibility-report)); the entries in this doc don't exist in code yet.

What the GPU side of the report still gains: memory and cache figures that need the photo pipeline, and whether RAW frames can reach the GPU without a copy. How fast the engine runs is measured by the later [camera probe](../compatibility-camera-probe.md#throughput). The report's overall plan, including what a query and a test are and when they run, is in [../compatibility-report.md](../compatibility-report.md). Nothing here opens the camera.

## Memory and cache

Added with the photo slice, which brings the code that decides them.

| Entry | Kind | Call |
| --- | --- | --- |
| Pipeline cache present, size | Query | Engine |
| Bytes per photo: RAW, mosaic, 8-bit and 10-bit hand-off | Query | Computed for the default RAW size |
| Default queue budget, and how many photos fit | Query | Engine budget rule ([engine.md](engine.md#job-queue-and-backpressure)) |

## Zero-copy input

Added with the later zero-copy work ([design.md](design.md#milestones)); until then nothing uses the result.

Whether the GPU can read a RAW frame where the camera put it. The tiers are defined in [engine.md](engine.md#input-tiers): hardware buffer import (1), host pointer import (2) and the copy (3), which needs no check. Each RAW format camera 0 lists has its own result.

### Queries

| Entry | Call |
| --- | --- |
| Tier 1: extension present | `VK_ANDROID_external_memory_android_hardware_buffer` with `VK_EXT_queue_family_foreign` |
| Tier 1: buffers of this handle type can be imported as storage buffers | `vkGetPhysicalDeviceExternalBufferProperties` |
| Tier 2: extension present, and the address alignment it needs | `VK_EXT_external_memory_host`, `VkPhysicalDeviceExternalMemoryHostPropertiesEXT.minImportedHostPointerAlignment` |
| Buffers can be recognized again, so each is imported once | `AHardwareBuffer_getId` (31) |

A missing extension settles that tier: Unsupported.

### Synthetic RAW test

Makes a RAW buffer with no camera session, then tries to import it. The app plays the camera's part: an `ImageWriter` fills the buffer, and an `ImageReader` receives it.

1. An `ImageReader` is created for the RAW format at the default size, with CPU read and GPU read usage (`ImageReader.newInstance` with `HardwareBuffer.USAGE_CPU_READ_OFTEN` and `USAGE_GPU_SAMPLED_IMAGE`; also `USAGE_GPU_DATA_BUFFER`, tried separately).
2. An `ImageWriter` on the reader's surface (`ImageWriter.newInstance` with the same format) gives one image. A known pattern is written into its plane, and it is queued.
3. The reader's `acquireNextImage` returns the buffer as an app would get it from a camera.

| Entry | Call |
| --- | --- |
| The phone allocates this format for the GPU; row stride and padding | `Image.getHardwareBuffer`, `Plane.getRowStride`, `AHardwareBuffer_describe` |
| Tier 1: what the buffer is to Vulkan. A Vulkan format or a `BLOB` buffer is readable as raw values. Only an external format (`VK_FORMAT_UNDEFINED`) isn't | `vkGetAndroidHardwareBufferPropertiesANDROID` with `VkAndroidHardwareBufferFormatPropertiesANDROID` |
| Tier 1: the import succeeds | `vkAllocateMemory` with `VkImportAndroidHardwareBufferInfoANDROID` |
| Tier 2: the plane's address meets the alignment, and which memory types accept it | `GetDirectBufferAddress`, `vkGetMemoryHostPointerPropertiesEXT` |
| Tier 2: the import succeeds | `vkAllocateMemory` with `VkImportMemoryHostPointerInfoEXT` |
| Both: the GPU reads the same values as the CPU | A checksum shader over the plane, against the same sum on the CPU |

**Results:** Likely when every step passes, Unsupported when an import is refused, and Unknown where the phone won't make a RAW image this way. A pass can't be final, because a camera may allocate its buffers differently. The [camera probe](../compatibility-camera-probe.md#zero-copy-input-on-real-camera-buffers) settles it later, and only its result lets the engine use tier 1 or 2.
