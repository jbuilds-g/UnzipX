package com.jbuilds.unzipx.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.jbuilds.unzipx.ui.components.OperationCard
import com.jbuilds.unzipx.ui.components.formatSize
import com.jbuilds.unzipx.viewmodel.ArchiveModel
import com.jbuilds.unzipx.viewmodel.ExtractionRecord
import com.jbuilds.unzipx.viewmodel.ExtractionState
import java.text.DateFormat
import java.util.Date

@Composable
internal fun ActivityScreen(model: ArchiveModel) {
    var confirmClear by remember { mutableStateOf(false) }
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (model.busy) item { OperationCard(model) }
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Extraction history",
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                if (model.history.isNotEmpty()) {
                    TextButton(onClick = { confirmClear = true }, enabled = !model.busy) {
                        Text("Clear")
                    }
                }
            }
        }
        if (model.history.isEmpty())
            item {
                Card(shape = RoundedCornerShape(20.dp)) {
                    Column(
                        Modifier.fillMaxWidth().padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            Icons.Default.History,
                            null,
                            Modifier.size(40.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text("No extractions yet", style = MaterialTheme.typography.titleMedium)
                    }
                }
            }
        items(model.history.filter { it.state != ExtractionState.Running }, key = { it.id }) {
            record ->
            HistoryCard(record)
        }
    }
    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Clear extraction history?") },
            text = { Text("Your archives and extracted files will not be deleted.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        model.clearHistory()
                        confirmClear = false
                    },
                ) {
                    Text("Clear history")
                }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun HistoryCard(record: ExtractionRecord) {
    val successful = record.state == ExtractionState.Complete
    val icon =
        when (record.state) {
            ExtractionState.Complete -> Icons.Default.CheckCircle
            ExtractionState.Cancelled -> Icons.Default.Cancel
            ExtractionState.Running -> Icons.Default.HourglassEmpty
            else -> Icons.Default.ErrorOutline
        }
    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
        Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(
                icon,
                null,
                tint =
                    if (successful) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    record.name,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    "${record.state.name} · ${record.entries} entries · ${formatSize(record.bytes)}",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
                        .format(Date(record.id)),
                    style = MaterialTheme.typography.bodySmall,
                )
                if (record.detail.isNotBlank())
                    Text(
                        record.detail,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
            }
        }
    }
}
