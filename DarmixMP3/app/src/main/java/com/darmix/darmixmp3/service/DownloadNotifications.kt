package com.darmix.darmixmp3.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.darmix.darmixmp3.MainActivity
import com.darmix.darmixmp3.R
import com.darmix.darmixmp3.data.DownloadItem
import com.darmix.darmixmp3.data.DownloadStatus

class DownloadNotifications(private val context: Context) {

    private val manager = context.getSystemService(NotificationManager::class.java)

    init {
        manager.createNotificationChannel(
            NotificationChannel(
                PROGRESS_CHANNEL,
                context.getString(R.string.channel_progress),
                NotificationManager.IMPORTANCE_LOW
            )
        )
        manager.createNotificationChannel(
            NotificationChannel(
                RESULT_CHANNEL,
                context.getString(R.string.channel_result),
                NotificationManager.IMPORTANCE_DEFAULT
            )
        )
    }

    fun progress(item: DownloadItem?): Notification {
        val status = item?.status ?: DownloadStatus.QUEUED
        val percent = ((item?.progress ?: -1f) * 100).toInt()
        val builder = Notification.Builder(context, PROGRESS_CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_download)
            .setContentTitle(titleOf(item))
            .setContentText(context.getString(status.label))
            .setContentIntent(openApp())
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(100, percent.coerceAtLeast(0), percent < 0)
        if (item != null && item.status.active) {
            val intent = PendingIntent.getService(
                context,
                item.id.hashCode(),
                DownloadService.cancelIntent(context, item.id),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            builder.addAction(
                Notification.Action.Builder(null, context.getString(R.string.action_cancel), intent).build()
            )
        }
        return builder.build()
    }

    fun showProgress(item: DownloadItem) = manager.notify(PROGRESS_ID, progress(item))

    fun showResult(item: DownloadItem) {
        val done = item.status == DownloadStatus.DONE
        if (!done && item.status != DownloadStatus.FAILED) return
        val text = if (done) context.getString(R.string.notification_done) else item.error
        val notification = Notification.Builder(context, RESULT_CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_download)
            .setContentTitle(titleOf(item))
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(if (done) play(item) else openApp())
            .setAutoCancel(true)
            .build()
        manager.notify(item.id, RESULT_ID, notification)
    }

    private fun titleOf(item: DownloadItem?): String {
        if (item == null || item.title.isBlank()) return context.getString(R.string.app_name)
        return if (item.artist.isBlank()) item.title else "${item.artist} - ${item.title}"
    }

    private fun openApp(): PendingIntent = PendingIntent.getActivity(
        context,
        0,
        Intent(context, MainActivity::class.java),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    private fun play(item: DownloadItem): PendingIntent {
        val uri = Uri.parse(item.uri)
        if (uri.scheme != "content") return openApp()
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, item.mimeType)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        return PendingIntent.getActivity(
            context,
            item.id.hashCode(),
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }

    companion object {
        const val PROGRESS_ID = 1
        private const val RESULT_ID = 2
        private const val PROGRESS_CHANNEL = "progress"
        private const val RESULT_CHANNEL = "result"
    }
}
