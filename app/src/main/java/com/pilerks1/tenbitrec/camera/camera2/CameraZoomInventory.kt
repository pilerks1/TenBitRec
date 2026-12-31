package com.pilerks1.tenbitrec.camera.camera2

import android.hardware.camera2.CameraCharacteristics
import com.pilerks1.tenbitrec.camera.model.ZoomInventory
import com.pilerks1.tenbitrec.camera.model.ZoomShortcut

/**
 * The zoom shortcuts of [cameraId], one for each of its physical cameras. Catalog metadata is a Result,
 * so unreadable child cameras simply contribute no shortcut.
 */
fun CameraCatalog.zoomInventory(cameraId: String): ZoomInventory {
    val shortcuts = camera(cameraId).physicalCameraIds.sorted().mapNotNull { id ->
        // Depth/auxiliary sensors without ordinary image output are not zoom lenses.
        val isImageCamera = camera(id).metadata.getOrNull()
            ?.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)
            ?.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_BACKWARD_COMPATIBLE) == true
        if (!isImageCamera) return@mapNotNull null
        lensZoomRatio(id, cameraId)?.let { ZoomShortcut(id, it) }
    }
    return ZoomInventory(cameraId, shortcuts)
}
