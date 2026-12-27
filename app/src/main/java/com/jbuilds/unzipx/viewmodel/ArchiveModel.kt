package com.jbuilds.unzipx.viewmodel

import android.app.Application
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.jbuilds.unzipx.archive.ArchiveEngine
import com.jbuilds.unzipx.archive.ArchiveEntry
import com.jbuilds.unzipx.archive.ArchiveInfo
import com.jbuilds.unzipx.archive.ArchiveNode
import com.jbuilds.unzipx.archive.ArchiveTree
import com.jbuilds.unzipx.archive.canDeleteOriginal
import com.jbuilds.unzipx.archive.selectEntries
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class Preview(val entry: ArchiveEntry, val bytes: ByteArray?)

internal val imagePreviewTypes = setOf("png", "jpg", "jpeg", "webp", "bmp", "gif")
internal val textPreviewTypes = setOf("txt", "json", "log", "xml", "csv", "md", "html", "ini", "yaml", "yml", "kt", "java", "js", "css")
internal const val maxPreviewBytes = 16L * 1024 * 1024

class ArchiveModel(app: Application) : AndroidViewModel(app) {
    private val resolver = app.contentResolver
    private val prefs = app.getSharedPreferences("settings", 0)
    private val historyStore = ExtractionHistory(prefs)
    var theme by mutableStateOf(prefs.getString("theme", "System") ?: "System"); private set
    var dynamic by mutableStateOf(prefs.getBoolean("dynamic", true)); private set
    var amoled by mutableStateOf(prefs.getBoolean("amoled", false)); private set
    var flatten by mutableStateOf(prefs.getBoolean("flatten", true)); private set
    fun theme(value: String) { theme = value; prefs.edit().putString("theme", value).apply() }
    fun dynamic(value: Boolean) { dynamic = value; prefs.edit().putBoolean("dynamic", value).apply() }
    fun amoled(value: Boolean) { amoled = value; prefs.edit().putBoolean("amoled", value).apply() }
    fun flatten(value: Boolean) { flatten = value; prefs.edit().putBoolean("flatten", value).apply() }

    var info by mutableStateOf<ArchiveInfo?>(null); private set
    internal var tree by mutableStateOf<ArchiveTree?>(null); private set
    internal var folder by mutableStateOf(""); private set
    internal var search by mutableStateOf(""); private set
    internal var selecting by mutableStateOf(false); private set
    internal var selected by mutableStateOf(emptySet<Int>()); private set

    var busy by mutableStateOf(false); private set
    var status by mutableStateOf(""); private set
    var error by mutableStateOf<String?>(null); private set
    var preview by mutableStateOf<Preview?>(null); private set
    var bytes by mutableLongStateOf(0); private set
    var expectedBytes by mutableLongStateOf(0); private set
    var completedEntries by mutableStateOf(0); private set
    var expectedEntries by mutableStateOf(0); private set
    var cancelling by mutableStateOf(false); private set
    internal var history by mutableStateOf(historyStore.load()); private set

    private data class PendingExtraction(val archive: ArchiveInfo, val selected: Set<Int>?, val deleteOriginal: Boolean)
    private var pendingExtraction: PendingExtraction? = null
    private var engine: ArchiveEngine? = null

    internal fun prepareExtraction(selection: Set<Int>?, deleteOriginal: Boolean): Boolean {
        val archive = info ?: return false
        if (busy || selection?.isEmpty() == true) return false
        if (deleteOriginal && !canDeleteOriginal(archive.entries, selection)) return false
        pendingExtraction = PendingExtraction(archive, selection?.toSet(), deleteOriginal)
        return true
    }

    internal fun finishDestinationPicker(uri: Uri?) {
        val request = pendingExtraction
        pendingExtraction = null
        if (uri == null) return
        if (request == null || request.archive !== info || busy) {
            error = "The selected archive changed. Choose the extraction destination again."
            return
        }
        extract(uri, request.selected, request.deleteOriginal)
    }
    init { historyStore.save(history) }

    internal fun navigate(path: String) { folder = path; search = "" }
    internal fun setSearch(value: String) { search = value }
    internal fun up(): Boolean {
        if (selecting) { clearSelection(); return true }
        if (search.isNotEmpty()) { search = ""; return true }
        if (folder.isEmpty()) return false
        folder = folder.substringBeforeLast('/', "")
        return true
    }

    internal fun startSelection() { if (!busy) selecting = true }
    internal fun toggle(node: ArchiveNode) {
        if (busy) return
        val indices = tree?.indices(node).orEmpty()
        if (indices.isEmpty()) return
        selecting = true
        selected = if (indices.all { it in selected }) selected - indices else selected + indices
    }
    internal fun selectAll() {
        if (busy) return
        val archive = info ?: return
        selecting = true
        selected = archive.entries.mapTo(mutableSetOf()) { it.index }
    }
    internal fun clearSelection() { selecting = false; selected = emptySet() }
    internal fun clearHistory() {
        if (busy) return
        history = emptyList()
        historyStore.save(history)
    }

