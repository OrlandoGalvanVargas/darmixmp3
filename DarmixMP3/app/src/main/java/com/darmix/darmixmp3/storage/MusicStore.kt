package com.darmix.darmixmp3.storage

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import androidx.annotation.RequiresApi
import java.io.File
import java.io.IOException
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

data class SavedAudio(val uri: Uri, val mimeType: String, val size: Long)

class MusicStore(private val context: Context) {

    suspend fun save(source: File, name: String): SavedAudio {
        val extension = source.extension
        val known = MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension)
        val fallback = if (extension == "ogg") "audio/ogg" else "audio/mp4"
        val mime = known?.takeIf { it.startsWith("audio/") } ?: fallback
        val uri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            saveScoped(source, name, mime)
        } else {
            saveLegacy(source, name, mime)
        }
        return SavedAudio(uri, fallback, source.length())
    }

    fun exists(uri: Uri): Boolean = try {
        context.contentResolver.openFileDescriptor(uri, "r")?.use { true } ?: false
    } catch (error: Exception) {
        false
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun saveScoped(source: File, name: String, mime: String): Uri {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Audio.Media.DISPLAY_NAME, "$name.${source.extension}")
            put(MediaStore.Audio.Media.MIME_TYPE, mime)
            put(MediaStore.Audio.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MUSIC}/$FOLDER")
            put(MediaStore.Audio.Media.IS_PENDING, 1)
        }
        val collection = MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val uri = resolver.insert(collection, values) ?: throw IOException("Sin destino")
        try {
            val output = resolver.openOutputStream(uri) ?: throw IOException("Sin destino")
            output.use { sink -> source.inputStream().use { it.copyTo(sink, 256 * 1024) } }
            val ready = ContentValues().apply { put(MediaStore.Audio.Media.IS_PENDING, 0) }
            resolver.update(uri, ready, null, null)
            return uri
        } catch (error: Exception) {
            resolver.delete(uri, null, null)
            throw error
        }
    }

    @Suppress("DEPRECATION")
    private suspend fun saveLegacy(source: File, name: String, mime: String): Uri {
        val music = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC)
        val folder = File(music, FOLDER)
        if (!folder.isDirectory && !folder.mkdirs()) throw IOException("Sin carpeta de música")
        var target = File(folder, "$name.${source.extension}")
        var copy = 1
        while (target.exists()) {
            target = File(folder, "$name (${copy++}).${source.extension}")
        }
        try {
            source.copyTo(target)
        } catch (error: IOException) {
            target.delete()
            throw error
        }
        return scan(target, mime) ?: Uri.fromFile(target)
    }

    private suspend fun scan(file: File, mime: String): Uri? = withTimeoutOrNull(10_000) {
        suspendCancellableCoroutine { continuation ->
            MediaScannerConnection.scanFile(context, arrayOf(file.absolutePath), arrayOf(mime)) { _, uri ->
                if (continuation.isActive) continuation.resume(uri)
            }
        }
    }

    private companion object {
        const val FOLDER = "DarmixMP3"
    }
}
