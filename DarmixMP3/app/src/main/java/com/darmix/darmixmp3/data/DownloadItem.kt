package com.darmix.darmixmp3.data

import androidx.annotation.StringRes
import com.darmix.darmixmp3.R

enum class DownloadStatus(@StringRes val label: Int, val active: Boolean) {
    QUEUED(R.string.status_queued, true),
    PREPARING(R.string.status_preparing, true),
    SEARCHING(R.string.status_searching, true),
    DOWNLOADING(R.string.status_downloading, true),
    PROCESSING(R.string.status_processing, true),
    DONE(R.string.notification_done, false),
    FAILED(R.string.notification_failed, false),
    CANCELLED(R.string.status_cancelled, false)
}

data class DownloadItem(
    val id: String,
    val videoId: String,
    val quality: Quality,
    val createdAt: Long,
    val status: DownloadStatus = DownloadStatus.QUEUED,
    val title: String = "",
    val artist: String = "",
    val progress: Float = -1f,
    val sizeBytes: Long = 0,
    val detail: String = "",
    val uri: String = "",
    val mimeType: String = "",
    val error: String = ""
) {
    val watchUrl: String get() = YouTubeLinks.watchUrl(videoId)
}
