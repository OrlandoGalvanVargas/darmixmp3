package com.darmix.darmixmp3.ui

import android.content.Context
import android.text.format.Formatter
import com.darmix.darmixmp3.R
import com.darmix.darmixmp3.data.DownloadItem
import com.darmix.darmixmp3.data.DownloadStatus

object ProgressText {

    fun status(context: Context, item: DownloadItem): String = when (item.status) {
        DownloadStatus.SEARCHING -> context.getString(item.stage.label)
        DownloadStatus.DOWNLOADING -> join(
            "${context.getString(item.status.label)} ${percent(item)}".trim(),
            size(context, item),
            if (item.speed > 0) context.getString(R.string.progress_speed, bytes(context, item.speed)) else ""
        )
        DownloadStatus.DONE -> join(item.detail, bytes(context, item.sizeBytes), elapsed(context, item.elapsedMs))
        DownloadStatus.INTERRUPTED -> listOf(item.error, stoppedAt(context, item))
            .filter { it.isNotBlank() }
            .joinToString(" ")
        DownloadStatus.FAILED -> item.error
        else -> context.getString(item.status.label)
    }

    fun elapsed(context: Context, millis: Long): String {
        val seconds = (millis / 1000).toInt()
        return when {
            millis <= 0 -> ""
            seconds < 60 -> context.getString(R.string.elapsed_seconds, seconds)
            else -> context.getString(R.string.elapsed_minutes, seconds / 60, seconds % 60)
        }
    }

    fun join(vararg parts: String): String = parts.filter { it.isNotBlank() }.joinToString(", ")

    private fun percent(item: DownloadItem): String =
        if (item.progress >= 0f) "${(item.progress * 100).toInt()} %" else ""

    private fun size(context: Context, item: DownloadItem): String {
        if (item.downloadedBytes <= 0) return ""
        val downloaded = bytes(context, item.downloadedBytes)
        if (item.sizeBytes <= 0) return downloaded
        return context.getString(R.string.progress_size, downloaded, bytes(context, item.sizeBytes))
    }

    private fun stoppedAt(context: Context, item: DownloadItem): String {
        val value = (item.progress * 100).toInt()
        return if (value in 1..99) context.getString(R.string.progress_stopped, value) else ""
    }

    private fun bytes(context: Context, value: Long): String =
        if (value > 0) Formatter.formatShortFileSize(context, value) else ""
}
