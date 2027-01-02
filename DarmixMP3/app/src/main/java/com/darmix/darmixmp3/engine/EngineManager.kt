package com.darmix.darmixmp3.engine

import android.content.Context
import android.util.Log
import com.yausername.youtubedl_android.YoutubeDL
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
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
    private val slots = Semaphore(MAX_PARALLEL)
    private val engineRoot = File(File(context.noBackupFilesDir, YoutubeDL.baseName), YoutubeDL.ytdlpDirName)
    private val engineFolder = File(engineRoot, YoutubeDL.ytdlpBin)
    private val previousFolder = File(engineRoot, "previous")
    private val state = MutableStateFlow(EngineState(installedVersion()))

    @Volatile
    private var ready = false

    val status: StateFlow<EngineState> = state

    suspend fun prepare() {
        if (ready) return
        exclusive {
            if (ready) return@exclusive
            start()
            if (installedVersion() == null) {
                try {
                    install(EngineChannel.STABLE)
                } catch (error: IOException) {
                    Log.w(TAG, "Se usará el motor incluido", error)
                }
            }
            ready = installedVersion() != null
        }
    }

    suspend fun <T> use(block: () -> T): T = withContext(Dispatchers.IO) {
        slots.withPermit { block() }
    }

    suspend fun update(channel: EngineChannel): Boolean {
        state.update { it.copy(updating = true) }
        try {
            return exclusive {
                start()
                install(channel)
            }
        } finally {
            state.value = EngineState(installedVersion(), false)
        }
    }

    suspend fun usePrevious(): Boolean = exclusive {
        preferences.getBoolean(ROLLED_BACK, false) || swap(true)
    }

    suspend fun restoreLatest(): Boolean = exclusive {
        preferences.getBoolean(ROLLED_BACK, false) && swap(false)
    }

    private fun swap(rolledBack: Boolean): Boolean {
        val current = installedVersion()
        val previous = preferences.getString(PREVIOUS, null)
        if (current == null || previous == null || !isInstalled(previousFolder)) return false
        val parking = File(engineRoot, "parking")
        parking.deleteRecursively()
        if (!engineFolder.renameTo(parking)) return false
        if (!previousFolder.renameTo(engineFolder)) {
            parking.renameTo(engineFolder)
            return false
        }
        parking.renameTo(previousFolder)
        preferences.edit()
            .putString(VERSION, previous)
            .putString(PREVIOUS, current)
            .putBoolean(ROLLED_BACK, rolledBack)
            .apply()
        state.value = EngineState(previous, false)
        Log.w(TAG, "Motor cambiado de $current a $previous")
        return true
    }

    fun keepPrevious() {
        preferences.edit().putString(BLOCKED, preferences.getString(PREVIOUS, null)).apply()
    }

    private suspend fun <T> exclusive(block: () -> T): T = withContext(Dispatchers.IO) {
        lock.withLock {
            var acquired = 0
            try {
                repeat(MAX_PARALLEL) {
                    slots.acquire()
                    acquired++
                }
                block()
            } finally {
                repeat(acquired) { slots.release() }
            }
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
        if (isInstalled(engineFolder)) preferences.getString(VERSION, null) else null

    private fun isInstalled(folder: File): Boolean = File(folder, "__main__.py").isFile

    private fun install(channel: EngineChannel): Boolean {
        state.update { it.copy(updating = true) }
        val archive = File(context.cacheDir, "engine.zip")
        val staging = File(engineRoot, "staging")
        try {
            val base = "https://github.com/${channel.repository}/releases"
            val tag = Http.redirectOf("$base/latest").substringAfterLast('/')
            if (!TAG_FORMAT.matches(tag)) throw IOException("Versión no reconocida")
            val current = installedVersion()
            val blocked = tag == preferences.getString(BLOCKED, null)
            if (current != null && (blocked || !isNewer(tag, current))) {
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
            val editor = preferences.edit()
            if (current != null) {
                previousFolder.deleteRecursively()
                if (engineFolder.renameTo(previousFolder)) editor.putString(PREVIOUS, current)
            }
            engineFolder.deleteRecursively()
            if (!staging.renameTo(engineFolder)) {
                if (!previousFolder.renameTo(engineFolder)) YoutubeDL.init_ytdlp(context, engineRoot)
                throw IOException("No se pudo instalar el motor")
            }
            editor.putString(VERSION, tag).putBoolean(ROLLED_BACK, false).apply()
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

    companion object {
        const val MAX_PARALLEL = 2
        private const val TAG = "EngineManager"
        private const val VERSION = "version"
        private const val PREVIOUS = "previous"
        private const val ROLLED_BACK = "rolled_back"
        private const val BLOCKED = "blocked"
        private const val CHECKED_AT = "checked_at"
        private const val CHECK_INTERVAL = 24L * 60 * 60 * 1000
        private val TAG_FORMAT = Regex("""\d{4}(?:\.\d+){2,3}""")
    }
}
