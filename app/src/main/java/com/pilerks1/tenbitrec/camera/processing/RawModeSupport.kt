package com.pilerks1.tenbitrec.camera.processing

import android.hardware.camera2.CameraCharacteristics
import com.pilerks1.tenbitrec.camera.camera2.CameraCapabilitiesReader
import com.pilerks1.tenbitrec.camera.camera2.CameraCatalog
import com.pilerks1.tenbitrec.camera.camera2.RAW_CAMERA_ID
import com.pilerks1.tenbitrec.camera.camera2.RawCamera
import com.pilerks1.tenbitrec.camera.camera2.RawPreviewRanges
import com.pilerks1.tenbitrec.camera.camera2.RawStreamCapabilities
import com.pilerks1.tenbitrec.camera.model.RawFormat

/** Whether this phone can run RAW mode, or the first reason it can't. */
sealed interface RawModeSupport {
    /** The camera as each RAW format it supports makes it. Unpacked is always one. */
    data class Available(val cameras: Map<RawFormat, RawCamera>) : RawModeSupport {
        /** Packed holds the same values in less memory, so the deepest packed format is the default. */
        private val default = cameras.keys.filter { it != RawFormat.UNPACKED }.maxByOrNull { it.bits } ?: RawFormat.UNPACKED

        /** Null, or a format this phone doesn't have, is the default one. */
        fun camera(format: RawFormat?): RawCamera = cameras[format] ?: cameras.getValue(default)
    }
    enum class Unavailable : RawModeSupport { NOT_ARM64, NO_BACK_CAMERA, NO_RAW_STREAM }

    companion object {
        /** Reads metadata only; no camera is opened. */
        fun read(catalog: CameraCatalog): RawModeSupport {
            if (!NativeEngineLibrary.isSupportedAbi) return Unavailable.NOT_ARM64
            val metadata = catalog.camera(RAW_CAMERA_ID).metadata.getOrNull()
                ?.takeIf { it[CameraCharacteristics.LENS_FACING] == CameraCharacteristics.LENS_FACING_BACK }
                ?: return Unavailable.NO_BACK_CAMERA
            val hasRaw = metadata[CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES]
                ?.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_RAW) == true
            if (!hasRaw) return Unavailable.NO_RAW_STREAM
            val previewRanges = RawPreviewRanges.listed(metadata).keys.toList()
            val cameras = RawFormat.entries.mapNotNull { RawStreamCapabilities.read(metadata, it) }.associate { stream ->
                stream.format to RawCamera(CameraCapabilitiesReader.extractRawCapabilities(metadata, stream), stream, previewRanges)
            }
            return if (RawFormat.UNPACKED in cameras) Available(cameras) else Unavailable.NO_RAW_STREAM
        }
    }
}
