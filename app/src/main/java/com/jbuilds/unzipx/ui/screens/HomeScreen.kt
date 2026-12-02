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
@Composable
internal fun HomeScreen(model: ArchiveModel, padding: PaddingValues, open: () -> Unit, browse: () -> Unit) {
    Column(Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text("Archives", style = MaterialTheme.typography.headlineMedium)
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(Icons.Default.FolderZip, null, Modifier.size(48.dp), tint = MaterialTheme.colorScheme.primary)
                Text("Open an archive", style = MaterialTheme.typography.headlineSmall)
                Text("Browse and extract ZIP files directly from your device.")
                Button(onClick = open, enabled = !model.busy) { Text("Choose ZIP file") }
            }
        }
        model.info?.let { info ->
            Text("Current archive", style = MaterialTheme.typography.titleMedium)
            Card(onClick = browse, modifier = Modifier.fillMaxWidth()) {
                ListItem(headlineContent = { Text(info.name) }, supportingContent = { Text(info.entries.size.toString() + " entries · " + formatSize(info.totalBytes)) }, leadingContent = { Icon(Icons.Default.FolderZip, null) }, trailingContent = { Icon(Icons.Default.ChevronRight, "Browse") })
            }
        }
    }
}
