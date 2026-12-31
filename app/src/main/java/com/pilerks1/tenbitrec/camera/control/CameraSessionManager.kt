package com.pilerks1.tenbitrec.camera.control

/**
 * One pipeline's owner of the camera. Only the active mode's manager holds anything; binding is each
 * manager's own, because their configurations differ.
 */
interface CameraSessionManager {
    fun updateRotation(rotation: Int)

    /**
     * Gives up the camera, the session and everything that could reopen them. Returns true once the camera
     * is confirmed closed, or false after [CLOSE_TIMEOUT_MS]; calling it again keeps waiting. The manager
     * can bind again afterwards.
     */
    suspend fun deactivate(): Boolean

    companion object {
        const val CLOSE_TIMEOUT_MS = 3_000L
    }
}
