package com.darmix.darmixmp3

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.lifecycleScope
import com.darmix.darmixmp3.data.DownloadItem
import com.darmix.darmixmp3.data.YouTubeLinks
import com.darmix.darmixmp3.engine.EngineChannel
import com.darmix.darmixmp3.ui.screens.HomeActions
import com.darmix.darmixmp3.ui.screens.HomeScreen
import com.darmix.darmixmp3.ui.theme.DarmixMP3Theme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private val app get() = application as DarmixMp3App
    private val batteryRestricted = mutableStateOf(false)
    private var pendingVideo: String? = null

    private val permissions = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        DownloadPermissions.onResult(this)
        startPending()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        pendingVideo = savedInstanceState?.getString(PENDING)
        val actions = HomeActions(
            onDownload = ::requestDownload,
            onPaste = ::clipboardText,
            onQuality = app.settings::setQuality,
            onAskQuality = app.settings::setAskQuality,
            onCancel = { app.processor.cancel(it.id) },
            onRetry = { app.download(it.videoId, it.quality) },
            onPlay = ::play,
            onShare = ::share,
            onRemove = { app.repository.remove(it.id) },
            onUpdateEngine = ::updateEngine,
            onAllowBackground = ::allowBackground
        )
        setContent {
            val items by app.repository.items.collectAsState()
            val quality by app.settings.quality.collectAsState()
            val askQuality by app.settings.askQuality.collectAsState()
            val engine by app.engine.status.collectAsState()
            DarmixMP3Theme {
                HomeScreen(
                    items = items,
                    quality = quality,
                    askQuality = askQuality,
                    engine = engine,
                    batteryRestricted = batteryRestricted.value,
                    actions = actions
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        val power = getSystemService(PowerManager::class.java)
        batteryRestricted.value = !power.isIgnoringBatteryOptimizations(packageName)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(PENDING, pendingVideo)
    }

    private fun requestDownload(text: String): Boolean {
        val id = YouTubeLinks.videoId(text)
        if (id == null) {
            toast(R.string.toast_invalid)
            return false
        }
        pendingVideo = id
        val pending = DownloadPermissions.pending(this)
        if (pending.isEmpty()) startPending() else permissions.launch(pending)
        return true
    }

    private fun startPending() {
        val id = pendingVideo ?: return
        pendingVideo = null
        if (!DownloadPermissions.canSave(this)) {
            toast(R.string.toast_storage)
            DownloadPermissions.openSettings(this)
            return
        }
        if (!app.download(id, app.settings.quality.value)) toast(R.string.toast_queued)
    }

    private fun clipboardText(): String {
        val clipboard = getSystemService(ClipboardManager::class.java)
        val clip = clipboard.primaryClip ?: return ""
        return if (clip.itemCount > 0) clip.getItemAt(0).coerceToText(this).toString() else ""
    }

    private fun play(item: DownloadItem) = open(
        item,
        Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(item.uri), item.mimeType)
    )

    private fun share(item: DownloadItem) {
        val intent = Intent(Intent.ACTION_SEND)
            .setType(item.mimeType)
            .putExtra(Intent.EXTRA_STREAM, Uri.parse(item.uri))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        intent.clipData = android.content.ClipData.newRawUri(null, Uri.parse(item.uri))
        open(item, Intent.createChooser(intent, null))
    }

    private fun open(item: DownloadItem, intent: Intent) {
        if (!app.store.exists(Uri.parse(item.uri))) {
            toast(R.string.toast_missing)
            return
        }
        try {
            startActivity(intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
        } catch (error: RuntimeException) {
            toast(R.string.toast_no_player)
        }
    }

    private fun updateEngine() {
        lifecycleScope.launch {
            val message = try {
                if (app.engine.update(EngineChannel.STABLE)) R.string.engine_updated else R.string.engine_current
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                R.string.error_network
            }
            toast(message)
        }
    }

    @SuppressLint("BatteryLife")
    private fun allowBackground() {
        try {
            startActivity(
                Intent(
                    Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:$packageName")
                )
            )
        } catch (error: ActivityNotFoundException) {
            try {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            } catch (missing: ActivityNotFoundException) {
                startActivity(Intent(Settings.ACTION_SETTINGS))
            }
        }
    }

    private fun toast(message: Int) =
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()

    private companion object {
        const val PENDING = "pending_video"
    }
}
