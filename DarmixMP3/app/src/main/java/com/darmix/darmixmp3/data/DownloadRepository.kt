package com.darmix.darmixmp3.data

import android.content.Context
import android.util.AtomicFile
import android.util.Log
import com.darmix.darmixmp3.R
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject

class DownloadRepository(private val context: Context, private val scope: CoroutineScope) {

    private val file = AtomicFile(File(context.noBackupFilesDir, "downloads.json"))
    private val writeLock = Mutex()
    private val state = MutableStateFlow(load())

    val items: StateFlow<List<DownloadItem>> = state

    @Synchronized
    fun enqueue(videoId: String, quality: Quality): Boolean {
        val repeated = state.value.any {
            it.videoId == videoId && it.quality == quality && it.status.active
        }
        if (repeated) return false
        val item = DownloadItem(
            id = UUID.randomUUID().toString(),
            videoId = videoId,
            quality = quality,
            createdAt = System.currentTimeMillis()
        )
        state.update { current ->
            val kept = current.filterNot { it.videoId == videoId && !it.status.active && it.status != DownloadStatus.DONE }
            (listOf(item) + kept).take(MAX_ITEMS)
        }
        save()
        return true
    }

    fun find(id: String): DownloadItem? = state.value.firstOrNull { it.id == id }

    fun nextQueued(): DownloadItem? =
        state.value.lastOrNull { it.status == DownloadStatus.QUEUED }

    fun update(id: String, transform: (DownloadItem) -> DownloadItem) {
        val before = find(id)?.status
        state.update { list -> list.map { if (it.id == id) transform(it) else it } }
        if (find(id)?.status != before) save()
    }

    fun remove(id: String) {
        state.update { list -> list.filterNot { it.id == id && !it.status.active } }
        save()
    }

    private fun save() {
        scope.launch(Dispatchers.IO) {
            writeLock.withLock {
                val array = JSONArray()
                state.value.forEach { array.put(encode(it)) }
                val stream = file.startWrite()
                try {
                    stream.write(array.toString().toByteArray())
                    file.finishWrite(stream)
                } catch (error: Exception) {
                    file.failWrite(stream)
                    Log.w(TAG, "No se pudo guardar el historial", error)
                }
            }
        }
    }

    private fun load(): List<DownloadItem> = try {
        val array = JSONArray(String(file.readFully()))
        (0 until array.length()).mapNotNull { decode(array.getJSONObject(it)) }
    } catch (error: Exception) {
        emptyList()
    }

    private fun encode(item: DownloadItem): JSONObject = JSONObject()
        .put("id", item.id)
        .put("videoId", item.videoId)
        .put("quality", item.quality.name)
        .put("createdAt", item.createdAt)
        .put("status", item.status.name)
        .put("title", item.title)
        .put("artist", item.artist)
        .put("sizeBytes", item.sizeBytes)
        .put("detail", item.detail)
        .put("uri", item.uri)
        .put("mimeType", item.mimeType)
        .put("error", item.error)

    private fun decode(json: JSONObject): DownloadItem? {
        val stored = DownloadStatus.entries.firstOrNull { it.name == json.optString("status") } ?: return null
        val interrupted = stored.active
        return DownloadItem(
            id = json.getString("id"),
            videoId = json.getString("videoId"),
            quality = Quality.from(json.optString("quality")),
            createdAt = json.optLong("createdAt"),
            status = if (interrupted) DownloadStatus.FAILED else stored,
            title = json.optString("title"),
            artist = json.optString("artist"),
            sizeBytes = json.optLong("sizeBytes"),
            detail = json.optString("detail"),
            uri = json.optString("uri"),
            mimeType = json.optString("mimeType"),
            error = if (interrupted) context.getString(R.string.status_interrupted) else json.optString("error")
        )
    }

    private companion object {
        const val TAG = "DownloadRepository"
        const val MAX_ITEMS = 200
    }
}
