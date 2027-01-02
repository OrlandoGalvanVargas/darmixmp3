package com.darmix.darmixmp3

import android.app.Application
import android.net.Uri
import android.util.Log
import com.darmix.darmixmp3.data.AppSettings
import com.darmix.darmixmp3.data.DownloadRepository
import com.darmix.darmixmp3.data.EnqueueResult
import com.darmix.darmixmp3.data.Quality
import com.darmix.darmixmp3.engine.EngineManager
import com.darmix.darmixmp3.service.DownloadProcessor
import com.darmix.darmixmp3.service.DownloadService
import com.darmix.darmixmp3.storage.MusicStore
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class DarmixMp3App : Application() {

    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    lateinit var settings: AppSettings
        private set
    lateinit var repository: DownloadRepository
        private set
    lateinit var engine: EngineManager
        private set
    lateinit var store: MusicStore
        private set
    lateinit var processor: DownloadProcessor
        private set

    override fun onCreate() {
        super.onCreate()
        File(cacheDir, "work").deleteRecursively()
        settings = AppSettings(this)
        repository = DownloadRepository(this, scope)
        engine = EngineManager(this)
        store = MusicStore(this)
        processor = DownloadProcessor(this, repository, engine, store)
        scope.launch(Dispatchers.IO) { processor.cleanUp() }
        scope.launch {
            try {
                engine.prepare()
            } catch (error: Exception) {
                Log.e("DarmixMp3App", "El motor no pudo iniciar", error)
            }
        }
    }

    fun download(videoId: String, quality: Quality): Int {
        val result = repository.enqueue(videoId, quality) { store.exists(Uri.parse(it.uri)) }
        return when (result) {
            EnqueueResult.ADDED -> {
                DownloadService.start(this)
                R.string.toast_started
            }
            EnqueueResult.ACTIVE -> R.string.toast_queued
            EnqueueResult.SAVED -> R.string.toast_saved
        }
    }

    fun resume(id: String) {
        if (repository.resume(id)) DownloadService.start(this)
    }

    fun refreshEngine() {
        scope.launch {
            try {
                engine.refreshIfStale()
            } catch (error: Exception) {
                Log.w("DarmixMp3App", "No se pudo actualizar el motor", error)
            }
        }
    }
}
