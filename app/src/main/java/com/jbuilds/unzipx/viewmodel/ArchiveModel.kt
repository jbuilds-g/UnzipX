package com.jbuilds.unzipx.viewmodel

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


data class Preview(val entry: ArchiveEntry, val bytes: ByteArray)
class ArchiveModel(app: Application) : AndroidViewModel(app) {
    private val resolver = app.contentResolver
    private val prefs = app.getSharedPreferences("settings", 0)
    var theme by mutableStateOf(prefs.getString("theme", "System") ?: "System"); private set
    var dynamic by mutableStateOf(prefs.getBoolean("dynamic", true)); private set
    var amoled by mutableStateOf(prefs.getBoolean("amoled", false)); private set
    var flatten by mutableStateOf(prefs.getBoolean("flatten", true)); private set
    fun theme(value: String) { theme = value; prefs.edit().putString("theme", value).apply() }
    fun dynamic(value: Boolean) { dynamic = value; prefs.edit().putBoolean("dynamic", value).apply() }
    fun amoled(value: Boolean) { amoled = value; prefs.edit().putBoolean("amoled", value).apply() }
    fun flatten(value: Boolean) { flatten = value; prefs.edit().putBoolean("flatten", value).apply() }
    var info by mutableStateOf<ArchiveInfo?>(null); private set
    var busy by mutableStateOf(false); private set
    var status by mutableStateOf(""); private set
    var error by mutableStateOf<String?>(null); private set
    var preview by mutableStateOf<Preview?>(null); private set
    var bytes by mutableLongStateOf(0); private set
    private var engine: ArchiveEngine? = null
    fun dismissError() { error = null }
    fun dismissPreview() { preview = null }
    fun cancel() { engine?.cancel(); status = "Cancelling…" }
    private fun run(message: String, block: suspend (ArchiveEngine) -> Unit) {
        if (busy) return
        val task = ArchiveEngine(resolver)
        engine = task; busy = true; status = message; bytes = 0; error = null
        viewModelScope.launch {
            val ticker = launch {
                while (isActive) { bytes = task.progress(); delay(200) }
            }
            try { block(task) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = e.message ?: "Archive operation failed"; status = "Operation stopped" }
            catch (e: UnsatisfiedLinkError) { error = "Native ZIP engine is missing from this APK"; status = "Operation stopped" }
            finally { ticker.cancel(); busy = false; engine = null }
        }
    }
    fun open(uri: Uri) = run("Reading archive…") { task ->
        val result = withContext(Dispatchers.IO) { task.inspect(uri) }
        info = result; status = "Ready"
    }
    fun extract(uri: Uri, selectedIndices: Set<Int>? = null, deleteOriginal: Boolean = false) {
        val archive = info ?: return
        val flattenFolders = flatten
        val targets = selectEntries(archive.entries, selectedIndices)
        if (targets.isEmpty()) return
        val expectedBytes = targets.fold(0L) { total, entry -> Math.addExact(total, entry.size) }
        run("Extracting…") { task ->
            withContext(Dispatchers.IO) {
                task.extract(archive, uri, flattenFolders, selectedIndices) { index, path ->
                    if (index % 16 == 0) viewModelScope.launch { if (busy && engine === task) status = "Extracting " + (index + 1) + "/" + targets.size + ": " + path }
                }
            }
            bytes = expectedBytes
            if (deleteOriginal) {
                val deleted = withContext(Dispatchers.IO) { task.deleteArchive(archive.uri) }
                if (deleted) {
                    info = null
                    status = "Extraction complete · Original ZIP deleted"
                } else {
                    status = "Extraction complete · Could not delete original ZIP"
                }
            } else {
                status = "Extraction complete"
            }
        }
    }
    fun preview(entry: ArchiveEntry) {
        val archive = info ?: return
        run("Opening preview…") { task ->
            preview = Preview(entry, withContext(Dispatchers.IO) { task.preview(archive, entry) })
            status = "Ready"
        }
    }
    override fun onCleared() { engine?.cancel(); super.onCleared() }
}
