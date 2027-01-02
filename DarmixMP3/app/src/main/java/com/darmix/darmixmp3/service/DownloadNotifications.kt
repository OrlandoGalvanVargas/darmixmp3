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
import com.darmix.darmixmp3.ui.ProgressText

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

    fun progress(items: List<DownloadItem>): Notification {
        val running = items.filter { it.status.active && it.status != DownloadStatus.QUEUED }.asReversed()
        val pending = items.count { it.status.active }
        val item = running.firstOrNull { it.status == DownloadStatus.DOWNLOADING } ?: running.firstOrNull()
        val downloading = item?.status == DownloadStatus.DOWNLOADING
        val percent = if (item != null && downloading) (item.progress * 100).toInt() else -1
        val text = if (item == null) {
            context.getString(DownloadStatus.PREPARING.label)
        } else {
            ProgressText.status(context, item)
        }
        val builder = Notification.Builder(context, PROGRESS_CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_download)
            .setContentTitle(titleOf(item))
            .setContentText(text)
            .setContentIntent(openApp())
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(100, percent.coerceAtLeast(0), percent < 0)
        if (item != null && item.startedAt > 0) {
            builder.setWhen(item.startedAt).setShowWhen(true).setUsesChronometer(true)
        }
        if (pending > 1) {
            builder.setSubText(context.getString(R.string.notification_remaining, pending))
            builder.addAction(action(R.string.action_cancel_all, DownloadService.cancelAllIntent(context), 1))
        } else if (item != null && item.status != DownloadStatus.PROCESSING) {
            val intent = DownloadService.cancelIntent(context, item.id)
            builder.addAction(action(R.string.action_cancel, intent, item.id.hashCode()))
        }
        return builder.build()
    }

    fun showProgress(items: List<DownloadItem>) = manager.notify(PROGRESS_ID, progress(items))

    private fun action(label: Int, intent: Intent, code: Int): Notification.Action {
        val pending = PendingIntent.getService(
            context,
            code,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return Notification.Action.Builder(null, context.getString(label), pending).build()
    }

    fun showResult(item: DownloadItem) {
        val done = item.status == DownloadStatus.DONE
        if (item.status.active) return
        val text = if (done) context.getString(R.string.notification_done) else ProgressText.status(context, item)
        val builder = Notification.Builder(context, RESULT_CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_download)
            .setContentTitle(titleOf(item))
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(if (done) play(item) else openApp())
            .setAutoCancel(true)
            .setGroup(GROUP)
            .setGroupAlertBehavior(Notification.GROUP_ALERT_CHILDREN)
            .setOnlyAlertOnce(true)
        if (item.canResume) {
            val label = if (item.status == DownloadStatus.INTERRUPTED) R.string.action_resume else R.string.action_retry
            val intent = PendingIntent.getForegroundService(
                context,
                item.id.hashCode(),
                DownloadService.resumeIntent(context, item.id),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            builder.addAction(Notification.Action.Builder(null, context.getString(label), intent).build())
        }
        manager.notify(item.id, RESULT_ID, builder.build())
        val summary = Notification.Builder(context, RESULT_CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_download)
            .setContentTitle(context.getString(R.string.notification_group))
            .setContentIntent(openApp())
            .setAutoCancel(true)
            .setGroup(GROUP)
            .setGroupSummary(true)
            .setGroupAlertBehavior(Notification.GROUP_ALERT_CHILDREN)
            .build()
        manager.notify(SUMMARY_ID, summary)
    }

    fun clearResult(id: String) = manager.cancel(id, RESULT_ID)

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
        private const val SUMMARY_ID = 3
        private const val GROUP = "com.darmix.darmixmp3.RESULTS"
        private const val PROGRESS_CHANNEL = "progress"
        private const val RESULT_CHANNEL = "result"
    }
}
