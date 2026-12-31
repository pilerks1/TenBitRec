package com.pilerks1.tenbitrec.camera.processing

import android.util.Size
import com.pilerks1.tenbitrec.camera.model.ChromaLocation
import com.pilerks1.tenbitrec.camera.model.RawFormat
import java.nio.ByteBuffer

/** Whether the GPU can use a buffer in place. [detail] is the reason when it can't, and otherwise what the buffer is. */
data class BufferImport(val isUsable: Boolean, val detail: String)

/** A made-up RAW frame, for `TestFrame` in photo_test.h. Its colors are BT.709's own and its light is neutral. */
class RawTestFrame(
    val format: RawFormat,
    /** SENSOR_INFO_COLOR_FILTER_ARRANGEMENT. */
    val colorFilter: Int,
    val size: Size,
    val rows: ByteBuffer,
    val rowStride: Int,
    val black: Float,
    val white: Float,
    /** What is left after the cut to the encoder's alignment. */
    val imageSize: Size,
    val chromaLocation: ChromaLocation
)
