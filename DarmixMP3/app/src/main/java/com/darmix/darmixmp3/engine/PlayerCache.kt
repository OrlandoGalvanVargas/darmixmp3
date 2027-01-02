package com.darmix.darmixmp3.engine

import android.content.Context
import java.io.File

class PlayerCache(context: Context) {

    val folder = File(context.noBackupFilesDir, "engine-cache")
    private val solverFolder = File(folder, "challenge-solver")
    private val pluginRoot = File(context.noBackupFilesDir, "engine-plugins")
    private val pluginFile = File(pluginRoot, "darmix/yt_dlp_plugins/extractor/darmix_cache.py")

    fun installPlugin(): File {
        folder.mkdirs()
        if (!pluginFile.isFile || pluginFile.readText() != PLUGIN) {
            pluginFile.parentFile?.mkdirs()
            pluginFile.writeText(PLUGIN)
        }
        return pluginRoot
    }

    fun trim() {
        players().sortedByDescending { it.lastModified() }.drop(MAX_PLAYERS).forEach { it.delete() }
    }

    fun clear() {
        players().forEach { it.delete() }
    }

    private fun players(): List<File> =
        solverFolder.listFiles { file -> file.name.startsWith("player") }.orEmpty().toList()

    private companion object {
        const val MAX_PLAYERS = 4
        val PLUGIN = """
            try:
                from yt_dlp.extractor.youtube.jsc._builtin.ejs import EJSBaseJCP
                EJSBaseJCP._ENABLE_PREPROCESSED_PLAYER_CACHE = True
            except ImportError:
                pass
        """.trimIndent() + "\n"
    }
}
