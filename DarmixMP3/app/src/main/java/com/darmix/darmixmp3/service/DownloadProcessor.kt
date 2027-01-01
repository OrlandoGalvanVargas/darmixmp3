package com.darmix.darmixmp3.service

import android.content.Context
import android.util.Log
import com.darmix.darmixmp3.data.DownloadItem
import com.darmix.darmixmp3.data.DownloadRepository
import com.darmix.darmixmp3.data.DownloadStatus
import com.darmix.darmixmp3.data.TrackNaming
import com.darmix.darmixmp3.engine.AudioFetcher
import com.darmix.darmixmp3.engine.DownloadError
import com.darmix.darmixmp3.engine.DownloadException
import com.darmix.darmixmp3.engine.EngineManager
import com.darmix.darmixmp3.engine.EngineStartException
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

    private val fetcher = AudioFetcher(context, engine)
    private val cancelled = ConcurrentHashMap.newKeySet<String>()

    fun cancel(id: String) {
        val item = repository.find(id) ?: return
        if (!item.status.active) return
        if (item.status == DownloadStatus.QUEUED) {
            repository.update(id) { it.copy(status = DownloadStatus.CANCELLED) }
            return
        }
        cancelled.add(id)
        thread(name = "cancel-$id") { YoutubeDL.destroyProcessById(id) }
    }

    suspend fun process(item: DownloadItem): DownloadItem? {
        val folder = File(context.cacheDir, "work/${item.id}")
        try {
            repository.update(item.id) { it.copy(status = DownloadStatus.PREPARING, error = "") }
            engine.prepare()
            checkCancelled(item.id)
            repository.update(item.id) { it.copy(status = DownloadStatus.SEARCHING) }
            download(item, folder)
        } catch (error: CancellationException) {
            val requested = cancelled.contains(item.id)
            repository.update(item.id) { it.copy(status = DownloadStatus.CANCELLED, progress = -1f) }
            if (!requested) throw error
        } catch (error: DownloadException) {
            fail(item.id, error.reason, error)
        } catch (error: EngineStartException) {
            fail(item.id, DownloadError.DEVICE, error)
        } catch (error: MediaFormatException) {
            fail(item.id, DownloadError.ENGINE, error)
        } catch (error: Exception) {
            fail(item.id, DownloadError.STORAGE, error)
        } finally {
            cancelled.remove(item.id)
            folder.deleteRecursively()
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
            override fun onInfo(info: SourceInfo) {
                val name = nameOf(info)
                repository.update(item.id) {
                    it.copy(status = DownloadStatus.DOWNLOADING, title = name.title, artist = name.artist)
                }
            }

            override fun onProgress(downloaded: Long, total: Long) {
                val value = if (total > 0) (downloaded.toFloat() / total).coerceIn(0f, 1f) else -1f
                repository.update(item.id) { it.copy(progress = value, sizeBytes = total) }
            }

            override fun isCancelled(): Boolean = cancelled.contains(item.id)
        })
        repository.update(item.id) { it.copy(status = DownloadStatus.PROCESSING, progress = -1f) }
        val image = cover.await()
        checkCancelled(item.id)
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

    private fun checkCancelled(id: String) {
        if (cancelled.contains(id)) throw CancellationException()
    }

    private fun fail(id: String, reason: DownloadError, error: Throwable) {
        Log.e("DownloadProcessor", "Descarga fallida: $reason", error)
        repository.update(id) {
            it.copy(
                status = DownloadStatus.FAILED,
                progress = -1f,
                error = context.getString(reason.message)
            )
        }
    }
}
