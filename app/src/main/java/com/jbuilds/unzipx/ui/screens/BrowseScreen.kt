package com.jbuilds.unzipx.ui.screens

import com.jbuilds.unzipx.ui.components.*
import android.app.Application
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.graphics.BitmapFactory
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewModelScope
import com.jbuilds.unzipx.archive.*
import kotlinx.coroutines.*
import java.util.Locale

import com.jbuilds.unzipx.viewmodel.ArchiveModel
import androidx.compose.foundation.clickable
import androidx.compose.runtime.saveable.rememberSaveable
@Composable
internal fun BrowseScreen(model: ArchiveModel, padding: PaddingValues, open: () -> Unit, extract: (Set<Int>?, Boolean) -> Unit) {
    val info = model.info
    var search by rememberSaveable(info?.uri?.toString()) { mutableStateOf("") }
    var selected by remember(info?.uri?.toString()) { mutableStateOf(emptySet<Int>()) }
    var deleteOriginal by remember(info?.uri?.toString()) { mutableStateOf(false) }
            Column(Modifier.padding(padding).fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (info == null) {
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Icon(Icons.Default.FolderZip, null, Modifier.size(48.dp), tint = MaterialTheme.colorScheme.primary)
                            Text("Open an archive", style = MaterialTheme.typography.headlineSmall)
                            Text("Browse and extract ZIP files directly from your device.")
                            Button(onClick = open, enabled = !model.busy) { Text("Choose ZIP file") }
                        }
                    }
                } else {
                    val extractLabel = when {
                        selected.isEmpty() && deleteOriginal -> "Extract & delete"
                        selected.isEmpty() -> "Extract all"
                        deleteOriginal -> "Extract & delete (${selected.size})"
                        else -> "Extract (${selected.size})"
                    }
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(info.name, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(info.entries.size.toString() + " entries · " + formatSize(info.totalBytes))
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth().clickable(enabled = !model.busy) { deleteOriginal = !deleteOriginal }
                            ) {
                                Checkbox(checked = deleteOriginal, onCheckedChange = { deleteOriginal = it }, enabled = !model.busy)
                                Text("Delete original ZIP after extraction", style = MaterialTheme.typography.bodyMedium)
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = { extract(selected.takeIf { it.isNotEmpty() }, deleteOriginal) },
                                    enabled = !model.busy && info.entries.isNotEmpty()
                                ) { Text(extractLabel) }
                                OutlinedButton(onClick = open, enabled = !model.busy) { Text("Open another") }
                            }
                        }
                    }
                    OutlinedTextField(value = search, onValueChange = { search = it }, label = { Text("Search archive") }, singleLine = true, leadingIcon = { Icon(Icons.Default.Search, null) }, modifier = Modifier.fillMaxWidth())
                }
                if (model.status.isNotEmpty()) {
                    Text(model.status, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                    if (model.busy) {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(formatSize(model.bytes), Modifier.weight(1f))
                            TextButton(onClick = model::cancel) { Text("Cancel") }
                        }
                    }
                }
                if (info != null) {
                    val entries = remember(info, search) { info.entries.filter { it.path.contains(search, ignoreCase = true) } }
                    val selectedBytes = remember(info, selected) { info.entries.filter { it.index in selected }.sumOf { it.size } }
                    if (entries.isNotEmpty() || selected.isNotEmpty()) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                if (selected.isEmpty()) "Tap items to select specific files"
                                else "${selected.size} selected · ${formatSize(selectedBytes)}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f)
                            )
                            if (entries.any { it.index !in selected }) {
                                TextButton(
                                    onClick = { selected = selected + entries.map { it.index } },
                                    enabled = !model.busy
                                ) { Text(if (search.isEmpty()) "Select all" else "Select visible") }
                            }
                            if (selected.isNotEmpty()) {
                                TextButton(onClick = { selected = emptySet() }, enabled = !model.busy) { Text("Clear") }
                            }
                        }
                    }
                    LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 16.dp)) {
                        items(entries, key = { it.index }) { entry ->
                            val isSelected = entry.index in selected
                            ListItem(
                                modifier = Modifier.clickable(enabled = !model.busy) {
                                    selected = toggleEntrySelection(info.entries, selected, entry)
                                },
                                headlineContent = { Text(entry.path.substringAfterLast('/'), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                supportingContent = { Text(if (entry.directory) entry.path else entry.path + " · " + formatSize(entry.size), maxLines = 2, overflow = TextOverflow.Ellipsis) },
                                leadingContent = {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Checkbox(
                                            checked = isSelected,
                                            onCheckedChange = { selected = toggleEntrySelection(info.entries, selected, entry) },
                                            enabled = !model.busy
                                        )
                                        Spacer(Modifier.width(4.dp))
                                        Icon(if (entry.directory) Icons.Default.Folder else Icons.Default.InsertDriveFile, null)
                                    }
                                },
                                trailingContent = { if (!entry.directory) TextButton(onClick = { model.preview(entry) }, enabled = !model.busy && !entry.encrypted && entry.size <= 16 * 1024 * 1024) { Text("Preview") } }
                            )
                            HorizontalDivider()
                        }
                    }
                }
            }
}
