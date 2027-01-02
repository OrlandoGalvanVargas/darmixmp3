package com.darmix.darmixmp3.service

import android.app.ActivityManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import com.darmix.darmixmp3.DarmixMp3App
import com.darmix.darmixmp3.engine.EngineManager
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
    private var observer: Job? = null
    private var running = 0
    private val parallel by lazy {
        val lowMemory = getSystemService(ActivityManager::class.java).isLowRamDevice
        if (lowMemory) 1 else EngineManager.MAX_PARALLEL
    }
    private var wakeLock: PowerManager.WakeLock? = null
    private var lastStartId = 0

    override fun onCreate() {
        super.onCreate()
        notifications = DownloadNotifications(this)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        if (!enterForeground()) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        val id = intent?.getStringExtra(EXTRA_ID)
        when (intent?.action) {
            ACTION_CANCEL -> id?.let(app.processor::cancel)
            ACTION_RESUME -> id?.let(app.repository::resume)
            ACTION_CANCEL_ALL -> app.processor.cancelAll()
        }
        observe()
        pump()
        return START_NOT_STICKY
    }

    private fun enterForeground(): Boolean = try {
        val notification = notifications.progress(app.repository.items.value)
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

    private fun observe() {
        if (observer?.isActive == true) return
        observer = scope.launch {
            app.repository.items
                .map { list -> list.filter { it.status.active } }
                .distinctUntilChanged()
                .conflate()
                .collect { active ->
                    if (active.isNotEmpty()) notifications.showProgress(active)
                    delay(NOTIFICATION_INTERVAL)
                }
        }
    }

    private fun pump() {
        while (running < parallel) {
            val item = app.repository.claimNext() ?: break
            running++
            acquireWakeLock()
            notifications.clearResult(item.id)
            scope.launch {
                try {
                    app.processor.process(item)?.let(notifications::showResult)
                } finally {
                    running--
                    pump()
                }
            }
        }
        if (running == 0) finish()
    }

    private fun finish() {
        observer?.cancel()
        releaseWakeLock()
        app.refreshEngine()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf(lastStartId)
    }

    private fun acquireWakeLock() {
        val lock = wakeLock ?: getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "DarmixMP3:descarga")
            .apply { setReferenceCounted(false) }
        lock.acquire(WAKE_LIMIT)
        wakeLock = lock
    }

    private fun releaseWakeLock() {
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        app.processor.interruptAll()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        app.processor.interruptAll()
        scope.cancel()
        releaseWakeLock()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "DownloadService"
        private const val ACTION_CANCEL = "com.darmix.darmixmp3.CANCEL"
        private const val ACTION_RESUME = "com.darmix.darmixmp3.RESUME"
        private const val ACTION_CANCEL_ALL = "com.darmix.darmixmp3.CANCEL_ALL"
        private const val NOTIFICATION_INTERVAL = 400L
        private const val EXTRA_ID = "id"
        private const val WAKE_LIMIT = 60L * 60 * 1000

        fun start(context: Context) {
            context.startForegroundService(Intent(context, DownloadService::class.java))
        }

        fun cancelIntent(context: Context, id: String): Intent = intent(context, ACTION_CANCEL, id)

        fun cancelAllIntent(context: Context): Intent =
            Intent(context, DownloadService::class.java).setAction(ACTION_CANCEL_ALL)

        fun resumeIntent(context: Context, id: String): Intent = intent(context, ACTION_RESUME, id)

        private fun intent(context: Context, action: String, id: String): Intent =
            Intent(context, DownloadService::class.java)
                .setAction(action)
                .putExtra(EXTRA_ID, id)
    }
}
