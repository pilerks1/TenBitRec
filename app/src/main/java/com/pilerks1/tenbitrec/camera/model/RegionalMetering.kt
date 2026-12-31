package com.pilerks1.tenbitrec.camera.model

enum class MeteringMode { TEMPORARY, PERSISTENT }

/** Position in the displayed preview, independent of its pixel dimensions. */
data class MeteringAnchor(val x: Float, val y: Float)

/** The same position in the preview buffer's own orientation, 0 to 1 on each side. */
data class MeteringTarget(val x: Float, val y: Float)

/** The 3A routines a metering request applies to, combined as bits. */
object MeteringFlags {
    const val AF = 1
    const val AE = 2
    const val AWB = 4
}

data class RegionalMeteringState(
    val generation: Long = 0L,
    val requestId: Long = 0L,
    val mode: MeteringMode? = null,
    val anchor: MeteringAnchor? = null,
    val eligibleFlags: Int = 0
)
