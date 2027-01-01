package com.darmix.darmixmp3.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.darmix.darmixmp3.R
import com.darmix.darmixmp3.data.Quality

@Composable
fun QualityDialog(selected: Quality, onSelect: (Quality) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.choose_quality)) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                QualityOptions(selected = selected, onSelect = onSelect)
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        }
    )
}

@Composable
fun QualityOptions(selected: Quality, onSelect: (Quality) -> Unit) {
    Quality.entries.forEach { quality ->
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .selectable(
                    selected = quality == selected,
                    role = Role.RadioButton,
                    onClick = { onSelect(quality) }
                )
                .padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            RadioButton(selected = quality == selected, onClick = null)
            Column(modifier = Modifier.padding(start = 12.dp)) {
                Text(
                    text = stringResource(quality.label),
                    style = MaterialTheme.typography.bodyLarge
                )
                Text(
                    text = stringResource(quality.hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
