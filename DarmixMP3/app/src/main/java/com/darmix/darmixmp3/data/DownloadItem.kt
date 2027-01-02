package com.darmix.darmixmp3.data

import androidx.annotation.StringRes
import com.darmix.darmixmp3.R

enum class SearchStage(@StringRes val label: Int) {
    STARTING(R.string.stage_starting),
    OPENING(R.string.stage_opening),
    FORMATS(R.string.stage_formats),
    ACCESS(R.string.stage_access),
    WAITING(R.string.stage_waiting),
    ALTERNATIVE(R.string.stage_alternative),
    LIMITED(R.string.stage_limited),
    UPDATING(R.string.stage_updating)
}

enum class DownloadStatus(@StringRes val label: Int, val active: Boolean) {
    QUEUED(R.string.status_queued, true),
    PREPARING(R.string.status_preparing, true),
    SEARCHING(R.string.status_searching, true),
    DOWNLOADING(R.string.status_downloading, true),
    WAITING_NETWORK(R.string.status_waiting_network, true),
    PROCESSING(R.string.status_processing, true),
    DONE(R.string.notification_done, false),
    INTERRUPTED(R.string.status_interrupted, false),
    FAILED(R.string.notification_failed, false)
}

data class DownloadItem(
    val id: String,
    val videoId: String,
    val quality: Quality,
    val createdAt: Long,
    val status: DownloadStatus = DownloadStatus.QUEUED,
    val title: String = "",
    val artist: String = "",
    val stage: SearchStage = SearchStage.STARTING,
    val progress: Float = -1f,
    val downloadedBytes: Long = 0,
    val speed: Long = 0,
    val startedAt: Long = 0,
    val elapsedMs: Long = 0,
    val sizeBytes: Long = 0,
    val detail: String = "",
    val uri: String = "",
    val mimeType: String = "",
    val error: String = "",
    val retryable: Boolean = false
) {
    val canResume: Boolean
        get() = status == DownloadStatus.INTERRUPTED || (status == DownloadStatus.FAILED && retryable)
    val watchUrl: String get() = YouTubeLinks.watchUrl(videoId)
}
