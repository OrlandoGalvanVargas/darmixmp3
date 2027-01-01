package com.darmix.darmixmp3.service

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import com.darmix.darmixmp3.DarmixMp3App
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class DownloadService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val app get() = application as DarmixMp3App
    private lateinit var notifications: DownloadNotifications
    private var worker: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var lastStartId = 0

    override fun onCreate() {
        super.onCreate()
        notifications = DownloadNotifications(this)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        val current = app.repository.items.value.firstOrNull { it.status.active }
        if (!enterForeground(current)) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_CANCEL) {
            intent.getStringExtra(EXTRA_ID)?.let(app.processor::cancel)
        }
        if (worker?.isActive != true) worker = scope.launch { drain() }
        return START_NOT_STICKY
    }

    private fun enterForeground(item: com.darmix.darmixmp3.data.DownloadItem?): Boolean = try {
        val notification = notifications.progress(item)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                DownloadNotifications.PROGRESS_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(DownloadNotifications.PROGRESS_ID, notification)
        }
        true
    } catch (error: IllegalStateException) {
        Log.e(TAG, "El sistema no permitió iniciar el servicio", error)
        false
    }

    private suspend fun drain() {
        acquireWakeLock()
        try {
            while (true) {
                val item = app.repository.nextQueued() ?: break
                val observer = scope.launch {
                    app.repository.items
                        .map { list -> list.firstOrNull { it.id == item.id } }
                        .distinctUntilChanged()
                        .conflate()
                        .collect { current ->
                            if (current != null && current.status.active) notifications.showProgress(current)
                            delay(500)
                        }
                }
                val result = try {
                    app.processor.process(item)
                } finally {
                    observer.cancel()
                }
                result?.let(notifications::showResult)
            }
        } finally {
            releaseWakeLock()
        }
        app.refreshEngine()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf(lastStartId)
    }

    private fun acquireWakeLock() {
        val power = getSystemService(PowerManager::class.java)
        wakeLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "DarmixMP3:descarga").apply {
            setReferenceCounted(false)
            acquire(WAKE_LIMIT)
        }
    }

    private fun releaseWakeLock() {
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        app.repository.items.value.filter { it.status.active }.forEach { app.processor.cancel(it.id) }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        app.repository.items.value.filter { it.status.active }.forEach { app.processor.cancel(it.id) }
        scope.cancel()
        releaseWakeLock()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "DownloadService"
        private const val ACTION_CANCEL = "com.darmix.darmixmp3.CANCEL"
        private const val EXTRA_ID = "id"
        private const val WAKE_LIMIT = 60L * 60 * 1000

        fun start(context: Context) {
            context.startForegroundService(Intent(context, DownloadService::class.java))
        }

        fun cancelIntent(context: Context, id: String): Intent =
            Intent(context, DownloadService::class.java)
                .setAction(ACTION_CANCEL)
                .putExtra(EXTRA_ID, id)
    }
}
