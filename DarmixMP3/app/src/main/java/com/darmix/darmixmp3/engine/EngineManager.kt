package com.darmix.darmixmp3.engine

import android.content.Context
import android.util.Log
import com.yausername.youtubedl_android.YoutubeDL
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

enum class EngineChannel(val repository: String) {
    STABLE("yt-dlp/yt-dlp"),
    NIGHTLY("yt-dlp/yt-dlp-nightly-builds")
}

data class EngineState(val version: String? = null, val updating: Boolean = false)

class EngineStartException(cause: Throwable) : Exception(cause)

class EngineManager(private val context: Context) {

    private val preferences = context.getSharedPreferences("engine", Context.MODE_PRIVATE)
    private val lock = Mutex()
    private val engineRoot = File(File(context.noBackupFilesDir, YoutubeDL.baseName), YoutubeDL.ytdlpDirName)
    private val engineFolder = File(engineRoot, YoutubeDL.ytdlpBin)
    private val state = MutableStateFlow(EngineState(installedVersion()))

    val status: StateFlow<EngineState> = state

    suspend fun prepare() = withContext(Dispatchers.IO) {
        lock.withLock {
            start()
            if (installedVersion() == null) {
                try {
                    install(EngineChannel.STABLE)
                } catch (error: IOException) {
                    Log.w(TAG, "Se usará el motor incluido", error)
                }
            }
        }
    }

    suspend fun <T> use(block: () -> T): T = withContext(Dispatchers.IO) {
        lock.withLock { block() }
    }

    suspend fun update(channel: EngineChannel): Boolean = withContext(Dispatchers.IO) {
        lock.withLock {
            start()
            install(channel)
        }
    }

    suspend fun refreshIfStale() {
        val elapsed = System.currentTimeMillis() - preferences.getLong(CHECKED_AT, 0)
        if (elapsed in 0 until CHECK_INTERVAL) return
        try {
            update(EngineChannel.STABLE)
        } catch (error: IOException) {
            Log.w(TAG, "No se pudo buscar una versión nueva", error)
        }
    }

    private fun start() {
        try {
            YoutubeDL.init(context)
        } catch (error: Exception) {
            throw EngineStartException(error)
        } catch (error: LinkageError) {
            throw EngineStartException(error)
        }
    }

    private fun installedVersion(): String? =
        if (File(engineFolder, "__main__.py").isFile) preferences.getString(VERSION, null) else null

    private fun install(channel: EngineChannel): Boolean {
        state.value = state.value.copy(updating = true)
        val archive = File(context.cacheDir, "engine.zip")
        val staging = File(engineRoot, "staging")
        try {
            val base = "https://github.com/${channel.repository}/releases"
            val tag = Http.redirectOf("$base/latest").substringAfterLast('/')
            if (!TAG_FORMAT.matches(tag)) throw IOException("Versión no reconocida")
            val current = installedVersion()
            if (current != null && !isNewer(tag, current)) {
                markChecked()
                return false
            }
            val sums = Http.text("$base/download/$tag/SHA2-256SUMS")
            val expected = sums.lineSequence()
                .map { it.trim().split(Regex("""\s+\*?""")) }
                .firstOrNull { it.size == 2 && it[1] == "yt-dlp" }
                ?.first()
                ?: throw IOException("Sin suma de verificación")
            val actual = Http.download("$base/download/$tag/yt-dlp", archive)
            if (!actual.equals(expected, ignoreCase = true)) throw IOException("Descarga alterada")
            staging.deleteRecursively()
            staging.mkdirs()
            ZipPayload.extract(archive, staging)
            engineFolder.deleteRecursively()
            if (!staging.renameTo(engineFolder)) {
                YoutubeDL.init_ytdlp(context, engineRoot)
                throw IOException("No se pudo instalar el motor")
            }
            preferences.edit().putString(VERSION, tag).apply()
            markChecked()
            return true
        } finally {
            archive.delete()
            staging.deleteRecursively()
            state.value = EngineState(installedVersion(), false)
        }
    }

    private fun isNewer(candidate: String, current: String): Boolean {
        val left = candidate.split('.').map { it.toLong() }
        val right = current.split('.').map { it.toLong() }
        for (index in 0 until maxOf(left.size, right.size)) {
            val difference = left.getOrElse(index) { 0 }.compareTo(right.getOrElse(index) { 0 })
            if (difference != 0) return difference > 0
        }
        return false
    }

    private fun markChecked() {
        preferences.edit().putLong(CHECKED_AT, System.currentTimeMillis()).apply()
    }

    private companion object {
        const val TAG = "EngineManager"
        const val VERSION = "version"
        const val CHECKED_AT = "checked_at"
        const val CHECK_INTERVAL = 24L * 60 * 60 * 1000
        val TAG_FORMAT = Regex("""\d{4}(?:\.\d+){2,3}""")
    }
}
