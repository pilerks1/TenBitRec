package com.pilerks1.tenbitrec.data.compatibility

import android.content.Context
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraExtensionCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.params.ColorSpaceProfiles
import android.hardware.camera2.params.DynamicRangeProfiles
import android.hardware.camera2.params.MandatoryStreamCombination
import android.hardware.camera2.params.MultiResolutionStreamConfigurationMap
import android.hardware.camera2.params.RecommendedStreamConfigurationMap
import android.hardware.camera2.params.StreamConfigurationMap
import android.media.CamcorderProfile
import android.media.EncoderProfiles
import android.os.Build
import android.view.SurfaceHolder
import androidx.annotation.RequiresApi
import java.lang.reflect.Array as ReflectArray

/**
 * Everything Android tells an app about the phone's cameras, as raw text: listed, physical and
 * unlisted cameras, every key with its value, the manufacturer's own keys, and every stream. Opens no camera.
 * A value that can't be read is replaced by its error.
 */
internal class CameraDump(private val context: Context) {
    private val manager = context.getSystemService(CameraManager::class.java)

    fun writeTo(out: Appendable) {
        out.line("build.fingerprint=${Build.FINGERPRINT}")
        out.line("build.model=${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE}, ${Build.HARDWARE})")
        out.line("build.sdk=${Build.VERSION.SDK_INT}")
        context.packageManager.systemAvailableFeatures.mapNotNull { it.name }.filter { "camera" in it }.sorted().forEach { out.line("feature=$it") }
        val listed = manager.cameraIdList.toList()
        out.line("cameraIdList=$listed")
        out.line("concurrentCameraIds=${attempt { manager.concurrentCameraIds }}")
        val readable = listed.mapNotNull { id -> characteristics(id)?.let { id to it } }
        val physical = readable.flatMap { (_, camera) -> camera.physicalCameraIds }.distinct() - listed.toSet()
        out.line("physicalOnlyIds=$physical")
        // Android answers for some cameras it doesn't list. Their IDs can only be guessed.
        val unlisted = (0..HIGHEST_GUESSED_ID).map(Int::toString).filter { it !in listed && it !in physical && characteristics(it) != null }
        out.line("unlistedIds=$unlisted (tried 0 to $HIGHEST_GUESSED_ID)")
        (listed.map { it to "listed" } + physical.map { it to "physical only" } + unlisted.map { it to "unlisted" }).forEach { (id, kind) -> camera(out, id, kind) }
    }

    private fun characteristics(id: String): CameraCharacteristics? = try {
        manager.getCameraCharacteristics(id)
    } catch (_: Exception) {
        null // No such camera, or not for apps.
    }

    private fun camera(out: Appendable, id: String, kind: String) {
        out.line("")
        out.line("camera $id ($kind)")
        val camera = characteristics(id) ?: return out.line("not readable")
        out.line("physicalCameraIds=${camera.physicalCameraIds}")
        camera.keys.sortedBy { it.name }.forEach { key -> out.line("${key.name}=${attempt { text(camera.get(key)) }}") }
        out.line("keysNeedingPermission=${attempt { camera.keysNeedingPermission.map { it.name } }}")
        names(out, "requestKey", camera.availableCaptureRequestKeys.orEmpty().map(CaptureRequest.Key<*>::getName))
        names(out, "resultKey", camera.availableCaptureResultKeys.orEmpty().map(CaptureResult.Key<*>::getName))
        names(out, "sessionKey", camera.availableSessionKeys.orEmpty().map(CaptureRequest.Key<*>::getName))
        names(out, "physicalRequestKey", camera.availablePhysicalCameraRequestKeys.orEmpty().map(CaptureRequest.Key<*>::getName))
        if (Build.VERSION.SDK_INT >= 35) names(out, "sessionCharacteristicsKey", camera.availableSessionCharacteristicsKeys.orEmpty().map { it.name })
        for (useCase in 0..HIGHEST_USE_CASE) attempt { camera.getRecommendedStreamConfigurationMap(useCase) }
            .let { if (it is RecommendedStreamConfigurationMap) out.line("recommendedStreams[$useCase]=${recommended(it)}") }
        if (Build.VERSION.SDK_INT >= 31) {
            extensions(out, id)
            profiles(out, id)
        }
    }

    private fun names(out: Appendable, label: String, names: List<String>) = names.sorted().forEach { out.line("$label=$it") }

    private fun recommended(map: RecommendedStreamConfigurationMap) = map.outputFormats.joinToString { format ->
        "$format: ${map.getOutputSizes(format)?.joinToString(" ")}"
    }

