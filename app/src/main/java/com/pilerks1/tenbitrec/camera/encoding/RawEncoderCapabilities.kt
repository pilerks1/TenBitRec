package com.pilerks1.tenbitrec.camera.encoding

import android.media.MediaCodecInfo
import android.media.MediaCodecInfo.CodecCapabilities
import android.media.MediaCodecInfo.EncoderCapabilities
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Build
import android.util.Range
import android.util.Size
import com.pilerks1.tenbitrec.camera.model.PhotoEncoding
import com.pilerks1.tenbitrec.camera.processing.PhotoEncoderLimits

/** The phone's hardware HEIC encoder, as Android describes it. */
class HeicEncoder(info: MediaCodecInfo) : PhotoEncoderLimits {
    private val capabilities: CodecCapabilities = info.getCapabilitiesForType(MediaFormat.MIMETYPE_IMAGE_ANDROID_HEIC)
    private val video = checkNotNull(capabilities.videoCapabilities)
    private val encoder = checkNotNull(capabilities.encoderCapabilities)

    val name: String = info.name
    val colorFormats: Set<Int> = capabilities.colorFormats.toSet()
    val widths: Range<Int> = video.supportedWidths
    val heights: Range<Int> = video.supportedHeights
    /** Even, for 4:2:0. */
    override val alignment = Size(even(video.widthAlignment), even(video.heightAlignment))
    val quality: Range<Int> = encoder.qualityRange
    override val defaultQuality: Int? = capabilities.defaultFormat.takeIf { it.containsKey(MediaFormat.KEY_QUALITY) && quality.upper > quality.lower }
        ?.let { (it.getInteger(MediaFormat.KEY_QUALITY) - quality.lower) * 100 / (quality.upper - quality.lower) }
    val bitrates: Range<Int> = video.bitrateRange
    val hasConstantQuality: Boolean = encoder.isBitrateModeSupported(EncoderCapabilities.BITRATE_MODE_CQ)
    val maxInstances: Int = capabilities.maxSupportedInstances

    /** The input format for pixels in ordinary memory, or null where the encoder doesn't take this bit depth. */
    fun inputFormat(encoding: PhotoEncoding): Int? = when {
        encoding.bitDepth == 8 -> CodecCapabilities.COLOR_FormatYUV420Flexible
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> CodecCapabilities.COLOR_FormatYUVP010
        else -> null
    }?.takeIf { it in colorFormats }

    override fun photoSize(raw: Size): Size? =
        Size(raw.width - raw.width % alignment.width, raw.height - raw.height % alignment.height)
            .takeIf { video.isSizeSupported(it.width, it.height) }

    private fun even(alignment: Int) = if (alignment % 2 == 0) alignment else alignment * 2
}

/** One encoder for one kind of image or video. */
class DeviceEncoder(val info: MediaCodecInfo, val type: String) {
    val isVideo: Boolean get() = type.startsWith("video/", ignoreCase = true)
}

/** The phone's encoders. Software ones are never used (docs/plan/raw/encoding.md, Licensing). */
object RawEncoderCapabilities {
    fun encoders(): List<DeviceEncoder> = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
        .filter { it.isEncoder && !it.isAlias }
        .flatMap { info -> info.supportedTypes.map { DeviceEncoder(info, it) } }
        .filter { it.isVideo || it.type.startsWith("image/", ignoreCase = true) }
        .sortedWith(compareBy({ it.isVideo }, { it.type }, { it.info.name }))

    fun heicEncoder(): HeicEncoder? = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.firstOrNull { info ->
        info.isEncoder && info.isHardwareAccelerated && !info.isAlias &&
            info.supportedTypes.any { it.equals(MediaFormat.MIMETYPE_IMAGE_ANDROID_HEIC, ignoreCase = true) }
    }?.let(::HeicEncoder)
}
