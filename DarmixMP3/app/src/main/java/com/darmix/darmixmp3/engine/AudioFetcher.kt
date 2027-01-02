package com.darmix.darmixmp3.engine

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.darmix.darmixmp3.data.DownloadItem
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLException
import com.yausername.youtubedl_android.YoutubeDLRequest
import java.io.File
import java.io.IOException
import java.util.concurrent.CancellationException
import kotlinx.coroutines.delay
import org.json.JSONObject

data class SourceInfo(
    val title: String,
    val track: String?,
    val artist: String?,
    val album: String?,
    val channel: String?,
    val year: String?,
    val codec: String,
    val bitrate: Int
)

data class FetchedAudio(val file: File, val info: SourceInfo)

class AudioFetcher(private val context: Context, private val engine: EngineManager) {

    interface Listener {
        fun onInfo(info: SourceInfo)
        fun onProgress(downloaded: Long, total: Long)
        fun isCancelled(): Boolean
    }

    suspend fun fetch(item: DownloadItem, folder: File, listener: Listener): FetchedAudio {
        var updates = 0
        var networkRetries = 0
        var engineRetries = 0
        while (true) {
            if (listener.isCancelled()) throw CancellationException()
            try {
                return engine.use { run(item, folder, listener, networkRetries > 0) }
            } catch (error: DownloadException) {
                Log.w(TAG, "Intento fallido: ${error.reason}", error)
                if (error.reason == DownloadError.NETWORK && networkRetries < 2) {
                    networkRetries++
                    delay(1500L * networkRetries)
                    continue
                }
                if (!error.reason.retryWithUpdate) throw error
                if (engineRetries == 0) {
                    engineRetries++
                    delay(ENGINE_RETRY_DELAY)
                    continue
                }
                var updated = false
                while (!updated && updates < EngineChannel.entries.size) {
                    updated = tryUpdate(EngineChannel.entries[updates++])
                }
                if (!updated) throw error
            }
        }
    }

    private suspend fun tryUpdate(channel: EngineChannel): Boolean = try {
        engine.update(channel)
    } catch (error: IOException) {
        Log.w(TAG, "No se pudo actualizar desde $channel", error)
        false
    }

    private fun run(
        item: DownloadItem,
        folder: File,
        listener: Listener,
        forceIpv4: Boolean
    ): FetchedAudio {
        folder.deleteRecursively()
        folder.mkdirs()
        val cache = File(context.noBackupFilesDir, "engine-cache").apply { mkdirs() }
        val request = YoutubeDLRequest(item.watchUrl)
            .addOption("--ignore-config")
            .addOption("--no-playlist")
            .addOption("--no-simulate")
            .addOption("--no-mtime")
            .addOption("--newline")
            .addOption("--progress")
            .addOption("--progress-delta", "0.3")
            .addOption("--fixup", "never")
            .addOption("--socket-timeout", "20")
            .addOption("--retries", "5")
            .addOption("--fragment-retries", "5")
            .addOption("--concurrent-fragments", "4")
            .addOption("--match-filters", "!is_live")
            .addOption("--extractor-args", "youtube:skip=translated_subs")
            .addOption("--cache-dir", cache.absolutePath)
            .addOption("--format", item.quality.selector)
            .addOption("--print", "pre_process:$LIVE %(live_status)s")
            .addOption("--print", "before_dl:$META %(.{$FIELDS})j")
            .addOption("--print", "after_move:$DONE %(filepath)s")
            .addOption("--progress-template", "download:$PROGRESS $PROGRESS_FIELDS")
            .addOption("--output", File(folder, "%(id)s.%(ext)s").absolutePath)
        if (forceIpv4) request.addOption("--force-ipv4")

        val startedAt = SystemClock.elapsedRealtime()
        var info: SourceInfo? = null
        var path: String? = null
        var live = false
        val response = try {
            YoutubeDL.execute(request, item.id, false) { _, _, line ->
                when {
                    line.startsWith(PROGRESS) -> readProgress(line, listener)
                    line.startsWith(META) -> readInfo(line.removePrefix(META))?.let {
                        info = it
                        Log.i(TAG, "Formato ${it.codec} ${it.bitrate} kbps listo en ${SystemClock.elapsedRealtime() - startedAt} ms")
                        listener.onInfo(it)
                    }
                    line.startsWith(LIVE) -> live = line.trim().endsWith(" is_live")
                    line.startsWith(DONE) -> path = line.removePrefix(DONE).trim()
                }
                if (listener.isCancelled()) YoutubeDL.destroyProcessById(item.id)
            }
        } catch (error: YoutubeDL.CanceledException) {
            throw CancellationException()
        } catch (error: YoutubeDLException) {
            if (listener.isCancelled()) throw CancellationException()
            throw DownloadException(DownloadError.classify(error.message.orEmpty()), error)
        }
        if (listener.isCancelled()) throw CancellationException()
        if (live) throw DownloadException(DownloadError.LIVE)
        val details = info
        val file = path?.let(::File)?.takeIf { it.isFile && it.length() > 0 }
        if (details == null || file == null) {
            throw DownloadException(DownloadError.classify(response.err + "\n" + response.out))
        }
        Log.i(TAG, "Descarga de ${file.length()} bytes terminada en ${SystemClock.elapsedRealtime() - startedAt} ms")
        return FetchedAudio(file, details)
    }

    private fun readProgress(line: String, listener: Listener) {
        val values = line.split(' ')
        val downloaded = values.getOrNull(1)?.toDoubleOrNull()?.toLong() ?: return
        val total = values.getOrNull(2)?.toDoubleOrNull() ?: values.getOrNull(3)?.toDoubleOrNull()
        listener.onProgress(downloaded, total?.toLong() ?: 0)
    }

    private fun readInfo(line: String): SourceInfo? {
        val json = try {
            JSONObject(line.trim())
        } catch (error: org.json.JSONException) {
            return null
        }
        fun text(key: String): String? =
            if (json.isNull(key)) null else json.optString(key).takeIf { it.isNotBlank() }
        return SourceInfo(
            title = text("title") ?: text("id").orEmpty(),
            track = text("track"),
            artist = text("artist"),
            album = text("album"),
            channel = text("channel") ?: text("uploader"),
            year = text("release_year") ?: text("upload_date")?.take(4),
            codec = text("acodec").orEmpty(),
            bitrate = json.optDouble("abr", 0.0).let { if (it.isNaN()) 0 else it.toInt() }
        )
    }

    private companion object {
        const val TAG = "AudioFetcher"
        const val ENGINE_RETRY_DELAY = 5_000L
        const val META = "DMXMETA"
        const val DONE = "DMXFILE"
        const val LIVE = "DMXLIVE"
        const val PROGRESS = "DMXPROG"
        const val FIELDS =
            "id,title,track,artist,album,channel,uploader,release_year,upload_date,acodec,abr"
        const val PROGRESS_FIELDS =
            "%(progress.downloaded_bytes)s %(progress.total_bytes)s %(progress.total_bytes_estimate)s"
    }
}