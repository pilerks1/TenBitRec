package com.pilerks1.tenbitrec.data.calibration

import android.os.Build
import com.pilerks1.tenbitrec.camera.camera2.RAW_CAMERA_ID
import com.pilerks1.tenbitrec.camera.model.RawFormat
import com.pilerks1.tenbitrec.data.diagnostics.ErrorReporter
import com.pilerks1.tenbitrec.data.diagnostics.IssueCode
import com.pilerks1.tenbitrec.data.storage.PrivateDocumentStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The saved calibrations of RAW mode's camera, one for each RAW format, process-wide. A system update can change
 * how the camera behaves, so one from another Android build is ignored.
 */
class CalibrationRepository(private val store: PrivateDocumentStore, private val reporter: ErrorReporter) {
    private val mutex = Mutex()
    private var isLoaded = false
    private val _state = MutableStateFlow<Map<RawFormat, SensorCalibration>>(emptyMap())
    val state = _state.asStateFlow()

    /** Reads the saved ones, once per process. */
    suspend fun load() = mutex.withLock {
        if (isLoaded) return@withLock
        _state.value = RawFormat.entries.mapNotNull { read(it) }.associateBy { it.format }
        isLoaded = true
    }

    suspend fun save(calibration: SensorCalibration) = mutex.withLock {
        _state.update { it + (calibration.format to calibration) }
        try {
            store.write(idOf(calibration.format), SensorCalibrationCodec.encode(ENVIRONMENT, calibration))
        } catch (error: Exception) {
            // It applies until the app closes.
            reporter.report(IssueCode.CALIBRATION, "saveCalibration", error)
        }
    }

    private suspend fun read(format: RawFormat): SensorCalibration? = try {
        store.read(idOf(format))?.let { SensorCalibrationCodec.decode(it, ENVIRONMENT) }
    } catch (error: Exception) {
        reporter.report(IssueCode.CALIBRATION, "readCalibration", error, notify = false)
        null
    }

    private fun idOf(format: RawFormat) = "camera-$RAW_CAMERA_ID-${format.storageId}"

    companion object {
        /** The app always uses the camera's one full RAW size, so the size isn't part of it. */
        val ENVIRONMENT: String = listOf(Build.FINGERPRINT, RAW_CAMERA_ID).joinToString("|")
    }
}
