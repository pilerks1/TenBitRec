# RAW Mode: Encoding and Output

Status: planned, not implemented. Nothing in this doc exists in code yet; existing code it builds on is named as such and described in [../../app-structure.md](../../app-structure.md).

Everything after the engine's hand-off image (a finished Y'CbCr image; for video, possibly an R'G'B' encoder buffer), for photos and video: storage, how the image reaches the encoder, video encoding, audio, muxing and licensing. The photo files themselves (HEIC, DNG and EXIF) are in [photo-output.md](photo-output.md). Apart from the EXIF block, none of this is TenBitRec code. Kotlin drives platform components in `camera/encoding/`, writing to file descriptors from `data/storage/` (see Storage). The hand-off image itself is described in [engine.md](engine.md).

## Storage

Today `RecordingStorageManager` serves only CameraX video: for the default folder it returns a video entry's details, and CameraX creates, publishes or deletes the file. The platform components here need an open file instead, so `MediaStorageManager` gains its own path. The CameraX path doesn't change.

- **Collection by type.** HEIC and DNG go to `MediaStore.Images`, video to `MediaStore.Video`, all in `DCIM/TenBitRec`.
- **`createOutput`** inserts the entry with `IS_PENDING = 1` and opens it read-write, so gallery apps don't see an unfinished file. In a folder the user chose, it creates and opens a document, as today, with the same reported fallback to the default folder.
- **`complete`** closes the file and clears `IS_PENDING`.
- **`abort`** closes the file and deletes the entry or document. A failed photo is aborted. A recording that stopped early is completed if its file could be finalized, and aborted otherwise.
- A photo's HEIC and DNG are separate outputs, so one can fail without losing the other.

## Encoder input tiers

