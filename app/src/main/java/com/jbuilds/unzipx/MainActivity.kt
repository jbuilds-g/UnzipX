package com.jbuilds.unzipx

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

class MainActivity : ComponentActivity() {
    private var incoming by mutableStateOf<Uri?>(null)
    @Suppress("DEPRECATION")
    private fun receive(intent: Intent): Uri? = when (intent.action) {
        Intent.ACTION_VIEW -> intent.data
        Intent.ACTION_SEND -> intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
        else -> null
    }?.takeIf { it.scheme == "content" }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        incoming = receive(intent)
        setContent {
            val model: ArchiveModel = viewModel()
            LaunchedEffect(incoming) {
                incoming?.let { model.open(it); incoming = null }
            }
            UnzipTheme(model) { ArchiveScreen(model) }
        }
    }
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        incoming = receive(intent)
    }
}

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
    fun extract(uri: Uri) {
        val archive = info ?: return
        val flattenFolders = flatten
        run("Extracting…") { task ->
            withContext(Dispatchers.IO) {
                task.extract(archive, uri, flattenFolders) { index, path ->
                    if (index % 16 == 0) viewModelScope.launch { if (busy && engine === task) status = "Extracting " + (index + 1) + "/" + archive.entries.size + ": " + path }
                }
            }
            status = "Extraction complete"; bytes = archive.totalBytes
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

@Composable
private fun UnzipTheme(model: ArchiveModel, content: @Composable () -> Unit) {
    val dark = when (model.theme) { "Dark" -> true; "Light" -> false; else -> isSystemInDarkTheme() }
    val context = LocalContext.current
    val colors = when {
        model.dynamic && Build.VERSION.SDK_INT >= 31 -> if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        dark -> darkColorScheme(primary = Color(0xFF9DE4C9))
        else -> lightColorScheme(primary = Color(0xFF176B54))
    }
    MaterialTheme(colorScheme = if (dark && model.amoled) colors.copy(background = Color.Black, surface = Color.Black) else colors, content = content)
}

private fun formatSize(size: Long): String {
    val units = listOf("B", "KB", "MB", "GB", "TB")
    var n = size.toDouble(); var i = 0
    while (n >= 1024 && i < units.lastIndex) { n /= 1024; i++ }
    return if (i == 0) "$size B" else String.format(Locale.getDefault(), "%.1f %s", n, units[i])
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ArchiveScreen(model: ArchiveModel) {
    var page by remember { mutableIntStateOf(0) }
    var search by remember { mutableStateOf("") }
    val info = model.info
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { page = 0; model.open(it) } }
    val folder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri -> uri?.let(model::extract) }
    val open: () -> Unit = { picker.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")) }
    Scaffold(
        topBar = { TopAppBar(title = { Text(if (page == 0) "UnzipX" else "Settings") }) },
        bottomBar = { NavigationBar {
            NavigationBarItem(selected = page == 0, onClick = { page = 0 }, icon = { Icon(Icons.Default.Folder, null) }, label = { Text("Archives") })
            NavigationBarItem(selected = page == 1, onClick = { page = 1 }, icon = { Icon(Icons.Default.Settings, null) }, label = { Text("Settings") })
        } }
    ) { padding ->
        if (page == 1) {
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
        } else {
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
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(info.name, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(info.entries.size.toString() + " entries · " + formatSize(info.totalBytes))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = { folder.launch(null) }, enabled = !model.busy && info.entries.isNotEmpty()) { Text("Extract all") }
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
                    LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 16.dp)) {
                        items(entries, key = { it.index }) { entry ->
                            ListItem(
                                headlineContent = { Text(entry.path.substringAfterLast('/'), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                supportingContent = { Text(if (entry.directory) entry.path else entry.path + " · " + formatSize(entry.size), maxLines = 2, overflow = TextOverflow.Ellipsis) },
                                leadingContent = { Icon(if (entry.directory) Icons.Default.Folder else Icons.Default.InsertDriveFile, null) },
                                trailingContent = { if (!entry.directory) TextButton(onClick = { model.preview(entry) }, enabled = !model.busy && !entry.encrypted && entry.size <= 16 * 1024 * 1024) { Text("Preview") } }
                            )
                            HorizontalDivider()
                        }
                    }
                }
            }
        }
    }
    model.error?.let { AlertDialog(onDismissRequest = model::dismissError, title = { Text("Could not finish") }, text = { Text(it) }, confirmButton = { TextButton(onClick = model::dismissError) { Text("OK") } }) }
    model.preview?.let { PreviewDialog(it, model::dismissPreview) }
}

@Composable
private fun Setting(title: String, description: String, checked: Boolean, change: (Boolean) -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f)) { Text(title, style = MaterialTheme.typography.titleMedium); Text(description, style = MaterialTheme.typography.bodySmall) }
            Switch(checked = checked, onCheckedChange = change)
        }
    }
}

@Composable
private fun PreviewDialog(preview: Preview, close: () -> Unit) {
    val ext = preview.entry.path.substringAfterLast('.', "").lowercase()
    val bitmap = remember(preview) {
        if (ext in setOf("png", "jpg", "jpeg", "webp", "bmp", "gif")) {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(preview.bytes, 0, preview.bytes.size, bounds)
            if (bounds.outWidth > 0 && bounds.outHeight > 0) {
                val options = BitmapFactory.Options().apply {
                    inSampleSize = 1
                    while (bounds.outWidth / inSampleSize > 2048 || bounds.outHeight / inSampleSize > 2048) inSampleSize *= 2
                }
                BitmapFactory.decodeByteArray(preview.bytes, 0, preview.bytes.size, options)
            } else null
        } else null
    }
    AlertDialog(onDismissRequest = close, title = { Text(preview.entry.path.substringAfterLast('/')) },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                when {
                    bitmap != null -> Image(bitmap.asImageBitmap(), "Image preview", Modifier.fillMaxWidth())
                    ext in setOf("txt", "json", "log", "xml", "csv", "md", "html", "ini", "yaml", "yml", "kt", "java", "js", "css") -> Text(preview.bytes.copyOf(minOf(128 * 1024, preview.bytes.size)).toString(Charsets.UTF_8))
                    else -> Text("File type: " + ext + "\nSize: " + formatSize(preview.entry.size) + "\nVisual preview is not available for this file type.")
                }
            }
        }, confirmButton = { TextButton(onClick = close) { Text("Close") } })
}
