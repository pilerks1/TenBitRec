package com.pilerks1.tenbitrec.data.compatibility

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.os.Build
import android.util.Range
import androidx.camera.camera2.interop.cameraId
import androidx.camera.core.CameraInfo
import androidx.camera.lifecycle.ProcessCameraProvider
import com.pilerks1.tenbitrec.BuildConfig
import com.pilerks1.tenbitrec.camera.camera2.CameraCapabilitiesReader
import com.pilerks1.tenbitrec.camera.camera2.CameraCatalog
import com.pilerks1.tenbitrec.camera.camera2.CameraMetadata
import com.pilerks1.tenbitrec.camera.camerax.CameraXPreviewConfiguration
import com.pilerks1.tenbitrec.camera.camerax.CameraXRecordingConfiguration
import com.pilerks1.tenbitrec.camera.camerax.CameraXSessionFactory
import com.pilerks1.tenbitrec.camera.camerax.DefaultBackCameraRepository
import com.pilerks1.tenbitrec.camera.model.CaptureConfiguration
import com.pilerks1.tenbitrec.camera.model.LowLightBoostPolicy
import com.pilerks1.tenbitrec.camera.model.RecordingAspectRatio
import com.pilerks1.tenbitrec.camera.model.Resolution
import com.pilerks1.tenbitrec.camera.model.StabilizationMode
import com.pilerks1.tenbitrec.camera.model.StabilizationSupport
import com.pilerks1.tenbitrec.camera.model.VideoColorOption
import com.pilerks1.tenbitrec.data.diagnostics.ErrorReporter
import com.pilerks1.tenbitrec.data.diagnostics.IssueCode
import com.pilerks1.tenbitrec.data.storage.PrivateDocumentStore
import com.pilerks1.tenbitrec.data.storage.StorageManager.Companion.COMPATIBILITY_REPORT_ID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.withContext
import com.pilerks1.tenbitrec.data.compatibility.CompatibilityStatus as S

