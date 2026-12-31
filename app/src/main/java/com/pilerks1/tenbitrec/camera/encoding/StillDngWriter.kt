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
            creator.setOrientation(PhotoExifTags.orientation(frame.orientationDegrees))
            creator.writeByteBuffer(output, frame.size, checkNotNull(frame.sensorPixels), 0)
        }
    }
}
