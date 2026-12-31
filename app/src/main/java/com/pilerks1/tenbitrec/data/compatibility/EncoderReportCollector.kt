package com.pilerks1.tenbitrec.data.compatibility

import android.annotation.SuppressLint
import android.media.MediaCodecInfo.CodecCapabilities
import android.media.MediaCodecInfo.CodecProfileLevel
import android.media.MediaCodecInfo.EncoderCapabilities
import android.media.MediaFormat
import android.util.Size
import com.pilerks1.tenbitrec.camera.camera2.RawCamera
import com.pilerks1.tenbitrec.camera.encoding.DeviceEncoder
import com.pilerks1.tenbitrec.data.diagnostics.ErrorReporter
import com.pilerks1.tenbitrec.data.compatibility.CompatibilityStatus as S

/** What each image and video encoder says about itself. Queries only; no encoder is started. */
internal class EncoderReportCollector(private val encoders: List<DeviceEncoder>, private val reporter: ErrorReporter) {

    /** One table for each hardware encoder, then the names of the software ones, which the app never uses. */
    fun encoderTables(photoSize: Size?): List<CompatibilityTable> {
        val (hardware, software) = encoders.partition { it.info.isHardwareAccelerated }
        return hardware.mapNotNull { encoder -> reporter.query(encoder.info.name) { encoderTable(encoder, photoSize) } } +
            CompatibilityTable("Software Encoders (Never Used)", listOf("Type", "Name"),
                software.map { listOf(typeName(it.type), it.info.name) }.ifEmpty { listOf(listOf("—", "—")) })
    }

    private fun encoderTable(encoder: DeviceEncoder, photoSize: Size?): CompatibilityTable {
        val caps = encoder.info.getCapabilitiesForType(encoder.type)
        val video = checkNotNull(caps.videoCapabilities)
        val quality = checkNotNull(caps.encoderCapabilities)
        val sizes = listOfNotNull(photoSize?.let { "Photo Size" to it }, "UHD" to UHD)
        return fields("${typeName(encoder.type)} Encoder: ${encoder.info.name}", buildList {
            add("Type" to encoder.type)
            add("Profiles" to profiles(caps, encoder.type))
            // Android has no names for HEIC profiles, so only the photo test shows its bit depth.
            if (encoder.isVideo) add("10-bit Profile" to support(hasTenBitProfile(caps, encoder.type)))
            add("10-bit Input" to support(TEN_BIT_INPUTS.any { it in caps.colorFormats }))
            add("Input Formats" to caps.colorFormats.distinct().joinToString(transform = ::colorFormatName))
            add("Sizes" to "${video.supportedWidths.lower} × ${video.supportedHeights.lower} to ${video.supportedWidths.upper} × ${video.supportedHeights.upper}")
            add("Alignment" to "${video.widthAlignment} × ${video.heightAlignment}")
            sizes.forEach { (label, size) ->
                val isSupported = video.isSizeSupported(size.width, size.height)
                add("$label (${size.label()})" to support(isSupported))
                if (isSupported && encoder.isVideo) {
                    add("$label FPS, Allowed" to video.getSupportedFrameRatesFor(size.width, size.height).run { "Up to ${decimals(upper, 0)}" })
                    add("$label FPS, Measured" to video.getAchievableFrameRatesFor(size.width, size.height)
                        ?.run { "${decimals(lower, 0)} to ${decimals(upper, 0)}" })
                }
            }
            if (encoder.isVideo) add("Guaranteed Performance" to video.supportedPerformancePoints?.joinToString("\n") { it.toString().removePrefix("PerformancePoint") })
            add("Bitrate" to video.bitrateRange.run { "${bitrate(lower)} to ${bitrate(upper)}" })
            add("Bitrate Modes" to BITRATE_MODES.filterKeys(quality::isBitrateModeSupported).values.joinToString())
            add("Quality" to quality.qualityRange.label())
            add("Default Quality" to caps.defaultFormat.takeIf { it.containsKey(MediaFormat.KEY_QUALITY) }?.getInteger(MediaFormat.KEY_QUALITY))
            add("Complexity" to quality.complexityRange.label())
            add("Encoders at Once" to caps.maxSupportedInstances)
            add("Features" to FEATURES.filterValues(caps::isFeatureSupported).keys.joinToString())
        })
    }

    /** Whether RAW mode could record: an encoder must take the RAW size and rate in 10-bit. */
    fun videoCapture(camera: RawCamera): CompatibilityTable {
        val size = camera.photoSize
        val candidates = encoders.filter { it.info.isHardwareAccelerated && it.isVideo }.mapNotNull { encoder ->
            encoder.info.getCapabilitiesForType(encoder.type).takeIf { hasTenBitProfile(it, encoder.type) }?.let { encoder to it }
        }
        val rates = FRAME_RATES.map { fps ->
            fps to candidates.firstOrNull { (_, caps) ->
                reporter.query("areSizeAndRateSupported") { caps.videoCapabilities?.areSizeAndRateSupported(size.width, size.height, fps.toDouble()) } == true
            }?.first
        }
        val encoderFps = rates.lastOrNull { it.second != null }?.first
        val cameraFps = camera.stream.maxFps
        return fields("RAW Video Capture", rates.map { (fps, encoder) ->
            "10-bit Encoder at ${size.label()}, $fps FPS" to (encoder?.info?.name ?: S.UNSUPPORTED.label)
        } + listOf(
            "Fastest RAW Stream" to "$cameraFps FPS",
            RECORDING_RATE to encoderFps?.let { "${minOf(it, cameraFps)} FPS" }.let { it ?: S.UNSUPPORTED.label }
        ))
    }