How the developed image reaches the encoder, ranked by efficiency. The compatibility report tests each tier per encoder, without the camera: HEIC for photos; HEVC Main10, APV and AV1 for video, where reported ([compatibility-encoders.md](compatibility-encoders.md#zero-copy-output)). The app uses the most efficient tier that passed for that encoder, with the copy tier as the baseline pixel-transport fallback (subject to required output validation for color tags, bit depth, and range). Using a lower tier because a higher one failed its test is an internal choice shown in the compatibility report, not a user setting.

The copy costs about 10 ms and one extra full-size buffer per 12 MP photo, small next to developing and encoding. It matters at 50 MP (a ~150 MB second buffer) and for video (1.5 GB/s of copying at 4K60 P010).

| Rank | Tier | How | Y'CbCr conversion | Copies | Gate |
| --- | --- | --- | --- | --- | --- |
| 1 | YUV hardware buffer | The engine writes P010 or NV12 straight into a two-plane hardware buffer the encoder takes: one dequeued from an `ImageWriter` on the encoder's input surface (`ImageWriter.Builder`, API 33+, with a YUV hardware buffer format), or one from the engine's own ring queued with the block model (`CONFIGURE_FLAG_USE_BLOCK_MODEL`, `QueueRequest.setHardwareBuffer`). | Engine | None | Test: Vulkan imports the buffer and writes each plane (per-plane views with storage or color-attachment usage); the encoder accepts the buffer, including any vendor-compressed layout (such as UBWC) it expects; the round trip matches. Few drivers allow it. |
| 2 | RGB via `ImageWriter` | An `ImageWriter` on the encoder's input surface (`ImageWriter.Builder`, API 33+) with `RGBA_1010102` (10-bit) or `RGBA_8888` (8-bit), GPU color-output usage and the output dataspace. The engine's final stage is a fragment pass into the imported buffer. | Encoder (vendor) | None of the app's. The vendor's conversion may run as its own GPU or 2D-engine pass, which costs bandwidth and heat. | Test: the buffer imports as a color attachment; the round trip shows the bit depth kept and the declared matrix, range and transfer honored. |
| 3 | RGB via block model | The same image as tier 2, in the engine's own ring of RGBA hardware buffers queued with `setHardwareBuffer`. | Encoder (vendor) | As tier 2 | Test: the codec accepts graphic buffers in block mode; the round trip as tier 2. Used only where tier 2 fails. |
| 4 (fallback) | Copy | `ByteBuffer` input with the row-by-row copy described in [photo-output.md](photo-output.md#heic-hardware-encoder-and-mediamuxer). | Engine | One CPU copy | Query: the encoder reports `COLOR_FormatYUVP010` (API 33+) or `COLOR_FormatYUV420Flexible`. |

Rules:

- **Photos use tiers 1 and 4 only.** A photo's Y'CbCr conversion belongs to the engine ([color-output.md](color-output.md)), so the vendor-converting tiers 2 and 3 are for video only, where the vendor's conversion is accepted in exchange for no copy.
- **Order of work.** Photos start with tier 4 only. Video starts with tier 2 or tier 4 ([design.md](design.md#milestones)). Tier 1, and tier 3 where tier 2 fails, come with the later zero-copy work.
- **Who drives it.** `ImageWriter` and the block model are Java APIs with no NDK equivalent, so Kotlin drives the encoder input for every tier, and the native code writes into the buffers it is lent (see Video: encoder, audio and muxing).
- **Timestamps.** Each frame's time is set with `Image.setTimestamp` (`ImageWriter`) or `QueueRequest.setPresentationTimeUs` (block model). Nothing goes through a Vulkan swapchain.
- **Fences.** Before the engine writes a dequeued `ImageWriter` image, it waits on `Image.getFence()`. Before the buffer is queued, the job's Vulkan fence is waited on. No public API passes either fence across, so both are CPU waits. With several frames in flight they add latency, not lost throughput.
- **Imports.** An encoder surface cycles through a fixed set of buffers. Each is imported into Vulkan once and found again by `AHardwareBuffer_getId` (API 31+), never re-imported per frame. Below API 31 there is no stable id, so encoders use the copy tier.
- **Round trip.** The report's test encodes a known test pattern, decodes it, and compares the decoded values, not only the `colr`/VUI tags. The tags show what the encoder declared; the values show what it did (bit depth, matrix, range, transfer). A tier whose round trip fails isn't used. Tiers 2 and 3 pass within a measured tolerance, because the vendor's conversion varies in matrix, range and precision; out of tolerance, the copy tier is used.

## Video: encoder, audio and muxing

`RawVideoEncoder` drives the video encoder and the muxer; `RawAudioRecorder` drives `AudioRecord` and an audio encoder. Both write through `MediaStorageManager`, as photos do (see Storage).

| Encoder | Use |
| --- | --- |
| HEVC Main10, hardware | Default |
| APV 422-10, hardware | Where reported (for example Snapdragon 8 Elite Gen 5 phones on Android 16+), through the same encoder input tiers |
| AV1 10-bit, hardware | Where reported |
| APV, software (OpenAPV, BSD-3) | Later, only where no hardware APV exists. The engine writes 4:2:2 into memory the encoder reads directly (no copy), but CPU load and heat are high: expect 4K30, or a lower resolution at 60 fps |

Excluded: ProRes (no openly licensed encoder) and any software AVC, HEVC or VVC encoder (see Licensing).

- **Setup (once per recording, Kotlin):** configure the encoder, set up the input its tier uses (an `ImageWriter` on the encoder's input surface with the buffer format, dataspace and usage; the block-model ring; or `ByteBuffer` input for the copy tier); create the `MediaMuxer` and `RawAudioRecorder`; open the output through `MediaStorageManager`.
- **Per frame:**
  1. `RawVideoEncoder` keeps 2–3 encoder buffers dequeued ahead (`dequeueInputImage`, or the next block-model or `ByteBuffer` input buffer), so the frame loop never waits on Kotlin.
  2. **JNI in:** it lends each one to the native frame loop: the `HardwareBuffer` reference (or, in the copy tier, the direct `ByteBuffer`), never pixels. Native code converts it with `AHardwareBuffer_fromHardwareBuffer`; a buffer it hasn't seen is imported into Vulkan once and cached by `AHardwareBuffer_getId`.
  3. **JNI in:** the frame's packed capture result, a few kilobytes with the lens shading map.
  4. The frame loop develops into the lent buffer (in the copy tier, native code row-copies from the pool buffer) and waits on the Vulkan fence.
  5. **JNI out:** a `frameReady(slot, timestampNs)` callback, which only posts the event.
  6. Kotlin sets the timestamp (`Image.setTimestamp` or `setPresentationTimeUs`) and queues the buffer.
  7. Encoded output goes from the encoder's output callback to `MediaMuxer.writeSampleData` in Kotlin; audio is Kotlin end to end.

  That is three small JNI crossings per frame (about a microsecond each) and one thread hop (about 0.1–1 ms), hidden by the buffers dequeued ahead and the 3–4 frames in flight. No pixels reach the Java heap. The encoder input runs on its own Kotlin thread, not a shared dispatcher, to keep that hop short.
- **Why Kotlin, not C++.** The NDK has `AMediaCodec` (with async callbacks and `AMediaCodec_createInputSurface`), `AMediaMuxer` and AAudio, but no `ImageWriter` and no block model. Natively, an encoder input surface can only be filled through a Vulkan swapchain, EGL or `ANativeWindow_lock` (see Considered and rejected), so an all-C++ encoder path would have only the copy tier. C++ would remove the thread hop and ART's sub-millisecond GC pauses, but give up zero-copy input and duplicate the storage and error paths that photos and CameraX recording already use in Kotlin.
- **Timestamps.** The first recorded frame's sensor timestamp is time zero for both tracks and is subtracted from every video and audio time. Audio times come from `AudioRecord.getTimestamp` on the clock the sensor uses: `TIMEBASE_BOOTTIME` when `SENSOR_INFO_TIMESTAMP_SOURCE` is `REALTIME`, and `TIMEBASE_MONOTONIC` when it is `UNKNOWN`, which Android documents as accurate enough for A/V sync with audio timestamps used directly. Audio from before time zero is discarded. A frame whose timestamp isn't later than the previous one is dropped and counted.
- **Orientation.** The muxer's orientation hint is the orientation when recording started.
- **Stopping.** On stop, error, storage full, thermal limit or leaving the foreground, in this order:
  1. The repeating request returns to preview only, which fixes the recording's last frame ([capture.md](capture.md#recording-capture)). No encoder buffers are lent beyond it.
  2. The frames up to it finish, and every lent buffer comes back, filled or unused. After a time limit, frames that haven't arrived are given up, counted as dropped, and the rest continues.
  3. Unused `ImageWriter` images are closed without being queued.
  4. End of stream is signaled to the video and audio encoders, and both are drained until they report it.
  5. The muxer stops, and `MediaStorageManager` completes the file with what was recorded. A recording with no encoded video frame is aborted instead.

  Every wait here has a time limit: camera frames, GPU work, lent buffers, and each encoder's end of stream. When one runs out:
  - **Audio encoder:** the file is finalized with the audio written so far, and the problem is reported.
  - **Video encoder:** the encoder is stopped and the muxer closes the file with the frames already written.
  - **GPU work:** handled as a device loss ([engine.md](engine.md#vulkan-device-loss)).
  - If the muxer closes the file without an error, it is kept. Otherwise it is deleted and the failure is reported.
  - A buffer that the GPU or an encoder may still be using is never freed early, even when the recording has already been given up. A new recording can't start until the old encoder is released.
- **Storage.** High-bitrate HEVC and APV fill storage fast. The existing bitrate validation and free-space telemetry apply.

### Considered and rejected

- **A Vulkan swapchain on the encoder's input surface.** The swapchain picks the formats, swapchain images often can't be written by compute shaders, and per-frame timestamps (`VK_GOOGLE_display_timing`) are documented for display surfaces only.
- **An EGL window surface, for `eglPresentationTimeANDROID`.** Needs a GPU copy of every frame into the EGL surface.
- **Host pointer import of the encoder's own `ByteBuffer` input.** Codec2 may hand out a different block on each dequeue, the kernel may refuse the import, coherence between GPU writes through a host mapping and the encoder's reads is unspecified, and the framework may copy behind it anyway.

## Device checks

On the S24 (photo checks are in [photo-output.md](photo-output.md#device-checks)):

1. Video: the encoder tier the round trip chose produces the declared bit depth, matrix, range and transfer, by the round trip and by eye on an HDR display.
2. Video: A/V sync over a 10-minute recording, and power and temperature of encoder tier 2 against tier 1 and the copy tier where more than one passes (the vendor's RGB conversion isn't free).

Check 1 is also measured by the compatibility report's round trip ([compatibility-encoders.md](compatibility-encoders.md#round-trip)).

## Licensing

TenBitRec is licensed under the Mozilla Public License 2.0. Any component the app uses must allow use in an MPL-2.0 app:

- **Patent-encumbered codecs are hardware-only.** No software AVC, HEVC or VVC encoder ever ships in the APK: a permissive code license doesn't cover the codec's patents. These codecs are used only through the phone's encoders (`MediaCodec`), which the manufacturer licenses.
- **In the APK:** platform APIs (`MediaCodec`, `MediaMuxer`, `DngCreator`, `ImageReader`). Later third-party code must be permissive (Apache, MIT, BSD, zlib) and royalty-free. Candidates: SVT-AV1 and libaom (AV1/AVIF), libjxl (JPEG XL), libjpeg-turbo (JPEG), libpng, OpenAPV (APV). LGPL only as a separate, replaceable shared library with its notice. No GPL code.
- **Desktop harness only (not distributed with the app):** LibRaw (LGPL-2.1/CDDL), lodepng (zlib), Dear ImGui (MIT), the RenderDoc API header (MIT).
- Third-party notices are shipped with the app for everything in the APK.

This is an engineering rule of thumb, not legal advice.
