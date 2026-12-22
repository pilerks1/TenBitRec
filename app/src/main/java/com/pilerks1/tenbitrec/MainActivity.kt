package com.pilerks1.tenbitrec

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.pilerks1.tenbitrec.camera.camerax.DefaultBackCameraRepository
import com.pilerks1.tenbitrec.ui.AppContent
import com.pilerks1.tenbitrec.ui.camera.CameraRuntimeProvider
import com.pilerks1.tenbitrec.ui.compatibility.CompatibilityViewModel
import com.pilerks1.tenbitrec.ui.style.AppTheme

/**
 * The main and only activity of the application.
 * request necessary permissions and set up the Jetpack Compose content view.
 */
class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        // Android 15+ enforces edge-to-edge; below it, the window would otherwise keep the status bar's space after hiding it.
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val cameraRuntime = CameraRuntimeProvider.fromIntent(intent)
        // Begins CameraX startup before composition creates the camera ViewModel and its warm-up.
        if (cameraRuntime.usesCameraHardware && isGranted(Manifest.permission.CAMERA)) DefaultBackCameraRepository.startProvider(this)
        setContent {
            val useDynamicColor by storageManager.preferences.useDynamicColor.collectAsStateWithLifecycle()
            AppTheme(dynamicColor = useDynamicColor) {
                var hasCameraPermission by remember {
                    mutableStateOf(!cameraRuntime.usesCameraHardware || isGranted(Manifest.permission.CAMERA))
                }
                val compatibilityViewModel: CompatibilityViewModel = viewModel()

                val permissionLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.RequestMultiplePermissions()
                ) {
                    hasCameraPermission = isGranted(Manifest.permission.CAMERA)
                }

                // Request permissions only once when the app starts. The microphone is optional: without it, video has no audio.
                LaunchedEffect(cameraRuntime) {
                    if (cameraRuntime.usesCameraHardware && !REQUESTED_PERMISSIONS.all(::isGranted)) {
                        permissionLauncher.launch(REQUESTED_PERMISSIONS)
                    }
                }

                AppContent(
                    cameraRuntime = cameraRuntime,
                    hasCameraPermission = hasCameraPermission,
                    compatibilityViewModel = compatibilityViewModel,
                    reporter = errorReporter
                )
            }
        }
    }

    private fun isGranted(permission: String): Boolean =
        ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

    companion object {
        private val REQUESTED_PERMISSIONS = arrayOf(
            Manifest.permission.CAMERA,
            Manifest.permission.RECORD_AUDIO
        )
    }
}
