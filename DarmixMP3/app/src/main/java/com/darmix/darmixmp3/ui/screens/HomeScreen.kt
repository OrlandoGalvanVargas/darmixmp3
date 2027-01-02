package com.darmix.darmixmp3.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.darmix.darmixmp3.R
import com.darmix.darmixmp3.data.DownloadItem
import com.darmix.darmixmp3.data.DownloadStatus
import com.darmix.darmixmp3.data.Quality
import com.darmix.darmixmp3.engine.EngineState
import com.darmix.darmixmp3.ui.ProgressText
import kotlinx.coroutines.delay

class HomeActions(
    val onDownload: (String) -> Boolean,
    val onPaste: () -> String,
    val onQuality: (Quality) -> Unit,
    val onAskQuality: (Boolean) -> Unit,
    val onCancel: (DownloadItem) -> Unit,
    val onResume: (DownloadItem) -> Unit,
    val onPlay: (DownloadItem) -> Unit,
    val onShare: (DownloadItem) -> Unit,
    val onRemove: (DownloadItem) -> Unit,
    val onUpdateEngine: () -> Unit,
    val onAllowBackground: () -> Unit
)

@Composable
fun HomeScreen(
    items: List<DownloadItem>,
    quality: Quality,
    askQuality: Boolean,
    engine: EngineState,
    batteryRestricted: Boolean,
    actions: HomeActions
) {
    Scaffold(modifier = Modifier.fillMaxSize()) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .imePadding(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            item(key = "title") {
                Text(
                    text = stringResource(R.string.app_name),
                    style = MaterialTheme.typography.headlineMedium
                )
            }
            item(key = "link") { LinkField(actions) }
            if (batteryRestricted) {
                item(key = "battery") { BatteryCard(actions.onAllowBackground) }
            }
            item(key = "downloads") { SectionTitle(stringResource(R.string.section_downloads)) }
            if (items.isEmpty()) {
                item(key = "empty") { Text(stringResource(R.string.downloads_empty)) }
            }
            items(items = items, key = { it.id }) { DownloadCard(it, actions) }
            item(key = "quality") {
                Column {
                    SectionTitle(stringResource(R.string.section_quality))
                    QualityOptions(selected = quality, onSelect = actions.onQuality)
                    AskQualityRow(askQuality, actions.onAskQuality)
                }
            }
            item(key = "engine") { EngineRow(engine, actions.onUpdateEngine) }
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(text = text, style = MaterialTheme.typography.titleMedium)
}

@Composable
private fun LinkField(actions: HomeActions) {
    var link by rememberSaveable { mutableStateOf("") }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = link,
            onValueChange = { link = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.link_label)) },
            singleLine = true
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { link = actions.onPaste() }) {
                Text(stringResource(R.string.action_paste))
            }
            Button(
                onClick = { if (actions.onDownload(link)) link = "" },
                enabled = link.isNotBlank()
            ) {
                Text(stringResource(R.string.action_download))
            }
        }
    }
}

@Composable
private fun BatteryCard(onAllow: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            SectionTitle(stringResource(R.string.battery_title))
            Text(
                text = stringResource(R.string.battery_text),
                style = MaterialTheme.typography.bodyMedium
            )
            OutlinedButton(onClick = onAllow) { Text(stringResource(R.string.battery_action)) }
        }
    }
}

@Composable
private fun DownloadCard(item: DownloadItem, actions: HomeActions) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = item.title.ifBlank { item.watchUrl },
                style = MaterialTheme.typography.titleSmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            if (item.artist.isNotBlank()) {
                Text(
                    text = item.artist,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                text = statusText(item),
                style = MaterialTheme.typography.bodySmall,
                color = if (item.status == DownloadStatus.FAILED || item.status == DownloadStatus.INTERRUPTED) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                }
            )
            if (item.status.active && item.status != DownloadStatus.QUEUED) {
                if (item.status == DownloadStatus.DOWNLOADING && item.progress >= 0f) {
                    LinearProgressIndicator(
                        progress = { item.progress },
                        modifier = Modifier.fillMaxWidth()
                    )
                } else {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
            }
            CardActions(item, actions)
        }
    }
}

@Composable
private fun statusText(item: DownloadItem): String {
    val context = LocalContext.current
    val text = ProgressText.status(context, item)
    if (!item.status.active || item.startedAt == 0L || item.status == DownloadStatus.QUEUED) return text
    var now by remember(item.id) { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(item.id) {
        while (true) {
            now = System.currentTimeMillis()
            delay(1000)
        }
    }
    return ProgressText.join(text, ProgressText.elapsed(context, now - item.startedAt))
}

@Composable
private fun CardActions(item: DownloadItem, actions: HomeActions) {
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        if (item.status.active) {
            if (item.status != DownloadStatus.PROCESSING) {
                TextButton(onClick = { actions.onCancel(item) }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
            return@Row
        }
        if (item.status == DownloadStatus.DONE) {
            TextButton(onClick = { actions.onPlay(item) }) {
                Text(stringResource(R.string.action_play))
            }
            TextButton(onClick = { actions.onShare(item) }) {
                Text(stringResource(R.string.action_share))
            }
        } else if (item.canResume) {
            val label = if (item.status == DownloadStatus.INTERRUPTED) R.string.action_resume else R.string.action_retry
            TextButton(onClick = { actions.onResume(item) }) {
                Text(stringResource(label))
            }
        }
        TextButton(onClick = { actions.onRemove(item) }) {
            Text(
                text = stringResource(R.string.action_remove),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun AskQualityRow(checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(stringResource(R.string.ask_quality))
            Text(
                text = stringResource(R.string.ask_quality_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun EngineRow(engine: EngineState, onUpdate: () -> Unit) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f)) {
            SectionTitle(stringResource(R.string.section_engine))
            Text(
                text = engine.version?.let { stringResource(R.string.engine_version, it) }
                    ?: stringResource(R.string.engine_missing),
                style = MaterialTheme.typography.bodySmall
            )
        }
        OutlinedButton(onClick = onUpdate, enabled = !engine.updating) {
            Text(
                stringResource(
                    if (engine.updating) R.string.engine_updating else R.string.engine_update
                )
            )
        }
    }
}
