package com.pilerks1.tenbitrec.camera.model

import android.media.MediaFormat

/**
 * What a developed photo's values mean, and how its file is tagged. Photos are always full range. The ISO
 * numbers are the ones a file stores (ISO/IEC 23091-2). Null [transfer]: Android has no value for the curve.
 */
enum class PhotoEncoding(
    override val storageId: String,
    val displayName: String,
    val bitDepth: Int,
    val standard: Int,
    val transfer: Int?,
    val isoPrimaries: Int,
    /** Codes that name this curve. The first two have the same formula. */
    val isoTransfers: Set<Int>
) : StorageIdentified {
    SDR_8("sdr_8", "8-bit SDR", 8, MediaFormat.COLOR_STANDARD_BT709, MediaFormat.COLOR_TRANSFER_SDR_VIDEO, 1, setOf(1, 6)),
    SDR_10("sdr_10", "10-bit SDR", 10, MediaFormat.COLOR_STANDARD_BT709, MediaFormat.COLOR_TRANSFER_SDR_VIDEO, 1, setOf(1, 6)),
    HLG_10("hlg_10", "10-bit HLG", 10, MediaFormat.COLOR_STANDARD_BT2020, MediaFormat.COLOR_TRANSFER_HLG, 9, setOf(18)),
    PQ_10("pq_10", "10-bit PQ", 10, MediaFormat.COLOR_STANDARD_BT2020, MediaFormat.COLOR_TRANSFER_ST2084, 9, setOf(16)),
    /** Accepted only without a transfer: any named curve would be the wrong one. */
    APPLE_LOG_10("apple_log_10", "10-bit Apple Log", 10, MediaFormat.COLOR_STANDARD_BT2020, null, 9, setOf(2));

    /** The Y'CbCr matrix is the one that belongs to the primaries. */
    val isoMatrix: Int get() = isoPrimaries
    val bytesPerSample: Int get() = if (bitDepth > 8) 2 else 1
}

/** Where a 4:2:0 color sample lies among its four pixels. [code] is HEVC's `chroma_sample_loc_type`. */
enum class ChromaLocation(val code: Int, val displayName: String) {
    LEFT(0, "Left"),
    CENTER(1, "Center"),
    TOP_LEFT(2, "Top Left")
}