/** Capability queries only. Constructing a use case never attaches it to a camera. */
class CompatibilityScanner(
    private val context: Context,
    private val store: PrivateDocumentStore,
    private val reporter: ErrorReporter
) {
    /** A saved report from any other environment is outdated. */
    val environment: String = listOf(Build.MANUFACTURER, Build.MODEL, Build.FINGERPRINT,
        Build.VERSION.SDK_INT, BuildConfig.VERSION_CODE, BuildConfig.CAMERAX_VERSION, SCAN_RULES_VERSION).joinToString("|")

    suspend fun read(): CompatibilityReport? {
        val json = store.read(COMPATIBILITY_REPORT_ID) ?: return null
        return try { CompatibilityReportCodec.decode(json) } catch (error: Exception) {
            reporter.report(IssueCode.COMPATIBILITY_CACHE, "readCompatibilityReport", error, notify = false)
            null
        }
    }

    suspend fun scan(onProgress: (CompatibilityReport) -> Unit): CompatibilityReport =
        withContext(Dispatchers.Default) {
            val provider = ProcessCameraProvider.getInstance(context).await()
            val info = DefaultBackCameraRepository(context).cameraInfo(provider)
            val cameraId = info.cameraId
            fun <T> query(source: String, block: () -> T): T? = try { block() } catch (error: Exception) {
                if (error is CancellationException) throw error
                reporter.report(IssueCode.CAPABILITY_QUERY, "compatibilityQuery", error,
                    mapOf("query" to source), notify = false)
                null
            }
            val videoCodecs = CameraXRecordingConfiguration.supportedVideoMimeTypes()
            val audioCodecs = CameraXRecordingConfiguration.supportedAudioMimeTypes()
            val codecs = listOf<String?>(null) + videoCodecs
            val unsupportedCodecs = mutableSetOf<String?>()
            val capabilities = codecs.associateWith { codec ->
                query("Recorder.getVideoCapabilities(${codec ?: "Auto"})") {
                    CameraXRecordingConfiguration.videoCapabilities(info, codec).also { if (it == null) unsupportedCodecs += codec }
                }
            }
            val colorsByCodec = codecs.associateWith { codec ->
                capabilities[codec]?.let { caps -> query("VideoCapabilities.getSupportedDynamicRanges($codec)") {
                    CameraXRecordingConfiguration.colors(caps, codec)
                } }
            }
            val colors = colorsByCodec.values.filterNotNull().flatten().distinct()
                .sortedWith(compareBy({ it.bitDepth }, { it.encoding.storageId }))
            check(colors.isNotEmpty()) { "No recording capabilities" }
            val boost = query("CameraInfo.isLowLightBoostSupported") { LowLightBoostPolicy.isSupported(info.isLowLightBoostSupported) }
            val preview = query("CameraXPreviewConfiguration.queryOptions") { CameraXPreviewConfiguration.queryOptions(info) }
            val stabilization = preview?.stabilization
            val metadata = CameraCatalog.get(context).camera(cameraId).metadata.getOrThrow()
            val fpsRanges = CameraCapabilitiesReader.readFpsRanges(metadata)
            val camera2 = Camera2ReportCollector(metadata, reporter).collect(cameraId) + CompatibilityTable("Preview", listOf("Field", "Value"), listOf(
                listOf("Dynamic Ranges", preview?.dynamicRanges?.joinToString { it.displayName } ?: S.UNKNOWN.label),
                listOf("Preview FPS", preview?.frameRates?.joinToString { "[${it.lower}, ${it.upper}]" } ?: S.UNKNOWN.label)
            ))
            val cameraX = listOf(
                CompatibilityTable("Capabilities", listOf("Field", "Value"), listOf(
                    listOf("Stabilization", stabilizationType(stabilization, query("Optical stabilization") { hasOpticalStabilization(metadata) })),
                    listOf("AE Boost", support(boost))
                )),
                CompatibilityTable("Video Codecs", listOf("Codec"), listOf(listOf("Auto")) + videoCodecs.map { listOf(it) }),
                CompatibilityTable("Audio Codecs", listOf("Codec"), listOf(listOf("Auto")) + audioCodecs.map { listOf(it) }),
                CompatibilityTable("Environment", listOf("Field", "Value"), listOf(
                    listOf("Device", "${Build.MANUFACTURER} ${Build.MODEL}"),
                    listOf("Android", "${Build.VERSION.RELEASE} · API ${Build.VERSION.SDK_INT}"),
                    listOf("CameraX", BuildConfig.CAMERAX_VERSION), listOf("App", BuildConfig.VERSION_NAME)
                ))
            )
            val candidates = buildList {
                for (ratio in RecordingAspectRatio.entries) for (codec in codecs)
                    for (stabilization in listOf(false, true)) for (resolution in Resolution.entries)
                        for (color in colors) for (fps in CompatibilityConfiguration.SCAN_FPS) {
                            add(CaptureConfiguration(fps = fps, aspectRatio = ratio, resolution = resolution,
                                videoCodec = codec, encoding = color.encoding, bitDepth = color.bitDepth,
                                isStabilizationEnabled = stabilization))
                        }
            }
            var report = CompatibilityReport(environment = environment, cameraId = cameraId,
                startedAt = System.currentTimeMillis(), total = candidates.size,
                videoCodecs = videoCodecs, colors = colors.map { color ->
                    CompatibilityColor(color.encoding.storageId, color.bitDepth,
                        "${color.encoding.displayName} ${color.bitDepth}-bit")
                },
                cameraX = cameraX, camera2 = camera2)
            onProgress(report)
            val results = mutableListOf<CompatibilityCombination>()
            val qualitySupport = mutableMapOf<String, Boolean?>()
            for (capture in candidates) {
                currentCoroutineContext().ensureActive()
                val config = CompatibilityConfiguration.of(capture)
                val color = VideoColorOption(capture.bitDepth, capture.encoding)
                val caps = capabilities[config.codec]
                val supportedColors = colorsByCodec[config.codec]
                var status = when {
                    config.codec in unsupportedCodecs -> S.UNSUPPORTED
                    caps == null || supportedColors == null -> S.UNKNOWN
                    color !in supportedColors -> S.UNSUPPORTED
                    else -> S.SUPPORTED
                }
                if (caps != null && status == S.SUPPORTED) {
                    val qualityKey = "${config.codec}|${config.resolution}|${config.encoding}|${config.depth}"
                    if (!qualitySupport.containsKey(qualityKey)) {
                        qualitySupport[qualityKey] = query("VideoCapabilities quality($qualityKey)") {
                            CameraXRecordingConfiguration.isResolutionSupported(caps, capture)
                        }
                    }
                    status = when (qualitySupport[qualityKey]) { true -> S.SUPPORTED; false -> S.UNSUPPORTED; null -> S.UNKNOWN }
                }
                if (config.stabilization && stabilization == null && status == S.SUPPORTED) status = S.UNKNOWN
                var mode = StabilizationMode.OFF
                if (status == S.SUPPORTED) {
                    try {
                        val supported = CameraXSessionFactory.supportedStabilization(info, capture,
                            stabilization ?: StabilizationSupport())
                        status = if (supported == null) S.UNSUPPORTED else frameRateStatus(info, capture, supported, fpsRanges)
                        if (supported != null && status != S.UNSUPPORTED) mode = supported
                    } catch (error: Exception) {
                        if (error is CancellationException) throw error
                        status = S.UNKNOWN
                        reporter.report(IssueCode.CAPABILITY_QUERY, "compatibilitySession", error, notify = false)
                    }
                }
                val boostStatus = when {
                    status == S.UNSUPPORTED || boost == false || !LowLightBoostPolicy.isFpsCompatible(config.fps) -> S.UNSUPPORTED
                    status == S.UNKNOWN || boost == null -> S.UNKNOWN
                    else -> S.CONDITIONAL
                }
                results += CompatibilityCombination(config, status, boostStatus, mode)
                if (results.size % 24 == 0) onProgress(report.copy(combinations = results.toList()))
            }
            report = report.copy(completedAt = System.currentTimeMillis(), combinations = results.toList())
            store.write(COMPATIBILITY_REPORT_ID, CompatibilityReportCodec.encode(report))
            onProgress(report)
            report
        }

    /** Called only for a session that binds, so the frame rate alone decides the result. */
    private fun frameRateStatus(
        info: CameraInfo,
        capture: CaptureConfiguration,
        mode: StabilizationMode,
        camera2Ranges: List<Range<Int>>
    ): S = when {
        // Without a usable Camera2 list there is nothing to compare, so a session that binds is supported.
        camera2Ranges.isEmpty() -> S.SUPPORTED
        Range(capture.fps, capture.fps) in
            info.getSupportedFrameRateRanges(CameraXSessionFactory.session(capture, mode)) -> S.SUPPORTED
        camera2Ranges.any { capture.fps in it } -> S.CAMERA2_FPS
        else -> S.UNSUPPORTED
    }

    private fun hasOpticalStabilization(metadata: CameraMetadata): Boolean? =
        metadata[CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION]
            ?.contains(CameraCharacteristics.LENS_OPTICAL_STABILIZATION_MODE_ON)

    private fun stabilizationType(support: StabilizationSupport?, optical: Boolean?): String {
        val digital = support?.let { it.preview || it.video }
        return when {
            digital == null || optical == null -> S.UNKNOWN.label
            digital && optical -> "Optical and Digital"
            optical -> "Optical Only"
            digital -> "Digital Only"
            else -> "None"
        }
    }

    private companion object {
        /** Raise when changed scan code could give the same phone different results or table text. */
        const val SCAN_RULES_VERSION = 6
    }

    private fun support(value: Boolean?): String = when (value) {
        true -> S.SUPPORTED.label; false -> S.UNSUPPORTED.label; null -> S.UNKNOWN.label
    }
}
