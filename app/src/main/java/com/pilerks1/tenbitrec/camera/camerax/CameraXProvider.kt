package com.pilerks1.tenbitrec.camera.camerax

import android.content.Context
import androidx.camera.camera2.Camera2Config
import androidx.camera.core.CameraInfo
import androidx.camera.core.CameraSelector
import androidx.camera.core.CameraXConfig
import androidx.camera.lifecycle.ProcessCameraProvider

/** CameraX's process-wide setup, limited to the default back camera. */
object CameraXProvider {
    /**
     * CameraX initializes only the default back camera, the only one the app uses, which
     * shortens provider startup. Camera2 metadata reads (CameraCatalog) are unaffected.
     */
    fun config(): CameraXConfig = CameraXConfig.Builder.fromConfig(Camera2Config.defaultConfig())
        .setAvailableCamerasLimiter(CameraSelector.DEFAULT_BACK_CAMERA)
        .build()

    /** Starts CameraX provider initialization early; later awaits reuse the same instance. */
    fun start(context: Context) {
        ProcessCameraProvider.getInstance(context)
    }

    /** Throws IllegalArgumentException when the device has no back camera. */
    fun defaultBackCamera(provider: ProcessCameraProvider): CameraInfo =
        provider.getCameraInfo(CameraSelector.DEFAULT_BACK_CAMERA)
}
