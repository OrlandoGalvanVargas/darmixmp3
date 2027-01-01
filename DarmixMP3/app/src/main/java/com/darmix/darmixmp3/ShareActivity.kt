package com.darmix.darmixmp3

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import com.darmix.darmixmp3.data.Quality
import com.darmix.darmixmp3.data.YouTubeLinks
import com.darmix.darmixmp3.ui.screens.QualityDialog
import com.darmix.darmixmp3.ui.theme.DarmixMP3Theme

class ShareActivity : ComponentActivity() {

    private val app get() = application as DarmixMp3App
    private var videoId: String? = null

    private val permissions = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        DownloadPermissions.onResult(this)
        if (DownloadPermissions.canSave(this)) {
            chooseQuality()
        } else {
            DownloadPermissions.openSettings(this)
            closeWith(R.string.toast_storage)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val shared = listOfNotNull(
            intent.getStringExtra(Intent.EXTRA_TEXT),
            intent.getStringExtra(Intent.EXTRA_SUBJECT)
        ).joinToString(" ")
        videoId = YouTubeLinks.videoId(shared)
        if (videoId == null) {
            closeWith(R.string.toast_invalid)
            return
        }
        val pending = DownloadPermissions.pending(this)
        when {
            pending.isEmpty() -> chooseQuality()
            savedInstanceState == null -> permissions.launch(pending)
        }
    }

    private fun chooseQuality() {
        if (!app.settings.askQuality.value) {
            download(app.settings.quality.value)
            return
        }
        setContent {
            DarmixMP3Theme {
                QualityDialog(
                    selected = app.settings.quality.value,
                    onSelect = ::download,
                    onDismiss = ::finish
                )
            }
        }
    }

    private fun download(quality: Quality) {
        val id = videoId ?: return finish()
        closeWith(if (app.download(id, quality)) R.string.toast_started else R.string.toast_queued)
    }

    private fun closeWith(message: Int) {
        Toast.makeText(applicationContext, message, Toast.LENGTH_SHORT).show()
        finish()
    }
}
