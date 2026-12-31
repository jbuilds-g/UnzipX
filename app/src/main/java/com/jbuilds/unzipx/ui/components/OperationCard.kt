package com.jbuilds.unzipx.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.jbuilds.unzipx.viewmodel.ArchiveModel

@Composable
internal fun OperationCard(model: ArchiveModel, modifier: Modifier = Modifier) {
    Card(modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    model.status,
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.titleMedium,
                )
                if (model.busy) {
                    TextButton(onClick = model::cancel, enabled = !model.cancelling) {
                        Text("Cancel")
                    }
                }
            }
            if (model.busy) {
                val fraction =
                    if (model.expectedBytes > 0L) {
                        (model.bytes.toDouble() / model.expectedBytes).toFloat().coerceIn(0f, 1f)
                    } else if (model.expectedEntries > 0) {
                        (model.completedEntries.toFloat() / model.expectedEntries).coerceIn(0f, 1f)
                    } else null
                if (fraction == null) {
                    LinearProgressIndicator(Modifier.fillMaxWidth().height(8.dp))
                } else {
                    LinearProgressIndicator(
                        progress = { fraction },
                        modifier = Modifier.fillMaxWidth().height(8.dp),
                    )
                }
                if (model.expectedEntries > 0) {
                    Text(
                        "${formatSize(model.bytes)} / ${formatSize(model.expectedBytes)} · ${(fraction!! * 100).toInt()}%",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
