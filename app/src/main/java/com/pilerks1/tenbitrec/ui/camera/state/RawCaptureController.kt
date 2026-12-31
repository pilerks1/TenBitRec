package com.pilerks1.tenbitrec.ui.camera.state

import com.pilerks1.tenbitrec.camera.direct.Camera2RawSessionManager
import com.pilerks1.tenbitrec.camera.encoding.RawOutputCoordinator
import com.pilerks1.tenbitrec.camera.model.RawCaptureType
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
        val destination = MediaDestination.fromStorageUri(state.rawStorageUris[RawCaptureType.PHOTO])
        photos.savePhoto(destination, rawManager::capturePhoto)
        uiState.update { it.copy(photoCount = it.photoCount + 1) }
    }
}
