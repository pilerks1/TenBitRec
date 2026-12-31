package com.pilerks1.tenbitrec.camera.model

enum class RawFormat(override val storageId: String, val displayName: String, val isBuilt: Boolean) : StorageIdentified {
    RAW_SENSOR("raw_sensor", "16-bit", true),
    RAW12("raw12", "12-bit Packed", false),
    RAW10("raw10", "10-bit Packed", false)
}

/** One way to run a [RawStep]. Only a built algorithm has an engine shader; the others are shown but can't be picked. */
enum class RawAlgorithm(override val storageId: String, val displayName: String, val isBuilt: Boolean) : StorageIdentified {
    LEVELS_DYNAMIC("levels_dynamic", "Dynamic", true),
    LEVELS_STATIC("levels_static", "Static", true),
    HOT_PIXELS_MAP_OUTLIERS("hot_pixels_map_outliers", "Map and Outliers", false),
    DENOISE_BILATERAL("denoise_bilateral", "Bilateral", false),
    DENOISE_GUIDED("denoise_guided", "Guided", false),
    DENOISE_WAVELET("denoise_wavelet", "Wavelet", false),
    DENOISE_BM3D_WAVELET("denoise_bm3d_wavelet", "BM3D + Wavelet", false),
    SHADING_BILINEAR("shading_bilinear", "Bilinear", true),
    GREEN_LOCAL_BLEND("green_local_blend", "Local Blend", false),
    HIGHLIGHTS_NEUTRAL_CLAMP("highlights_neutral_clamp", "Neutral Clamp", true),
    HIGHLIGHTS_OPPOSED_CHROMA("highlights_opposed_chroma", "Opposed Chroma", false),
    HIGHLIGHTS_GUIDED_LAPLACIAN("highlights_guided_laplacian", "Guided Laplacian", false),
    DEMOSAIC_MHC("demosaic_mhc", "MHC", true),
    DEMOSAIC_RCD("demosaic_rcd", "RCD", false),
    DEMOSAIC_VNG4_RCD("demosaic_vng4_rcd", "VNG4 + RCD", false),
    FALSE_COLOR_MEDIAN("false_color_median", "Median", false),
    COLOR_SPACE_BT709("color_space_bt709", "BT.709", true),
    COLOR_SPACE_BT2020("color_space_bt2020", "BT.2020", false),
    TONE_HARD_CLIP("tone_hard_clip", "Hard Clip", true),
    TONE_BT2390("tone_bt2390", "BT.2390", false),
    TONE_AGX("tone_agx", "AgX", false),
    TONE_ACES("tone_aces", "ACES", false)
}

enum class RawStepSection { ALGORITHMS, COLOR }

/**
 * The engine's selectable steps, in pipeline order. A required step can't be skipped. The first
 * algorithm is the default, and a step starts on when that algorithm is built.
 */
enum class RawStep(
    override val storageId: String,
    val title: String,
    val section: RawStepSection,
    val isRequired: Boolean,
    val algorithms: List<RawAlgorithm>
) : StorageIdentified {
    LEVELS("levels", "Black and White Level", RawStepSection.ALGORITHMS, true,
        listOf(RawAlgorithm.LEVELS_DYNAMIC, RawAlgorithm.LEVELS_STATIC)),
    HOT_PIXELS("hot_pixels", "Hot Pixels", RawStepSection.ALGORITHMS, false,
        listOf(RawAlgorithm.HOT_PIXELS_MAP_OUTLIERS)),
    DENOISE("denoise", "Denoise", RawStepSection.ALGORITHMS, false,
        listOf(RawAlgorithm.DENOISE_BILATERAL, RawAlgorithm.DENOISE_GUIDED, RawAlgorithm.DENOISE_WAVELET,
            RawAlgorithm.DENOISE_BM3D_WAVELET)),
    LENS_SHADING("lens_shading", "Lens Shading", RawStepSection.ALGORITHMS, false,
        listOf(RawAlgorithm.SHADING_BILINEAR)),
    GREEN_BALANCE("green_balance", "Green Balance", RawStepSection.ALGORITHMS, false,
        listOf(RawAlgorithm.GREEN_LOCAL_BLEND)),
    HIGHLIGHTS("highlights", "Highlights", RawStepSection.ALGORITHMS, false,
        listOf(RawAlgorithm.HIGHLIGHTS_NEUTRAL_CLAMP, RawAlgorithm.HIGHLIGHTS_OPPOSED_CHROMA,
            RawAlgorithm.HIGHLIGHTS_GUIDED_LAPLACIAN)),
    DEMOSAIC("demosaic", "Demosaic", RawStepSection.ALGORITHMS, true,
        listOf(RawAlgorithm.DEMOSAIC_MHC, RawAlgorithm.DEMOSAIC_RCD, RawAlgorithm.DEMOSAIC_VNG4_RCD)),
    FALSE_COLOR("false_color", "False Color", RawStepSection.ALGORITHMS, false,
        listOf(RawAlgorithm.FALSE_COLOR_MEDIAN)),
    COLOR_SPACE("color_space", "Color Space", RawStepSection.COLOR, true,
        listOf(RawAlgorithm.COLOR_SPACE_BT709, RawAlgorithm.COLOR_SPACE_BT2020)),
    TONE_MAPPING("tone_mapping", "Tone Mapping", RawStepSection.COLOR, true,
        listOf(RawAlgorithm.TONE_HARD_CLIP, RawAlgorithm.TONE_BT2390, RawAlgorithm.TONE_AGX, RawAlgorithm.TONE_ACES));

    val isAvailable: Boolean get() = algorithms.any { it.isBuilt }
    val default: RawStepChoice get() = algorithms.first().let { RawStepChoice(enabled = it.isBuilt, algorithm = it) }
}

