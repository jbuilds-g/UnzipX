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
internal fun SettingsScreen(model: ArchiveModel, padding: PaddingValues) {
            Column(Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Appearance", style = MaterialTheme.typography.titleMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("System", "Light", "Dark").forEach { mode ->
                        FilterChip(selected = model.theme == mode, onClick = { model.theme(mode) }, label = { Text(mode) })
                    }
                }
                Setting("Dynamic colors", "Use your wallpaper colors", model.dynamic, model::dynamic)
                Setting("AMOLED black", "Pure black background in dark mode", model.amoled, model::amoled)
                Text("Extraction", style = MaterialTheme.typography.titleMedium)
                Setting("Smart folder flattening", "Avoid duplicate folders for single-root archives", model.flatten, model::flatten)
                Text("About", style = MaterialTheme.typography.titleMedium)
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(20.dp)) {
                        Text("UnzipX", style = MaterialTheme.typography.headlineSmall)
                        Text("0.1.0 · Development")
                        Text("Offline ZIP extraction · No broad storage permissions")
                    }
                }
            }
}