    private fun hasTenBitProfile(caps: CodecCapabilities, type: String): Boolean = PROFILE_PREFIXES[type]?.let { prefix ->
        caps.profileLevels.orEmpty().any { level ->
            constantName(CodecProfileLevel::class.java, "${prefix}Profile", level.profile)?.let { "10" in it || prefix == "VP9" && it.last() in "23" } == true
        }
    } == true

    private fun profiles(caps: CodecCapabilities, type: String): String? {
        val prefix = PROFILE_PREFIXES[type]
        return caps.profileLevels.orEmpty().groupBy { it.profile }.map { (profile, levels) ->
            val highest = levels.maxOf { it.level }
            val name = prefix?.let { constantName(CodecProfileLevel::class.java, "${it}Profile", profile) } ?: profile.toString()
            val level = prefix?.let { constantName(CodecProfileLevel::class.java, it, highest) { field -> "Level" in field } } ?: highest.toString()
            "$name, up to $level"
        }.joinToString("\n").ifEmpty { null }
    }

    private fun bitrate(value: Int) = if (value >= 1_000_000) "${value / 1_000_000} Mbps" else "${value / 1_000} kbps"

    @SuppressLint("InlinedApi")
    companion object {
        const val RECORDING_RATE = "Highest Recording Rate"
        private val UHD = Size(3840, 2160)
        private val FRAME_RATES = listOf(24, 30, 48, 60)
        private val TEN_BIT_INPUTS = setOf(CodecCapabilities.COLOR_FormatYUVP010, CodecCapabilities.COLOR_FormatYUVP210,
            CodecCapabilities.COLOR_Format32bitABGR2101010)
        private val COLOR_FORMATS = mapOf(
            CodecCapabilities.COLOR_FormatSurface to "Surface",
            CodecCapabilities.COLOR_FormatYUV420Flexible to "8-bit 4:2:0",
            CodecCapabilities.COLOR_FormatYUVP010 to "10-bit 4:2:0 (P010)",
            CodecCapabilities.COLOR_FormatYUVP210 to "10-bit 4:2:2 (P210)",
            CodecCapabilities.COLOR_Format32bitABGR2101010 to "10-bit RGB"
        )
        private val BITRATE_MODES = mapOf(
            EncoderCapabilities.BITRATE_MODE_CQ to "Constant Quality",
            EncoderCapabilities.BITRATE_MODE_VBR to "Variable",
            EncoderCapabilities.BITRATE_MODE_CBR to "Constant",
            EncoderCapabilities.BITRATE_MODE_CBR_FD to "Constant with Frame Drops"
        )
        private val FEATURES = mapOf(
            "HLG Editing" to CodecCapabilities.FEATURE_HlgEditing,
            "HDR Editing" to CodecCapabilities.FEATURE_HdrEditing,
            "Dynamic Color Tags" to CodecCapabilities.FEATURE_DynamicColorAspects,
            "Quantizer Limits" to CodecCapabilities.FEATURE_QpBounds,
            "Detached Surface" to CodecCapabilities.FEATURE_DetachedSurface,
            "Intra Refresh" to CodecCapabilities.FEATURE_IntraRefresh
        )
        private val PROFILE_PREFIXES = mapOf(
            MediaFormat.MIMETYPE_VIDEO_HEVC to "HEVC", MediaFormat.MIMETYPE_VIDEO_AVC to "AVC",
            MediaFormat.MIMETYPE_VIDEO_AV1 to "AV1", MediaFormat.MIMETYPE_VIDEO_VP9 to "VP9",
            MediaFormat.MIMETYPE_VIDEO_VP8 to "VP8", MediaFormat.MIMETYPE_VIDEO_APV to "APV",
            MediaFormat.MIMETYPE_VIDEO_DOLBY_VISION to "DolbyVision", MediaFormat.MIMETYPE_VIDEO_MPEG4 to "MPEG4",
            MediaFormat.MIMETYPE_VIDEO_H263 to "H263"
        )
        private val TYPE_NAMES = mapOf(
            MediaFormat.MIMETYPE_IMAGE_ANDROID_HEIC to "HEIC", MediaFormat.MIMETYPE_IMAGE_AVIF to "AVIF",
            MediaFormat.MIMETYPE_VIDEO_HEVC to "HEVC", MediaFormat.MIMETYPE_VIDEO_AVC to "H.264",
            MediaFormat.MIMETYPE_VIDEO_AV1 to "AV1", MediaFormat.MIMETYPE_VIDEO_APV to "APV",
            MediaFormat.MIMETYPE_VIDEO_VP9 to "VP9", MediaFormat.MIMETYPE_VIDEO_VP8 to "VP8",
            MediaFormat.MIMETYPE_VIDEO_DOLBY_VISION to "Dolby Vision", MediaFormat.MIMETYPE_VIDEO_MPEG4 to "MPEG-4",
            MediaFormat.MIMETYPE_VIDEO_H263 to "H.263"
        )

        fun typeName(type: String) = TYPE_NAMES[type.lowercase()] ?: type

        fun colorFormatName(format: Int): String = COLOR_FORMATS[format]
            ?: constantName(CodecCapabilities::class.java, "COLOR_Format", format) ?: "0x${Integer.toHexString(format)}"

        /** Android's own name for a value, without its [prefix]. The public constants are the only list of them. */
        private fun constantName(owner: Class<*>, prefix: String, value: Int, isWanted: (String) -> Boolean = { true }): String? =
            owner.fields.firstOrNull {
                it.type == Int::class.javaPrimitiveType && it.name.startsWith(prefix) && isWanted(it.name) && it.getInt(null) == value
            }?.name?.removePrefix(prefix)
    }
}
