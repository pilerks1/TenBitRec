package com.pilerks1.tenbitrec.data.compatibility

import android.content.Context
import android.hardware.camera2.CameraManager
import com.pilerks1.tenbitrec.camera.camera2.RAW_CAMERA_ID
import com.pilerks1.tenbitrec.camera.encoding.DeviceEncoder
import com.pilerks1.tenbitrec.camera.encoding.RawEncoderCapabilities
import com.pilerks1.tenbitrec.camera.processing.EngineResult
import com.pilerks1.tenbitrec.camera.processing.RawModeSupport
import com.pilerks1.tenbitrec.camera.processing.RawProcessingEngine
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
import com.pilerks1.tenbitrec.camera.camerax.CameraXProvider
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
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.withContext
import com.pilerks1.tenbitrec.data.compatibility.CompatibilityStatus as S

/** Capability queries, and tests on made-up images. Opens no camera: constructing a use case never attaches it to a camera. */
class CompatibilityScanner(
    private val context: Context,
    private val store: PrivateDocumentStore,
    private val engine: RawProcessingEngine,
    private val engineCollector: EngineReportCollector,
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

    /**
     * A driver that crashes takes the app down, and a required scan runs again at the next start, so a crashed
     * check is remembered and skipped until the user refreshes. [crashed] is the result then.
     */
    private suspend fun <T> onGpu(isRetry: Boolean, crashed: suspend () -> T, check: suspend () -> T): T {
        if (!isRetry && store.exists(ENGINE_CHECK_ID)) return crashed()
        store.write(ENGINE_CHECK_ID, "{}")
        return try { check() } finally { withContext(NonCancellable) { store.delete(ENGINE_CHECK_ID) } }
    }

    private suspend fun camera2Tables(cameraId: String, metadata: CameraMetadata) =
        Camera2ReportCollector(metadata, CameraCatalog.get(context), context.getSystemService(CameraManager::class.java), reporter).collect(cameraId) +
        DeviceReportCollector(context, engine, reporter).collect()

    private class RawReport(val checks: List<PhotoOutputCheck>, val tables: List<CompatibilityTable>, val gpu: List<CompatibilityTable>, val isSupported: Boolean)

    /** RAW mode always uses its own camera, whichever is the default one. */
    private inner class RawSetup {
        val metadata = CameraCatalog.get(context).camera(RAW_CAMERA_ID).metadata.getOrNull()
        private val heic = RawEncoderCapabilities.heicEncoder()
        val support = RawModeSupport.read(CameraCatalog.get(context), heic)
        val photos = if (metadata != null && heic != null && support is RawModeSupport.Available)
            PhotoReportCollector(context, metadata, support, heic, engine, reporter) else null
    }

    private suspend fun rawReport(setup: RawSetup, encoders: List<DeviceEncoder>, isRefresh: Boolean, onStep: () -> Unit): RawReport {
        val metadata = setup.metadata
        val support = setup.support
        val photos = setup.photos
        val camera = (support as? RawModeSupport.Available)?.camera(null)
        engine.awaitIdle()
        val gpu = onGpu(isRefresh, crashed = { GpuReport(engineCollector.crashed(), photos?.photos(canUseGpu = false, onStep), null) }) {
            val tables = engineCollector.collect(camera)
            onStep()
            val canRun = (engine.describeDevice() as? EngineResult.Success)?.let { it.value.missingBaseline == null } == true
            GpuReport(tables, photos?.photos(canRun, onStep), if (canRun) photos?.zeroCopy(encoders, onStep) else null)
        }
        engine.releaseWhenIdle()
        val encoderCollector = EncoderReportCollector(encoders, reporter)
        val capture = camera?.let { encoderCollector.videoCapture(it) }
        val recording = capture?.rows?.firstOrNull { it.first() == EncoderReportCollector.RECORDING_RATE }?.last()
        val cameraTables = metadata?.let {
            val collector = RawReportCollector(it, support, context.getSystemService(CameraManager::class.java), reporter)
            listOf(collector.supportTable(gpu.zeroCopy?.summary.orEmpty(), recording)) + collector.formats() + collector.sessions() +
                SensorReportCollector(it, reporter).collect()
        }.orEmpty()
        return RawReport(gpu.photos?.checks.orEmpty(), cameraTables + listOfNotNull(gpu.photos?.table) + gpu.zeroCopy?.tables.orEmpty() +
            encoderCollector.encoderTables(camera?.photoSize) + listOfNotNull(capture), gpu.tables, camera != null)
    }

    private class GpuReport(val tables: List<CompatibilityTable>, val photos: PhotoReportCollector.PhotoResult?, val zeroCopy: PhotoReportCollector.ZeroCopyResult?)

    /**
     * [isRefresh] is the user's own scan. [onCapabilities] counts the steps before the combinations, which
     * [onProgress] counts. Tests that can't run here are left out, so the first count can end early.
     */
    suspend fun scan(isRefresh: Boolean, onCapabilities: (CapabilityProgress) -> Unit, onProgress: (CompatibilityReport) -> Unit): CompatibilityReport =
        withContext(Dispatchers.Default) {
            val provider = ProcessCameraProvider.getInstance(context).await()
            val info = CameraXProvider.defaultBackCamera(provider)
            val cameraId = info.cameraId
            suspend fun <T> query(source: String, block: suspend () -> T): T? = try { block() } catch (error: Exception) {
                if (error is CancellationException) throw error
                reporter.report(IssueCode.CAPABILITY_QUERY, "compatibilityQuery", error,
                    mapOf("query" to source), notify = false)
                null
            }
            val encoders = RawEncoderCapabilities.encoders()
            val rawSetup = query("RAW setup") { RawSetup() }
            var progress = CapabilityProgress(0, TABLE_STEPS + (rawSetup?.photos?.stepCount(encoders) ?: 0))
            onCapabilities(progress)
            fun step() {
                progress = progress.copy(done = progress.done + 1)
                onCapabilities(progress)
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
            step()
            val camera2 = query("Camera2 tables") { camera2Tables(cameraId, metadata) }.orEmpty()
            step()
            val cameraX = query("CameraX tables") { CameraXReportCollector(metadata, reporter)
                .collect(preview, boost, audioCodecs) }.orEmpty()
            val candidates = buildList {
                for (ratio in RecordingAspectRatio.entries) for (codec in codecs)
                    for (stabilization in listOf(false, true)) for (resolution in Resolution.entries)
                        for (color in colors) for (fps in CompatibilityConfiguration.SCAN_FPS) {
                            add(CaptureConfiguration(fps = fps, aspectRatio = ratio, resolution = resolution,
                                videoCodec = codec, encoding = color.encoding, bitDepth = color.bitDepth,
                                isStabilizationEnabled = stabilization))
                        }
            }
            val raw = rawSetup?.let { query("RAW tables") { rawReport(it, encoders, isRefresh, ::step) } } ?: RawReport(emptyList(), emptyList(), emptyList(), false)
            var report = CompatibilityReport(environment = environment, cameraId = cameraId,
                startedAt = System.currentTimeMillis(), total = candidates.size,
                videoCodecs = videoCodecs, colors = colors.map { color ->
                    CompatibilityColor(color.encoding.storageId, color.bitDepth,
                        "${color.encoding.displayName} ${color.bitDepth}-bit")
                },
                cameraX = cameraX, camera2 = camera2, raw = raw.tables, photoChecks = raw.checks, gpu = raw.gpu, isRawSupported = raw.isSupported)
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

    private companion object {
        /** Raise when changed scan code could give the same phone different results or table text. */
        const val SCAN_RULES_VERSION = 13
        /** CameraX's capabilities, the Camera2 tables and the GPU tables. */
        const val TABLE_STEPS = 3
        /** Exists while the GPU is being checked. */
        const val ENGINE_CHECK_ID = "engine-check"
    }

}
