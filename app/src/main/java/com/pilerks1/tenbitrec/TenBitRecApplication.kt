package com.pilerks1.tenbitrec

import android.app.Application
import android.content.Context
import androidx.camera.core.CameraXConfig
import com.pilerks1.tenbitrec.camera.camerax.CameraXProvider
import com.pilerks1.tenbitrec.camera.encoding.RawOutputCoordinator
import com.pilerks1.tenbitrec.camera.processing.RawProcessingEngine
import com.pilerks1.tenbitrec.data.compatibility.CompatibilityRepository
import com.pilerks1.tenbitrec.data.compatibility.CompatibilityScanner
import com.pilerks1.tenbitrec.data.compatibility.EngineReportCollector
import com.pilerks1.tenbitrec.data.diagnostics.ErrorReporter
import com.pilerks1.tenbitrec.data.storage.StorageManager
import kotlin.concurrent.thread

class TenBitRecApplication : Application(), CameraXConfig.Provider {
    val storageManager by lazy { StorageManager(this) { errorReporter } }
    val compatibilityRepository by lazy {
        CompatibilityRepository(CompatibilityScanner(this, storageManager.compatibilityReports, errorReporter),
            EngineReportCollector(this, rawProcessingEngine, errorReporter), errorReporter)
    }
    /** Process-wide. Creating it loads nothing; the native library loads with its first call. */
    val rawProcessingEngine by lazy { RawProcessingEngine() }
    /** Process-wide, so photos finish after the camera screen is gone. */
    val rawOutputCoordinator by lazy { RawOutputCoordinator(storageManager.media, errorReporter) }

    lateinit var errorReporter: ErrorReporter
        private set

    override fun onCreate() {
        super.onCreate()
        errorReporter = ErrorReporter(this, storageManager.diagnostics)
        errorReporter.installCrashHandler()
        // Loads the preferences file before the first composition reads it on the main thread.
        thread(name = "PreferencesPreload") { storageManager.preferences }
    }

    override fun getCameraXConfig(): CameraXConfig = CameraXProvider.config()
}

val Context.errorReporter: ErrorReporter
    get() = (applicationContext as TenBitRecApplication).errorReporter

val Context.storageManager: StorageManager
    get() = (applicationContext as TenBitRecApplication).storageManager

val Context.compatibilityRepository: CompatibilityRepository
    get() = (applicationContext as TenBitRecApplication).compatibilityRepository

val Context.rawProcessingEngine: RawProcessingEngine
    get() = (applicationContext as TenBitRecApplication).rawProcessingEngine

val Context.rawOutputCoordinator: RawOutputCoordinator
    get() = (applicationContext as TenBitRecApplication).rawOutputCoordinator