data class RawStepChoice(val enabled: Boolean, val algorithm: RawAlgorithm)

/** Curves with an engine shader. */
val BUILT_RAW_CURVES: Set<GammaCurve> = setOf(GammaCurve.BT709)

/** How the engine develops one capture type. [gamma] uses only its curve, grey point, and max brightness. */
data class RawPipeline(
    val steps: Map<RawStep, RawStepChoice> = emptyMap(),
    val gamma: GammaSettings = GammaSettings(mode = GammaMode.CONTRAST_CURVE, curve = GammaCurve.BT709)
) {
    operator fun get(step: RawStep): RawStepChoice = steps[step] ?: step.default

    fun withStep(step: RawStep, choice: RawStepChoice): RawPipeline = copy(steps = steps + (step to choice))
}

/** Fixed by the one camera session, so photos and video share it. */
data class RawCameraSettings(
    val format: RawFormat = RawFormat.RAW_SENSOR,
    val isOpticalStabilizationEnabled: Boolean = true,
    val autofocus: Camera2ModeOverride = Camera2ModeOverride(),
    val isWaitToLockAeEnabled: Boolean = true
)

/** Fixed until the photo encoder exists. */
data class RawPhotoOutput(
    val format: String = "HEIC",
    val bitDepth: Int = 8,
    val quality: Int = 95,
    val saveDng: Boolean = false
)

/** Fixed until the video encoder exists. A null codec or empty bitrate means Auto. */
data class RawVideoOutput(
    val codec: String = "video/hevc",
    val bitDepth: Int = 10,
    val bitrate: String = "",
    val audioCodec: String? = null,
    val audioBitrate: String = ""
)

enum class RawCaptureType(override val storageId: String) : StorageIdentified {
    PHOTO("photo"),
    VIDEO("video")
}

/** RAW mode's settings, apart from the CameraX video mode's. */
data class RawSettings(
    val camera: RawCameraSettings = RawCameraSettings(),
    val photo: RawPipeline = RawPipeline(),
    val video: RawPipeline = RawPipeline(),
    val photoOutput: RawPhotoOutput = RawPhotoOutput(),
    val videoOutput: RawVideoOutput = RawVideoOutput()
) {
    fun pipeline(type: RawCaptureType): RawPipeline = when (type) {
        RawCaptureType.PHOTO -> photo
        RawCaptureType.VIDEO -> video
    }

    fun withPipeline(type: RawCaptureType, pipeline: RawPipeline): RawSettings = when (type) {
        RawCaptureType.PHOTO -> copy(photo = pipeline)
        RawCaptureType.VIDEO -> copy(video = pipeline)
    }

    /** Keeps the saved autofocus mode only when the camera reports it. */
    fun reconcile(capabilities: Camera2ModeCapabilities?): RawSettings {
        capabilities ?: return this
        val modes = capabilities.modes[Camera2Control.CONTROL_AF_MODE].orEmpty()
        return copy(camera = camera.copy(autofocus = camera.autofocus.reconcile(modes)))
    }
}
