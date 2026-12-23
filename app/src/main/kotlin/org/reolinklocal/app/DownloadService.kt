package org.reolinklocal.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** Keeps the app alive during a download and shows a notification. [Downloads] does the work. */
class DownloadService : Service() {
    private val downloads get() = (application as LocalApp).downloads
    private val scope = CoroutineScope(Dispatchers.Main.immediate)
    private var watcher: Job? = null
    private val wakeLock by lazy {
        getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "LocalCameras:download")
            .apply { setReferenceCounted(false) }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL) {
            downloads.cancel()
            // If the service did not run before, it has nothing to do.
            if (watcher == null) stopSelf()
            return START_NOT_STICKY
        }
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.downloads), NotificationManager.IMPORTANCE_LOW),
        )
        val first = notification(downloads.state.value)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(ID, first, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(ID, first)
        }
        watcher?.cancel()
        watcher = scope.launch { downloads.state.collect(::show) }
        return START_NOT_STICKY
    }

    private fun show(state: DownloadState?) {
        if (state is DownloadState.Running) {
            // Each step of the progress extends the time. The lock ends by itself if the download hangs.
            wakeLock.acquire(WAKE_TIME)
            getSystemService(NotificationManager::class.java).notify(ID, notification(state))
            return
        }
        if (state == null) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            getSystemService(NotificationManager::class.java).notify(ID, notification(state))
            stopForeground(STOP_FOREGROUND_DETACH)
        }
        stopSelf()
    }

    private fun notification(state: DownloadState?): Notification {
        val open = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val builder = Notification.Builder(this, CHANNEL)
            .setContentTitle(state?.title)
            .setContentIntent(PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE))
            .setOnlyAlertOnce(true)
            .setAutoCancel(true)
        when (state) {
            is DownloadState.Running -> {
                val cancel = Intent(this, DownloadService::class.java).setAction(ACTION_CANCEL)
                builder.setSmallIcon(android.R.drawable.stat_sys_download)
                    .setContentText(getString(R.string.download_running, state.percent))
                    .setProgress(100, state.percent, false)
                    .setOngoing(true)
                    .addAction(
                        Notification.Action.Builder(
                            null,
                            getString(R.string.cancel),
                            PendingIntent.getService(this, 1, cancel, PendingIntent.FLAG_IMMUTABLE),
                        ).build(),
                    )
            }
            is DownloadState.Saved ->
                builder.setSmallIcon(android.R.drawable.stat_sys_download_done).setContentText(getString(R.string.download_saved))
            is DownloadState.Failed ->
                builder.setSmallIcon(android.R.drawable.stat_notify_error).setContentText(getString(state.message, state.code))
            null -> builder.setSmallIcon(android.R.drawable.stat_sys_download)
        }
        return builder.build()
    }

    /** Android 15 stops a service of this type after 6 hours a day. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        downloads.cancel()
        stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        wakeLock.release()
    }

    private companion object {
        const val ACTION_CANCEL = "org.reolinklocal.app.CANCEL_DOWNLOAD"
        const val CHANNEL = "downloads"
        const val ID = 1
        const val WAKE_TIME = 60_000L
    }
}
