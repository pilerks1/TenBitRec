package com.pilerks1.tenbitrec.camera.encoding

import android.hardware.camera2.DngCreator
import com.pilerks1.tenbitrec.camera.processing.RawFrame
import java.io.OutputStream

/** Writes a frame as the sensor delivered it: digital gain and the RAW settings don't change its pixels. */
internal object StillDngWriter {
    const val MIME_TYPE = "image/x-adobe-dng"
    const val EXTENSION = "dng"

    fun write(frame: RawFrame, output: OutputStream) {
        DngCreator(frame.characteristics, frame.result).use { creator ->
            creator.setOrientation(exifOrientation(frame.orientationDegrees))
            creator.writeByteBuffer(output, frame.size, frame.pixels, 0)
        }
    }

    /** The EXIF orientation codes DngCreator takes. */
    private fun exifOrientation(degrees: Int): Int = when (degrees) {
        90 -> 6
        180 -> 3
        270 -> 8
        else -> 1
    }
}
