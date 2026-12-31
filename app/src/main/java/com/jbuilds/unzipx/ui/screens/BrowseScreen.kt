package com.jbuilds.unzipx.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.jbuilds.unzipx.archive.ArchiveNode
import com.jbuilds.unzipx.ui.components.formatSize
import com.jbuilds.unzipx.viewmodel.ArchiveModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun BrowseScreen(
    model: ArchiveModel,
    open: () -> Unit,
    extract: (Set<Int>?, Boolean) -> Unit,
) {
    val info = model.info
    val tree = model.tree
    if (info == null || tree == null) {
        Box(Modifier.fillMaxSize().padding(16.dp), contentAlignment = Alignment.Center) {
            Card(Modifier.widthIn(max = 480.dp).fillMaxWidth(), shape = RoundedCornerShape(28.dp)) {
                Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Icon(
                        Icons.Default.FolderZip,
                        null,
                        Modifier.size(48.dp),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        "Open an archive",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        "Browse, preview or extract ZIP files from your device.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Button(
                        onClick = open,
                        enabled = !model.busy,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Default.FolderOpen, null)
                        Spacer(Modifier.width(8.dp))
                        Text("Choose ZIP file")
                    }
                }
            }
        }
        return
    }

    var confirmDelete by remember(info) { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    val query = model.search
    val results by
        produceState<List<ArchiveNode>?>(null, tree, query) {
            value = null
            if (query.isNotBlank()) value = withContext(Dispatchers.Default) { tree.search(query) }
        }
    val entries = if (query.isBlank()) tree.children(model.folder) else results.orEmpty()
    val selected = model.selected
    val counts = remember(tree, selected) { tree.selectionCounts(selected) }
    val listState = rememberLazyListState()
    LaunchedEffect(info, model.folder, query) { listState.scrollToItem(0) }
    BackHandler(enabled = model.selecting || query.isNotEmpty() || model.folder.isNotEmpty()) {
        model.up()
    }

    val keyboard = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    val selection = if (model.selecting) selected else null
    val canExtract =
        !model.busy && info.entries.isNotEmpty() && (selection == null || selection.isNotEmpty())

    Column(
        Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (!keyboard)
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.primaryContainer,
                    ) {
                        Icon(
                            Icons.Default.FolderZip,
                            null,
                            Modifier.padding(12.dp).size(24.dp),
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
                    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                        Text(
                            info.name,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            "${info.entries.size} entries · ${formatSize(info.totalBytes)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Box {
                        IconButton(onClick = { menu = true }, enabled = !model.busy) {
                            Icon(Icons.Default.MoreVert, "Archive options")
                        }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(
                                text = { Text("Select entries") },
                                leadingIcon = { Icon(Icons.Default.CheckBox, null) },
                                onClick = {
                                    menu = false
                                    model.startSelection()
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("Extract and delete ZIP") },
                                leadingIcon = { Icon(Icons.Default.DeleteOutline, null) },
                                enabled = !model.selecting && info.entries.isNotEmpty(),
                                onClick = {
                                    menu = false
                                    confirmDelete = true
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("Open another ZIP") },
                                leadingIcon = { Icon(Icons.Default.FolderOpen, null) },
                                onClick = {
                                    menu = false
                                    open()
                                },
                            )
                        }
                    }
                }
            }

        OutlinedTextField(
            value = query,
            onValueChange = model::setSearch,
            placeholder = { Text("Search archive") },
            singleLine = true,
            leadingIcon = { Icon(Icons.Default.Search, null) },
            trailingIcon =
                if (query.isNotEmpty()) {
                    {
                        IconButton(onClick = { model.setSearch("") }) {
                            Icon(Icons.Default.Close, "Clear search")
                        }
                    }
                } else null,
            shape = RoundedCornerShape(28.dp),
            modifier = Modifier.fillMaxWidth(),
        )

        if (query.isBlank()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                if (model.folder.isNotEmpty()) {
                    IconButton(
                        onClick = { model.navigate(model.folder.substringBeforeLast('/', "")) },
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, "Parent folder")
                    }
                }
                Row(
                    Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = { model.navigate("") }) { Text("Root") }
                    var path = ""
                    model.folder
                        .split('/')
                        .filter { it.isNotEmpty() }
                        .forEach { part ->
                            path = if (path.isEmpty()) part else "$path/$part"
                            val target = path
                            Icon(
                                Icons.Default.ChevronRight,
                                null,
                                Modifier.size(18.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            TextButton(onClick = { model.navigate(target) }) { Text(part) }
                        }
                }
                if (!model.selecting) {
                    IconButton(onClick = model::startSelection, enabled = !model.busy) {
                        Icon(Icons.Default.CheckBoxOutlineBlank, "Select entries")
                    }
                }
            }
        } else {
            Text(
                if (results == null) "Searching…" else "${entries.size} results",
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.padding(start = 8.dp),
            )
        }

        if (model.selecting) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.secondaryContainer,
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = model::clearSelection, enabled = !model.busy) {
                        Icon(Icons.Default.Close, "Exit selection")
                    }
                    Text(
                        "${selected.size} selected",
                        Modifier.weight(1f),
                        style = MaterialTheme.typography.titleSmall,
                    )
                    TextButton(
                        onClick = model::selectAll,
                        enabled = !model.busy && selected.size != info.entries.size,
                    ) {
                        Text("Select all")
                    }
                }
            }
        }

        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                query.isNotBlank() && results == null ->
                    CircularProgressIndicator(Modifier.align(Alignment.Center))
                entries.isEmpty() ->
                    Column(
                        Modifier.align(Alignment.Center).padding(16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            if (query.isBlank()) Icons.Default.FolderOpen
                            else Icons.Default.SearchOff,
                            null,
                            Modifier.size(40.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            if (query.isBlank()) "This folder is empty" else "No matching entries",
                            style = MaterialTheme.typography.titleMedium,
                        )
                    }
                else ->
                    LazyColumn(
                        state = listState,
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        contentPadding = PaddingValues(bottom = 8.dp),
                    ) {
                        items(entries, key = { it.path }) { node ->
                            val count = counts[node.path] ?: 0
                            val checked =
                                when {
                                    count == 0 -> ToggleableState.Off
                                    count == node.entryCount -> ToggleableState.On
                                    else -> ToggleableState.Indeterminate
                                }
                            ArchiveRow(
                                node = node,
                                selecting = model.selecting,
                                checked = checked,
                                searching = query.isNotBlank(),
                                enabled = !model.busy,
                                onClick = {
                                    if (model.selecting) model.toggle(node)
                                    else if (node.directory) model.navigate(node.path)
                                    else node.entry?.let(model::preview)
                                },
                                onLongClick = { model.toggle(node) },
                                onOpenFolder = { model.navigate(node.path) },
                            )
                        }
                    }
            }
        }

        if (!keyboard)
            Button(
                onClick = { extract(selection, false) },
                enabled = canExtract,
                modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp).heightIn(min = 52.dp),
            ) {
                Icon(Icons.Default.Archive, null)
                Spacer(Modifier.width(8.dp))
                Text(
                    if (selection == null) "Extract all" else "Extract selected (${selected.size})",
                )
            }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            icon = { Icon(Icons.Default.DeleteOutline, null) },
            title = { Text("Extract and delete original ZIP?") },
            text = {
                Text(
                    "Every entry will be extracted into a new folder. The original ZIP will only be deleted if extraction succeeds.",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmDelete = false
                        extract(null, true)
                    },
                ) {
                    Text("Choose destination")
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text("Keep ZIP") }
            },
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ArchiveRow(
    node: ArchiveNode,
    selecting: Boolean,
    checked: ToggleableState,
    searching: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onOpenFolder: () -> Unit,
) {
    val entry = node.entry
    Surface(
        shape = RoundedCornerShape(12.dp),
        color =
            if (checked == ToggleableState.Off) MaterialTheme.colorScheme.surfaceContainerLow
            else MaterialTheme.colorScheme.secondaryContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier.fillMaxWidth()
                .combinedClickable(
                    enabled = enabled,
                    onClick = onClick,
                    onLongClick = onLongClick,
                    onLongClickLabel = "Select entry",
                    role = if (selecting) Role.Checkbox else Role.Button,
                )
                .then(if (selecting) Modifier.semantics { toggleableState = checked } else Modifier)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (selecting) {
                TriStateCheckbox(state = checked, onClick = null, enabled = enabled)
            } else {
                Icon(
                    if (node.directory) Icons.Default.Folder
                    else if (entry?.encrypted == true) Icons.Default.Lock
                    else Icons.Default.InsertDriveFile,
                    null,
                    tint =
                        if (node.directory) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(28.dp),
                )
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    node.name,
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (searching && '/' in node.path) {
                    Text(
                        node.path.substringBeforeLast('/'),
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    if (node.directory) "Folder"
                    else
                        formatSize(entry?.size ?: 0) +
                            if (entry?.encrypted == true) " · Encrypted" else "",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (node.directory) {
                if (selecting) {
                    IconButton(onClick = onOpenFolder, enabled = enabled) {
                        Icon(Icons.Default.ChevronRight, "Open folder")
                    }
                } else
                    Icon(
                        Icons.Default.ChevronRight,
                        null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
            }
        }
    }
}
