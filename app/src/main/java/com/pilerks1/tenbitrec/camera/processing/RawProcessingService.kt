package com.pilerks1.tenbitrec.camera.processing

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.pilerks1.tenbitrec.R
import com.pilerks1.tenbitrec.data.diagnostics.IssueCode
import com.pilerks1.tenbitrec.errorReporter
import com.pilerks1.tenbitrec.rawPhotoQueue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Keeps the process alive while photos are in progress, and shows how many. Does no work itself, and ends
 * itself: stopping it from outside before it has shown its notification would crash the app.
 */
class RawProcessingService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var counting: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL_ID, getString(R.string.notification_channel_photos), NotificationManager.IMPORTANCE_LOW)
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        counting?.cancel()
        // Every start must show the notification, even when its photo is already saved.
        if (show(rawPhotoQueue.state.value.photos)) counting = scope.launch {
            rawPhotoQueue.state.map { it.photos }.distinctUntilChanged().collect { photos ->
                // With the id, a newer start that is still on its way keeps the service.
                if (photos == 0) stopSelf(startId) else show(photos)
            }
        } else stopSelf(startId)
        return START_NOT_STICKY
    }

    /** Android's time limit for this type of service, from Android 15. It must stop at once. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        rawPhotoQueue.onServiceTimeout()
        stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    /** False when Android doesn't allow the service now. */
    private fun show(photos: Int): Boolean = try {
        // Not ServiceCompat, which drops the mediaProcessing type.
        startForeground(NOTIFICATION_ID, notification(photos), TYPE)
        true
    } catch (error: IllegalStateException) {
        errorReporter.report(IssueCode.RAW_BACKGROUND, "startForeground", error)
        false
    }

    private fun notification(photos: Int): Notification = NotificationCompat.Builder(this, CHANNEL_ID)
        .setSmallIcon(R.drawable.ic_circle)
        .setContentTitle(resources.getQuantityString(R.plurals.notification_saving_photos, photos, photos))
        .setContentIntent(packageManager.getLaunchIntentForPackage(packageName)?.let {
            PendingIntent.getActivity(this, 0, it, PendingIntent.FLAG_IMMUTABLE)
        })
        .setOngoing(true)
        .setOnlyAlertOnce(true)
        .build()

    private companion object {
        const val CHANNEL_ID = "photos"
        const val NOTIFICATION_ID = 1
        val TYPE = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING
            else ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
    }
}
