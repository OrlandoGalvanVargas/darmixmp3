package com.darmix.darmixmp3.service

import android.content.Context
import android.util.Log
import com.darmix.darmixmp3.R
import com.darmix.darmixmp3.data.DownloadItem
import com.darmix.darmixmp3.data.DownloadRepository
import com.darmix.darmixmp3.data.DownloadStatus
import com.darmix.darmixmp3.data.SearchStage
import com.darmix.darmixmp3.data.TrackNaming
import com.darmix.darmixmp3.engine.AudioFetcher
import com.darmix.darmixmp3.engine.DownloadError
import com.darmix.darmixmp3.engine.DownloadException
import com.darmix.darmixmp3.engine.EngineManager
import com.darmix.darmixmp3.engine.EngineStartException
import com.darmix.darmixmp3.engine.NetworkMonitor
import com.darmix.darmixmp3.engine.SourceInfo
import com.darmix.darmixmp3.media.Artwork
import com.darmix.darmixmp3.media.AudioFinisher
import com.darmix.darmixmp3.media.AudioTags
import com.darmix.darmixmp3.media.MediaFormatException
import com.darmix.darmixmp3.storage.MusicStore
import com.yausername.youtubedl_android.YoutubeDL
import java.io.File
import java.util.concurrent.CancellationException
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.thread
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