    @RequiresApi(31)
    private fun extensions(out: Appendable, id: String) {
        val extensions = attempt { manager.getCameraExtensionCharacteristics(id) } as? CameraExtensionCharacteristics ?: return
        extensions.supportedExtensions.forEach { extension ->
            out.line("extension[$extension].preview=${attempt { extensions.getExtensionSupportedSizes(extension, SurfaceHolder::class.java) }}")
            for (format in EXTENSION_FORMATS) out.line("extension[$extension].format[$format]=${attempt { extensions.getExtensionSupportedSizes(extension, format) }}")
        }
    }

    @RequiresApi(31)
    private fun profiles(out: Appendable, id: String) {
        val number = id.toIntOrNull() ?: return
        for (quality in PROFILE_QUALITIES) {
            if (attempt { CamcorderProfile.hasProfile(number, quality) } != true) continue
            val profiles = attempt { CamcorderProfile.getAll(id, quality) } as? EncoderProfiles ?: continue
            profiles.videoProfiles.filterNotNull().forEach { video ->
                val color = if (Build.VERSION.SDK_INT >= 33) " bitDepth=${video.bitDepth} chroma=${video.chromaSubsampling} hdr=${video.hdrFormat}" else ""
                out.line("profile[$quality].video=${video.mediaType} ${video.width}x${video.height} fps=${video.frameRate} bitrate=${video.bitrate} profile=${video.profile}$color")
            }
            profiles.audioProfiles.filterNotNull().forEach { audio ->
                out.line("profile[$quality].audio=${audio.mediaType} rate=${audio.sampleRate} channels=${audio.channels} bitrate=${audio.bitrate} profile=${audio.profile}")
            }
        }
    }

    /** Android's own text where it says something, and otherwise what is inside. */
    private fun text(value: Any?): String = when {
        value == null -> "null"
        value.javaClass.isArray -> (0 until ReflectArray.getLength(value)).joinToString(prefix = "[", postfix = "]") { text(ReflectArray.get(value, it)) }
        value is StreamConfigurationMap -> streams(value)
        value is MandatoryStreamCombination -> "${value.description}: ${value.streamsInformation.joinToString { "${it.format} ${it.availableSizes.maxByOrNull { size -> size.width.toLong() * size.height }}" }}"
        Build.VERSION.SDK_INT >= 33 && value is DynamicRangeProfiles ->
            value.supportedProfiles.joinToString { "$it with ${value.getProfileCaptureRequestConstraints(it)} latency=${value.isExtraLatencyPresent(it)}" }
        Build.VERSION.SDK_INT >= 34 && value is ColorSpaceProfiles -> value.getSupportedColorSpaces(0).joinToString { space ->
            "$space formats=${value.getSupportedImageFormatsForColorSpace(space)}"
        }
        Build.VERSION.SDK_INT >= 31 && value is MultiResolutionStreamConfigurationMap -> value.outputFormats.joinToString { "$it: ${value.getOutputInfo(it)}" }
        else -> value.toString()
    }

    /** Formats by number, because Android has no names for the manufacturer's. */
    private fun streams(map: StreamConfigurationMap): String = buildString {
        for (format in map.outputFormats) {
            val sizes = map.getOutputSizes(format).orEmpty().toList() + map.getHighResolutionOutputSizes(format).orEmpty()
            append("\n  output format=$format (0x${Integer.toHexString(format)})")
            sizes.distinct().forEach { append(" $it/min=${map.getOutputMinFrameDuration(format, it)}/stall=${map.getOutputStallDuration(format, it)}") }
        }
        for (format in map.inputFormats) append("\n  input format=$format ${map.getInputSizes(format)?.joinToString(" ")} to ${map.getValidOutputFormatsForInput(format).joinToString()}")
        for (size in map.highSpeedVideoSizes) append("\n  highSpeed $size ${map.getHighSpeedVideoFpsRangesFor(size).joinToString(" ")}")
    }

    /** The result, or the error's text: one unreadable value must not end the dump. */
    private fun attempt(read: () -> Any?): Any? = try { read() } catch (error: Exception) { "<${error.javaClass.simpleName}: ${error.message}>" }

    private fun Appendable.line(text: String) {
        append(text).append('\n')
    }

    private companion object {
        const val HIGHEST_GUESSED_ID = 255
        /** RecommendedStreamConfigurationMap's public use cases, then the manufacturer's first ones. */
        const val HIGHEST_USE_CASE = 40
        val EXTENSION_FORMATS = listOf(ImageFormat.JPEG, ImageFormat.YUV_420_888)
        /** Every public quality, time lapse and high speed included. */
        val PROFILE_QUALITIES = (0..13) + (1000..1013) + (2000..2008)
    }
}
