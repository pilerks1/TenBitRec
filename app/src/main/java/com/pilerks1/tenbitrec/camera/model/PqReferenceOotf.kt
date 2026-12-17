package com.pilerks1.tenbitrec.camera.model

import com.pilerks1.tenbitrec.camera.model.PqReferenceOotf.SCALE
import kotlin.math.pow

/**
 * BT.2100 PQ reference OOTF: BT.709 OETF -> BT.1886 (Lw = 100, black = 0) -> nits; E = 1 gives 10,000 nits.
 * It works per channel, so it fits a Camera2 contrast curve. Model-owned so [GammaCurve] defaults and
 * settings detents use the same math as the tonemap.
 */
object PqReferenceOotf {

    private const val SCALE = 59.5208
    private const val LW = 100.0
    private const val BT1886_GAMMA = 2.4
    private const val DIFFUSE_WHITE_NITS = 203.0
    private const val SCENE_GREY_REFLECTANCE = 0.18

    private const val BT709_LINEAR_LIMIT = 0.018
    private const val BT709_LINEAR_SLOPE = 4.5
    private const val BT709_ALPHA = 1.099
    private const val BT709_EXPONENT = 0.45

    /** Scene-linear E for BT.2408 18% grey: 0.18 × E at 203-nit diffuse white (≈ 0.0055316, 25.7 nits). */
    val SCENE_GREY: Double = SCENE_GREY_REFLECTANCE * inverse(DIFFUSE_WHITE_NITS)

    fun nits(e: Double): Double = LW * bt709Oetf(SCALE * e).pow(BT1886_GAMMA)

    /** Exact inverse of [nits]: BT.1886 inverse -> BT.709 inverse -> ÷ scale. */
    fun inverse(nits: Double): Double =
        bt709OetfInverse((nits.coerceAtLeast(0.0) / LW).pow(1.0 / BT1886_GAMMA)) / SCALE

    /** AE grey point at which sensor clip lands exactly on [maxNits]. */
    fun idealGreyPoint(maxNits: Double): Double = SCENE_GREY / inverse(maxNits)

    /** Unclamped BT.709 OETF; the reference OOTF feeds it inputs up to [SCALE]. */
    fun bt709Oetf(l: Double): Double = when {
        l <= 0.0 -> 0.0
        l < BT709_LINEAR_LIMIT -> BT709_LINEAR_SLOPE * l
        else -> BT709_ALPHA * l.pow(BT709_EXPONENT) - (BT709_ALPHA - 1.0)
    }

    private fun bt709OetfInverse(v: Double): Double =
        if (v < BT709_LINEAR_SLOPE * BT709_LINEAR_LIMIT) v / BT709_LINEAR_SLOPE
        else ((v + BT709_ALPHA - 1.0) / BT709_ALPHA).pow(1.0 / BT709_EXPONENT)
}