class DownloadProcessor(
    private val context: Context,
    private val repository: DownloadRepository,
    private val engine: EngineManager,
    private val store: MusicStore
) {

    private val fetcher = AudioFetcher(context, engine, NetworkMonitor(context))
    private val cancelled = ConcurrentHashMap.newKeySet<String>()
    private val interrupted = ConcurrentHashMap.newKeySet<String>()
    private val root = File(context.noBackupFilesDir, "pending")

    fun cancel(id: String) {
        val item = repository.find(id) ?: return
        if (!item.status.active || item.status == DownloadStatus.PROCESSING) return
        if (item.status == DownloadStatus.QUEUED) {
            discard(id)
            return
        }
        cancelled.add(id)
        repository.remove(id)
        stopEngine(id)
    }

    fun cancelAll() {
        repository.items.value.filter { it.status.active }.forEach { cancel(it.id) }
    }

    fun discard(id: String) {
        repository.remove(id)
        thread(name = "discard-$id") { folderOf(id).deleteRecursively() }
    }

    fun interruptAll() {
        repository.items.value.filter { it.status.active }.forEach { item ->
            markInterrupted(item.id)
            if (item.status != DownloadStatus.QUEUED) {
                interrupted.add(item.id)
                stopEngine(item.id)
            }
        }
    }

    fun cleanUp() {
        root.listFiles()?.forEach { folder ->
            val item = repository.find(folder.name)
            if (item == null || !(item.status.active || item.canResume)) folder.deleteRecursively()
        }
    }

    suspend fun process(item: DownloadItem): DownloadItem? {
        val folder = folderOf(item.id)
        var keepPartial = false
        try {
            repository.update(item.id) {
                it.copy(
                    status = DownloadStatus.PREPARING,
                    error = "",
                    startedAt = System.currentTimeMillis()
                )
            }
            engine.prepare()
            checkStopped(item.id)
            download(item, folder)
        } catch (error: CancellationException) {
            if (!cancelled.contains(item.id)) {
                keepPartial = true
                markInterrupted(item.id)
                throw error
            }
        } catch (error: DownloadException) {
            keepPartial = error.reason.temporary && error.reason != DownloadError.STORAGE
            fail(item.id, error.reason, error)
        } catch (error: EngineStartException) {
            fail(item.id, DownloadError.DEVICE, error)
        } catch (error: MediaFormatException) {
            fail(item.id, DownloadError.ENGINE, error)
        } catch (error: Exception) {
            fail(item.id, DownloadError.STORAGE, error)
        } finally {
            cancelled.remove(item.id)
            interrupted.remove(item.id)
            if (!keepPartial) folder.deleteRecursively()
        }
        return repository.find(item.id)
    }

    private suspend fun download(item: DownloadItem, folder: File) = coroutineScope {
        val cover = async(Dispatchers.IO) {
            try {
                Artwork.fetch(item.videoId)
            } catch (error: Exception) {
                null
            }
        }
        val audio = fetcher.fetch(item, folder, object : AudioFetcher.Listener {
            override fun onStage(stage: SearchStage) {
                repository.update(item.id) {
                    it.copy(status = DownloadStatus.SEARCHING, stage = stage, speed = 0)
                }
            }

            override fun onWaitingNetwork() {
                repository.update(item.id) {
                    it.copy(status = DownloadStatus.WAITING_NETWORK, speed = 0)
                }
            }

            override fun onInfo(info: SourceInfo) {
                val name = nameOf(info)
                repository.update(item.id) {
                    it.copy(status = DownloadStatus.DOWNLOADING, title = name.title, artist = name.artist)
                }
            }

            override fun onProgress(downloaded: Long, total: Long, speed: Long) {
                val value = if (total > 0) (downloaded.toFloat() / total).coerceIn(0f, 1f) else -1f
                repository.update(item.id) {
                    it.copy(
                        status = DownloadStatus.DOWNLOADING,
                        progress = value,
                        downloadedBytes = downloaded,
                        sizeBytes = total,
                        speed = speed
                    )
                }
            }

            override fun isCancelled(): Boolean = isStopped(item.id)
        })
        val image = cover.await()
        checkStopped(item.id)
        repository.update(item.id) { it.copy(status = DownloadStatus.PROCESSING, speed = 0) }
        withContext(Dispatchers.IO) {
            val info = audio.info
            val name = nameOf(info)
            val tags = AudioTags(
                title = name.title,
                artist = name.artist,
                album = info.album,
                year = info.year,
                sourceUrl = item.watchUrl,
                coverJpeg = image?.jpeg,
                coverWidth = image?.size ?: 0,
                coverHeight = image?.size ?: 0
            )
            val finished = AudioFinisher.finish(audio.file, folder, tags)
            val saved = store.save(finished, TrackNaming.fileName(name, item.videoId))
            repository.update(item.id) {
                it.copy(
                    status = DownloadStatus.DONE,
                    progress = 1f,
                    sizeBytes = saved.size,
                    elapsedMs = System.currentTimeMillis() - it.startedAt,
                    uri = saved.uri.toString(),
                    mimeType = saved.mimeType,
                    detail = describe(info, finished.extension)
                )
            }
        }
    }

    private fun nameOf(info: SourceInfo) =
        TrackNaming.resolve(info.title, info.track, info.artist, info.channel)

    private fun describe(info: SourceInfo, extension: String): String {
        val codec = if (extension == "ogg") "Opus" else "AAC"
        return if (info.bitrate > 0) "$codec ${info.bitrate} kbps" else codec
    }

    private fun folderOf(id: String) = File(root, id)

    private fun stopEngine(id: String) {
        thread(name = "stop-$id") { YoutubeDL.destroyProcessById(id) }
    }

    private fun isStopped(id: String) = cancelled.contains(id) || interrupted.contains(id)

    private fun checkStopped(id: String) {
        if (isStopped(id)) throw CancellationException()
    }

    private fun markInterrupted(id: String) {
        repository.update(id) {
            it.copy(
                status = DownloadStatus.INTERRUPTED,
                speed = 0,
                error = context.getString(R.string.status_interrupted)
            )
        }
    }

    private fun fail(id: String, reason: DownloadError, error: Throwable) {
        Log.e("DownloadProcessor", "Descarga fallida: $reason", error)
        val connection = reason == DownloadError.NETWORK
        repository.update(id) {
            it.copy(
                status = if (connection) DownloadStatus.INTERRUPTED else DownloadStatus.FAILED,
                speed = 0,
                error = context.getString(reason.message),
                retryable = reason.temporary
            )
        }
    }
}
