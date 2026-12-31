package com.jbuilds.unzipx.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.jbuilds.unzipx.ui.components.FloatingTabBar
import com.jbuilds.unzipx.ui.components.OperationCard
import com.jbuilds.unzipx.ui.components.PreviewDialog
import com.jbuilds.unzipx.ui.screens.ActivityScreen
import com.jbuilds.unzipx.ui.screens.BrowseScreen
import com.jbuilds.unzipx.ui.screens.SettingsScreen
import com.jbuilds.unzipx.viewmodel.ArchiveModel

private enum class Destination(val label: String, val icon: ImageVector) {
    ARCHIVES("Archives", Icons.Default.FolderZip),
    ACTIVITY("Activity", Icons.Default.History),
    SETTINGS("Settings", Icons.Default.Settings),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun UnzipApp(model: ArchiveModel) {
    var page by rememberSaveable { mutableStateOf(Destination.ARCHIVES) }
    val info = model.info
    LaunchedEffect(info) { if (info != null) page = Destination.ARCHIVES }
    BackHandler(enabled = page != Destination.ARCHIVES) { page = Destination.ARCHIVES }
    val picker =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            uri?.let {
                page = Destination.ARCHIVES
                model.open(it)
            }
        }
    val folder =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            model.finishDestinationPicker(uri)
        }
    val open: () -> Unit = {
        picker.launch(
            arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream"),
        )
    }
    val extract: (Set<Int>?, Boolean) -> Unit = { selection, delete ->
        if (model.prepareExtraction(selection, delete)) folder.launch(null)
    }
    val snackbars = remember { SnackbarHostState() }
    LaunchedEffect(model.status, model.busy) {
        if (
            !model.busy &&
                (model.status.startsWith("Extraction complete") || model.status == "Cancelled")
        ) {
            snackbars.showSnackbar(model.status)
        }
    }
    val keyboard = WindowInsets.ime.getBottom(LocalDensity.current) > 0

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val expanded = maxWidth >= 840.dp
        Row(Modifier.fillMaxSize()) {
            if (expanded) {
                NavigationRail {
                    Destination.entries.forEach { destination ->
                        NavigationRailItem(
                            selected = page == destination,
                            onClick = { page = destination },
                            icon = { Icon(destination.icon, null) },
                            label = { Text(destination.label) },
                        )
                    }
                }
            }
            Scaffold(
                modifier = Modifier.weight(1f).imePadding(),
                snackbarHost = { SnackbarHost(snackbars) },
                topBar = {
                    TopAppBar(
                        title = {
                            Text(
                                if (page == Destination.ARCHIVES) "UnzipX" else page.label,
                                style = MaterialTheme.typography.headlineSmall,
                            )
                        },
                        actions = {
                            if (page == Destination.ARCHIVES && model.info != null) {
                                IconButton(onClick = open, enabled = !model.busy) {
                                    Icon(Icons.Default.FolderOpen, "Open another archive")
                                }
                            }
                        },
                    )
                },
                bottomBar = {
                    if (!expanded && !keyboard) {
                        Box(
                            Modifier.fillMaxWidth()
                                .navigationBarsPadding()
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            FloatingTabBar(
                                destinations = Destination.entries,
                                current = page,
                                labelFor = { it.label },
                                iconFor = { it.icon },
                                onSelect = { page = it },
                            )
                        }
                    }
                },
            ) { padding ->
                Column(Modifier.padding(padding).fillMaxSize()) {
                    if (model.busy && page != Destination.ACTIVITY) {
                        OperationCard(model, Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
                    }
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        when (page) {
                            Destination.ARCHIVES -> BrowseScreen(model, open, extract)
                            Destination.ACTIVITY -> ActivityScreen(model)
                            Destination.SETTINGS -> SettingsScreen(model)
                        }
                    }
                }
            }
        }
    }
    model.error?.let {
        AlertDialog(
            onDismissRequest = model::dismissError,
            title = { Text("Could not finish") },
            text = { Text(it) },
            confirmButton = { TextButton(onClick = model::dismissError) { Text("OK") } },
        )
    }
    model.preview?.let { PreviewDialog(it, model::dismissPreview) }
}
