# RAW Mode: Compatibility Report, GPU

Status: planned, not implemented. Nothing in this doc exists in code yet; what the report shows today is in [../../app-structure.md](../../app-structure.md#compatibility-report).

The GPU side of the compatibility report: what the driver offers, memory, and whether RAW frames can reach the GPU without a copy. How fast the engine runs is measured by the later [camera probe](../compatibility-camera-probe.md#throughput). The report's overall plan, including what a query and a test are and when they run, is in [../compatibility-report.md](../compatibility-report.md). Nothing here opens the camera.

## GPU description

All queries, from one `describeDevice()` call into the engine. The same description gates RAW mode.

It needs a Vulkan instance and a physical device, not a logical one, so it also works on a GPU that misses the engine's baseline and can say what is missing. Property and feature structs are chained to `vkGetPhysicalDeviceProperties2` and `vkGetPhysicalDeviceFeatures2`, each only where its Vulkan version or extension is present. An absent one is Not Reported.

### Identity and driver

| Entry | Call |
| --- | --- |
| GPU name, vendor, device id, type | `VkPhysicalDeviceProperties` |
| Vulkan version: loader and device | `vkEnumerateInstanceVersion`, `VkPhysicalDeviceProperties.apiVersion` |
| Driver name, version, build text, conformance version | `VkPhysicalDeviceDriverProperties`, `VkPhysicalDeviceProperties.driverVersion` |
| Android's Vulkan level, compute level and test-suite level | `PackageManager.getSystemAvailableFeatures`: `FEATURE_VULKAN_HARDWARE_LEVEL`, `FEATURE_VULKAN_HARDWARE_COMPUTE`, `FEATURE_VULKAN_DEQP_LEVEL` |
| Every device extension with its version | `vkEnumerateDeviceExtensionProperties` |

The GPU name is as close to the architecture as Vulkan gets ("Adreno (TM) 750", "Mali-G720"). No field names the generation, so the report shows the name and device id and doesn't guess.

### Compute limits

From `VkPhysicalDeviceLimits` unless noted.

| Entry | Call |
| --- | --- |
| Shared memory per workgroup (LDS) | `maxComputeSharedMemorySize` |
| Workgroup invocations, size and count | `maxComputeWorkGroupInvocations`, `maxComputeWorkGroupSize`, `maxComputeWorkGroupCount` |
| Subgroup size, stages and operations | `VkPhysicalDeviceSubgroupProperties` |
| Smallest and largest subgroup, and whether a size can be requested | `VkPhysicalDeviceSubgroupSizeControlProperties`, `VkPhysicalDeviceSubgroupSizeControlFeatures` |
| Push constant size, storage buffer range and alignment | `maxPushConstantsSize`, `maxStorageBufferRange`, `minStorageBufferOffsetAlignment` |
| Bound storage buffers, storage images and sampled images | `maxPerStageDescriptorStorageBuffers`, `maxPerStageDescriptorStorageImages`, `maxPerStageDescriptorSampledImages` |
| Largest image, buffer and allocation; allocation count | `maxImageDimension2D`, `VkPhysicalDeviceMaintenance4Properties.maxBufferSize`, `VkPhysicalDeviceMaintenance3Properties.maxMemoryAllocationSize`, `maxMemoryAllocationCount` |
| GPU timestamps: supported, step, valid bits | `timestampComputeAndGraphics`, `timestampPeriod`, `VkQueueFamilyProperties.timestampValidBits` |
| Queue families: graphics, compute, transfer, queue count | `vkGetPhysicalDeviceQueueFamilyProperties` |

### Features

| Entry | Struct | Needed by |
| --- | --- | --- |
| 16-bit storage buffers | `VkPhysicalDevice16BitStorageFeatures.storageBuffer16BitAccess` | Engine baseline |
| 16-bit float math | `VkPhysicalDeviceShaderFloat16Int8Features.shaderFloat16` | Engine baseline |
| Timeline semaphores | `VkPhysicalDeviceTimelineSemaphoreFeatures` | Engine baseline |
| 8-bit storage, 16-bit and 8-bit integers | `VkPhysicalDevice8BitStorageFeatures`, `VkPhysicalDeviceFeatures.shaderInt16`, `VkPhysicalDeviceShaderFloat16Int8Features.shaderInt8` | Packed RAW, later passes |
| Integer dot product, and which forms are fast | `VkPhysicalDeviceShaderIntegerDotProductFeatures`, `...Properties` | Later alignment |
| Cooperative matrix, and its supported types | `VkPhysicalDeviceCooperativeMatrixFeaturesKHR`, `vkGetPhysicalDeviceCooperativeMatrixPropertiesKHR` | Later neural passes |
| Y'CbCr conversion in the sampler | `VkPhysicalDeviceSamplerYcbcrConversionFeatures` | GPU preview, encoder imports |

**Result:** the engine baseline is met, or the first missing part. `selectDevice` and the report use the same check.

### Formats

For each format, which uses it allows: `vkGetPhysicalDeviceFormatProperties`, `optimalTilingFeatures`.

- Used by passes: `RGBA16F`, `R16F`, `R16_UINT`, `R16_UNORM`
- Used by encoder buffers: listed under [zero-copy output](compatibility-encoders.md#zero-copy-output)

### Engine state

| Entry | Kind | Source |
| --- | --- | --- |
| Every shader pipeline builds on this driver, and the time it takes | Test | Engine creation |
| Pipeline cache present, size | Query | Engine |

## Memory

| Entry | Kind | Call |
| --- | --- | --- |
| Total RAM, available RAM, low-memory threshold | Query | `ActivityManager.getMemoryInfo`: `totalMem`, `availMem`, `threshold` |
| Low-RAM device | Query | `ActivityManager.isLowRamDevice` |
| GPU heaps and memory types: size, device-local, host-visible, coherent, cached | Query | `vkGetPhysicalDeviceMemoryProperties` |
| Memory type the RAW and hand-off buffers use, and whether it needs flushing | Query | Engine allocator rule ([engine.md](engine.md#copy-tier-3)) |
| GPU memory budget and use | Query | `VkPhysicalDeviceMemoryBudgetPropertiesEXT` (`VK_EXT_memory_budget`) |
| Bytes per photo: RAW, mosaic, 8-bit and 10-bit hand-off | Query | Computed for the default RAW size |
| Default queue budget, and how many photos fit | Query | Engine budget rule ([engine.md](engine.md#job-queue-and-backpressure)) |

## Zero-copy input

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
