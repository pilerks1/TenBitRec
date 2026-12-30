package com.pilerks1.tenbitrec.camera.processing

import android.os.Build
import java.nio.ByteBuffer

/**
 * The only native functions in the app. Call them on [RawProcessingEngine]'s thread, after [load].
 * Native code registers them by name, so proguard-rules.pro keeps this object.
 */
internal object NativeEngineLibrary {
    /** The engine is built for 64-bit Arm only; the rest of the app runs on every ABI. */
    val isSupportedAbi: Boolean get() = Build.SUPPORTED_ABIS.firstOrNull() == "arm64-v8a"

    /** Loads the library once; later calls do nothing. Throws [UnsatisfiedLinkError]. */
    fun load() = System.loadLibrary("tenbitrec_engine")

    /** Both fill a direct buffer that [GpuDescriptionCodec] reads, and return an [EngineStatus] value. */
    external fun describeDevice(output: ByteBuffer): Int
    external fun testPipelines(output: ByteBuffer): Int
}
