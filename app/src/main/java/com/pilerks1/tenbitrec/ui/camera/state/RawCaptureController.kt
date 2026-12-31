package com.pilerks1.tenbitrec.ui.camera.state

import com.pilerks1.tenbitrec.camera.direct.Camera2RawSessionManager
import com.pilerks1.tenbitrec.camera.encoding.RawOutputCoordinator
import com.pilerks1.tenbitrec.camera.encoding.RawPhotoJob
import com.pilerks1.tenbitrec.camera.model.RawAlgorithm
import com.pilerks1.tenbitrec.camera.model.RawCaptureType
import com.pilerks1.tenbitrec.camera.model.RawStep
import com.pilerks1.tenbitrec.camera.processing.RawDevelopRequest
import com.pilerks1.tenbitrec.data.storage.MediaDestination
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/** RAW mode's photo button. What it starts belongs to [photos], so leaving the screen cancels nothing. */
internal class RawCaptureController(
    private val uiState: MutableStateFlow<CameraUiState>,
    private val rawManager: Camera2RawSessionManager,
    private val photos: RawOutputCoordinator
) {
    fun takePhoto() {
        val state = uiState.value
        if (!state.canTakePhoto || state.isSettingsSheetVisible) return
        if (!photos.savePhoto(state.photoJob() ?: return, rawManager::capturePhoto)) return
        uiState.update { it.copy(photoCount = it.photoCount + 1) }
    }

    /** The settings at the press. Steps that have only one way to run have nothing to pass on. */
    private fun CameraUiState.photoJob(): RawPhotoJob? {
        val camera = rawCamera ?: return null
        val pipeline = rawSettings.photo
        return RawPhotoJob(
            destination = MediaDestination.fromStorageUri(rawStorageUris[RawCaptureType.PHOTO]),
            develop = RawDevelopRequest(
                greyPoint = pipeline.gamma.aeGreyPoint,
                useStaticLevels = pipeline[RawStep.LEVELS].algorithm == RawAlgorithm.LEVELS_STATIC,
                correctLensShading = pipeline[RawStep.LENS_SHADING].enabled,
                clampHighlights = pipeline[RawStep.HIGHLIGHTS].enabled,
                chromaLocation = photoChromaLocation,
                alignment = camera.photoAlignment
            ),
            size = camera.photoSize,
            quality = rawSettings.photoOutput.quality,
            savesDng = rawSettings.photoOutput.saveDng,
            memory = photoMemory ?: return null
        )
    }
}
