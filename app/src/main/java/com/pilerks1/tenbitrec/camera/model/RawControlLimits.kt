package com.pilerks1.tenbitrec.camera.model

import kotlin.math.roundToInt

/** Analog ISO, and the engine's digital gain on top of it, where [UNITY_POST_RAW_SENSITIVITY_BOOST] is 1×. */
data class RawIso(val analogIso: Int, val digitalGain: Int)

/**
 * RAW mode's limits. Its ISO control is the sensor's analog gain, up to [analogIsoLimit], and the engine
 * adds the rest as digital gain, which takes the place of post-RAW boost. Frame rates are what the RAW
 * and preview streams can deliver together.
 */
data class RawControlLimits(val analogIsoLimit: Int, val minFps: Int, val maxFps: Int) {

    /** The camera's total gain as analog ISO up to the limit and digital gain above it. */
    fun split(iso: Int, postRawBoost: Int?): RawIso {
        val total = iso.toDouble() * (postRawBoost ?: UNITY_POST_RAW_SENSITIVITY_BOOST) / UNITY_POST_RAW_SENSITIVITY_BOOST
        val analogIso = total.coerceAtMost(analogIsoLimit.toDouble()).roundToInt().coerceAtLeast(1)
        val gain = (total / analogIso * UNITY_POST_RAW_SENSITIVITY_BOOST).roundToInt()
        return RawIso(analogIso, gain.coerceAtLeast(UNITY_POST_RAW_SENSITIVITY_BOOST))
    }

    /**
     * The ISO to request while framing: the total, so the preview is as bright as the photo will be. No RAW is
     * captured then, so the sensor's gain is free to follow it.
     */
    fun framingIso(analogIso: Int, digitalGain: Int?): Int = (analogIso.toDouble() *
        (digitalGain ?: UNITY_POST_RAW_SENSITIVITY_BOOST) / UNITY_POST_RAW_SENSITIVITY_BOOST).roundToInt().coerceAtLeast(1)
}