    fun dismissError() { error = null }
    fun dismissPreview() { preview = null }
    fun showError(message: String) { error = message }
    fun cancel() {
        if (!busy || cancelling) return
        cancelling = true
        status = "Cancelling…"
        engine?.cancel()
    }

    private fun record(record: ExtractionRecord) {
        history = (listOf(record) + history.filterNot { it.id == record.id }).take(100)
        historyStore.save(history)
    }

    private fun run(
        message: String,
        extraction: ExtractionRecord? = null,
        block: suspend (ArchiveEngine) -> String
    ) {
        if (busy) return
        val task = ArchiveEngine(resolver)
        engine = task
        busy = true
        cancelling = false
        status = message
        bytes = 0
        completedEntries = 0
        expectedEntries = extraction?.entries ?: 0
        expectedBytes = extraction?.bytes ?: 0
        error = null
        extraction?.let(::record)
        viewModelScope.launch {
            val ticker = launch {
                while (isActive) {
                    bytes = maxOf(bytes, task.progress())
                    delay(200)
                }
            }
            try {
                status = block(task)
                extraction?.let { record(it.copy(state = ExtractionState.Complete, detail = status)) }
            } catch (e: CancellationException) {
                extraction?.let { record(it.copy(state = ExtractionState.Interrupted, detail = "App stopped before extraction finished")) }
                throw e
            } catch (e: Exception) {
                val cancelled = task.isCancelled
                status = if (cancelled) "Cancelled" else "Operation failed"
                val detail = if (cancelled) "Cancelled. Some extracted files may remain in the destination."
                    else e.message ?: "Archive operation failed"
                if (!cancelled) error = detail
                extraction?.let {
                    record(it.copy(state = if (cancelled) ExtractionState.Cancelled else ExtractionState.Failed, detail = detail))
                }
            } catch (_: UnsatisfiedLinkError) {
                status = "Operation failed"
                error = "Native ZIP engine is missing from this APK"
                extraction?.let { record(it.copy(state = ExtractionState.Failed, detail = error.orEmpty())) }
            } finally {
                ticker.cancel()
                busy = false
                cancelling = false
                engine = null
            }
        }
    }

    fun open(uri: Uri) {
        if (busy) { error = "Finish or cancel the current operation before opening another archive."; return }
        run("Reading archive…") { task ->
            val (result, index) = withContext(Dispatchers.IO) {
                val result = task.inspect(uri)
                result to ArchiveTree(result.entries)
            }
            task.checkCancelled()
            info = result
            tree = index
            folder = ""
            search = ""
            clearSelection()
            "Ready"
        }
    }

    fun extract(uri: Uri, selectedIndices: Set<Int>? = null, deleteOriginal: Boolean = false) {
        if (busy) return
        val archive = info ?: return
        val flattenFolders = flatten
        val targets = selectEntries(archive.entries, selectedIndices)
        if (targets.isEmpty()) return
        if (deleteOriginal && !canDeleteOriginal(archive.entries, selectedIndices)) {
            error = "The original ZIP can only be deleted after extracting every entry."
            return
        }
        val total = targets.sumOf { it.size }
        val job = ExtractionRecord(System.currentTimeMillis(), archive.name, targets.size, total, ExtractionState.Running)
        run("Extracting…", job) { task ->
            withContext(Dispatchers.IO) {
                task.extract(archive, uri, flattenFolders, selectedIndices) { index, _ ->
                    if (index % 16 == 0) viewModelScope.launch {
                        if (busy && engine === task) completedEntries = index
                    }
                }
            }
            bytes = total
            completedEntries = targets.size
            val result = if (deleteOriginal && !task.isCancelled) {
                // Never delete a source that was only partially extracted.
                val deleted = withContext(Dispatchers.IO) { task.deleteArchive(archive.uri) }
                if (deleted) {
                    info = null
                    tree = null
                    folder = ""
                    search = ""
                    "Extraction complete · Original ZIP deleted"
                } else "Extraction complete · Original ZIP retained"
            } else "Extraction complete"
            clearSelection()
            result
        }
    }

    fun preview(entry: ArchiveEntry) {
        val archive = info ?: return
        if (busy) return
        val ext = entry.path.substringAfterLast('.', "").lowercase()
        if (entry.encrypted || entry.size > maxPreviewBytes || (ext !in imagePreviewTypes && ext !in textPreviewTypes)) {
            preview = Preview(entry, null)
            return
        }
        run("Opening preview…") { task ->
            val data = withContext(Dispatchers.IO) { task.preview(archive, entry) }
            task.checkCancelled()
            preview = Preview(entry, data)
            "Ready"
        }
    }

    override fun onCleared() { engine?.cancel(); super.onCleared() }
}
