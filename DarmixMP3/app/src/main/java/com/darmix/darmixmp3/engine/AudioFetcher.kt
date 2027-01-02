package com.darmix.darmixmp3.engine

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.darmix.darmixmp3.data.DownloadItem
import com.darmix.darmixmp3.data.SearchStage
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

class AudioFetcher(
    private val context: Context,
    private val engine: EngineManager,
    private val network: NetworkMonitor
) {

    interface Listener {
        fun onStage(stage: SearchStage)
        fun onInfo(info: SourceInfo)
        fun onProgress(downloaded: Long, total: Long, speed: Long)
        fun onWaitingNetwork()
        fun isCancelled(): Boolean
    }

    private val playerCache = PlayerCache(context)

    @Volatile
    private var coolDownUntil = 0L

    suspend fun fetch(item: DownloadItem, folder: File, listener: Listener): FetchedAudio {
        val plan = RecoveryPlan()
        var usingPrevious = false
        while (true) {
            waitCoolDown(listener)
            try {
                val audio = engine.use {
                    run(item, folder, listener, plan.route, plan.networkRetries > 1)
                }
                playerCache.trim()
                if (usingPrevious) engine.keepPrevious()
                return audio
            } catch (error: DownloadException) {
                val step = nextStep(plan, error, listener)
                Log.w(TAG, "Intento fallido: ${error.reason}, ruta ${plan.route}, sigue $step", error)
                when (step) {
                    RecoveryStep.WaitNetwork -> {
                        listener.onWaitingNetwork()
                        if (!awaitNetwork(listener)) throw DownloadException(DownloadError.NETWORK, error)
                    }
                    is RecoveryStep.Retry -> {
                        if (error.reason.retryWithUpdate) listener.onStage(SearchStage.ALTERNATIVE)
                        pause(step.delay, listener)
                    }
                    is RecoveryStep.CoolDown -> coolDownUntil = SystemClock.elapsedRealtime() + step.delay
                    RecoveryStep.UsePrevious -> {
                        usingPrevious = true
                        plan.restartRoutes()
                    }
                    is RecoveryStep.Update -> plan.restartRoutes()
                    RecoveryStep.GiveUp -> {
                        if (usingPrevious) engine.restoreLatest()
                        throw error
                    }
                }
            }
        }
    }

    private suspend fun nextStep(
        plan: RecoveryPlan,
        error: DownloadException,
        listener: Listener
    ): RecoveryStep {
        if (error.cause?.message.orEmpty().contains("challenge solving failed")) playerCache.clear()
        while (true) {
            val step = plan.next(error.reason, network.isOnline())
            val useful = when (step) {
                is RecoveryStep.Update -> {
                    listener.onStage(SearchStage.UPDATING)
                    tryUpdate(step.channel)
                }
                RecoveryStep.UsePrevious -> engine.usePrevious()
                else -> true
            }
            if (useful) return step
        }
    }

    private suspend fun waitCoolDown(listener: Listener) {
        if (listener.isCancelled()) throw CancellationException()
        val remaining = coolDownUntil - SystemClock.elapsedRealtime()
        if (remaining > 0) {
            listener.onStage(SearchStage.LIMITED)
            pause(remaining, listener)
        }
        listener.onStage(SearchStage.STARTING)
    }

    private suspend fun awaitNetwork(listener: Listener): Boolean {
        val limit = SystemClock.elapsedRealtime() + NETWORK_WAIT
        while (SystemClock.elapsedRealtime() < limit) {
            pause(1_000, listener)
            if (network.isOnline()) return true
        }
        return false
    }

    private suspend fun pause(millis: Long, listener: Listener) {
        var remaining = millis
        while (remaining > 0) {
            if (listener.isCancelled()) throw CancellationException()
            val step = minOf(remaining, 250L)
            delay(step)
            remaining -= step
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
        route: Route,
        forceIpv4: Boolean
    ): FetchedAudio {
        folder.mkdirs()
        val plugins = playerCache.installPlugin()
        val request = YoutubeDLRequest(item.watchUrl)
            .addOption("--ignore-config")
            .addOption("--no-playlist")
            .addOption("--no-simulate")
            .addOption("--no-quiet")
            .addOption("--continue")
            .addOption("--no-mtime")
            .addOption("--newline")
            .addOption("--progress")
            .addOption("--progress-delta", "0.2")
            .addOption("--fixup", "never")
            .addOption("--socket-timeout", "20")
            .addOption("--retries", "5")
            .addOption("--fragment-retries", "5")
            .addOption("--concurrent-fragments", "4")
            .addOption("--match-filters", "!is_live")
            .addOption("--extractor-args", route.arguments)
            .addOption("--cache-dir", playerCache.folder.absolutePath)
            .addOption("--plugin-dirs", plugins.absolutePath)
            .addOption("--format", item.quality.selector)
            .addOption("--print", "pre_process:$LIVE %(live_status)s")
            .addOption("--print", "before_dl:$META %(.{$FIELDS})j")
            .addOption("--print", "after_move:$DONE %(filepath)s")
            .addOption("--progress-template", "download:$PROGRESS $PROGRESS_FIELDS")
            .addOption("--output", File(folder, "%(id)s.%(format_id)s.%(ext)s").absolutePath)
        if (forceIpv4) request.addOption("--force-ipv4")

        val startedAt = SystemClock.elapsedRealtime()
        var info: SourceInfo? = null
        var path: String? = null
        var live = false
        var stage = SearchStage.STARTING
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
                    line.startsWith("[download] Resuming") -> Log.i(TAG, line)
                    else -> stageOf(line)?.takeIf { it > stage }?.let {
                        stage = it
                        Log.i(TAG, "Etapa $it a los ${SystemClock.elapsedRealtime() - startedAt} ms")
                        listener.onStage(it)
                    }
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

    private fun stageOf(line: String): SearchStage? = when {
        "Solving JS" in line -> SearchStage.ACCESS
        "player API JSON" in line || "client config" in line || "Downloading player" in line -> SearchStage.FORMATS
        "Downloading webpage" in line || "Extracting URL" in line -> SearchStage.OPENING
        line.startsWith("[download] Sleeping") -> SearchStage.WAITING
        else -> null
    }

    private fun readProgress(line: String, listener: Listener) {
        val values = line.split(' ')
        val downloaded = values.getOrNull(1)?.toDoubleOrNull()?.toLong() ?: return
        val total = values.getOrNull(2)?.toDoubleOrNull() ?: values.getOrNull(3)?.toDoubleOrNull()
        val speed = values.getOrNull(4)?.toDoubleOrNull()?.toLong() ?: 0
        listener.onProgress(downloaded, total?.toLong() ?: 0, speed)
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
        const val NETWORK_WAIT = 10L * 60 * 1000
        const val META = "DMXMETA"
        const val DONE = "DMXFILE"
        const val LIVE = "DMXLIVE"
        const val PROGRESS = "DMXPROG"
        const val FIELDS =
            "id,title,track,artist,album,channel,uploader,release_year,upload_date,acodec,abr"
        const val PROGRESS_FIELDS =
            "%(progress.downloaded_bytes)s %(progress.total_bytes)s %(progress.total_bytes_estimate)s %(progress.speed)s"
    }
}
