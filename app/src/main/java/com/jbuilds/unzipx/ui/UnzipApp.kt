package com.jbuilds.unzipx.ui

import com.jbuilds.unzipx.ui.components.*
import com.jbuilds.unzipx.ui.screens.*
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.activity.compose.BackHandler
private enum class Destination(val label: String, val icon: androidx.compose.ui.graphics.vector.ImageVector) {
    HOME("Home", Icons.Default.Home),
    BROWSE("Browse", Icons.Default.Folder),
    ACTIVITY("Activity", Icons.Default.History),
    SETTINGS("Settings", Icons.Default.Settings)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun UnzipApp(model: ArchiveModel) {
    var page by rememberSaveable { mutableStateOf(Destination.HOME) }
    val info = model.info
    LaunchedEffect(info?.uri) { if (info != null) page = Destination.BROWSE }
    BackHandler(enabled = page != Destination.HOME) { page = Destination.HOME }
    var pendingSelection by remember { mutableStateOf<Set<Int>?>(null) }
    var pendingDeleteOriginal by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { page = Destination.BROWSE; model.open(it) }
    }
    val folder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        uri?.let { model.extract(it, pendingSelection, pendingDeleteOriginal) }
    }
    val open: () -> Unit = { picker.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")) }
    val extract: (Set<Int>?, Boolean) -> Unit = { selectedIndices, deleteOriginal ->
        pendingSelection = selectedIndices
        pendingDeleteOriginal = deleteOriginal
        folder.launch(null)
    }
    Scaffold(
        topBar = { TopAppBar(title = { Text(if (page == Destination.HOME) "UnzipX" else page.label) }) },
        bottomBar = {
            NavigationBar {
                Destination.entries.forEach { destination ->
                    NavigationBarItem(
                        selected = page == destination,
                        onClick = { page = destination },
                        icon = { Icon(destination.icon, null) },
                        label = { Text(destination.label) }
                    )
                }
            }
        }
    ) { padding ->
        when (page) {
            Destination.HOME -> HomeScreen(model, padding, open) { page = Destination.BROWSE }
            Destination.BROWSE -> BrowseScreen(model, padding, open, extract)
            Destination.ACTIVITY -> ActivityScreen(model, padding)
            Destination.SETTINGS -> SettingsScreen(model, padding)
        }
    }
    model.error?.let { AlertDialog(onDismissRequest = model::dismissError, title = { Text("Could not finish") }, text = { Text(it) }, confirmButton = { TextButton(onClick = model::dismissError) { Text("OK") } }) }
    model.preview?.let { PreviewDialog(it, model::dismissPreview) }
}
