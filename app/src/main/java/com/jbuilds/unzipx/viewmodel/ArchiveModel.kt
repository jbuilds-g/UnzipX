package com.jbuilds.unzipx.viewmodel

import android.app.Application
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.jbuilds.unzipx.archive.ArchiveEngine
import com.jbuilds.unzipx.archive.ArchiveEntry
import com.jbuilds.unzipx.archive.ArchiveInfo
import com.jbuilds.unzipx.archive.ArchiveNode
import com.jbuilds.unzipx.archive.ArchiveTree
import com.jbuilds.unzipx.archive.ArchiveTreeLimitException
import com.jbuilds.unzipx.archive.canDeleteOriginal
import com.jbuilds.unzipx.archive.safeTotalBytes
import com.jbuilds.unzipx.archive.selectEntries
import com.jbuilds.unzipx.worker.ExtractionWorker
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class Preview(val entry: ArchiveEntry, val bytes: ByteArray?)

internal val imagePreviewTypes = setOf("png", "jpg", "jpeg", "webp", "bmp", "gif")
internal val textPreviewTypes =
    setOf(
        "txt",
        "json",
        "log",
        "xml",
        "csv",
        "md",
        "html",
        "ini",
        "yaml",
        "yml",
        "kt",
        "java",
        "js",
        "css",
    )
internal const val maxPreviewBytes = 16L * 1024 * 1024

class ArchiveModel(app: Application) : AndroidViewModel(app) {
    private val resolver = app.contentResolver
    private val prefs = app.getSharedPreferences("settings", 0)
    private val historyStore = ExtractionHistory(prefs)
    private val workManager = WorkManager.getInstance(app)

    var theme by mutableStateOf(prefs.getString("theme", "System") ?: "System")
        private set

    var dynamic by mutableStateOf(prefs.getBoolean("dynamic", true))
        private set

    var amoled by mutableStateOf(prefs.getBoolean("amoled", false))
        private set

    var flatten by mutableStateOf(prefs.getBoolean("flatten", true))
        private set

    fun theme(value: String) {
        theme = value
        prefs.edit().putString("theme", value).apply()
    }

    fun dynamic(value: Boolean) {
        dynamic = value
        prefs.edit().putBoolean("dynamic", value).apply()
    }

    fun amoled(value: Boolean) {
        amoled = value
        prefs.edit().putBoolean("amoled", value).apply()
    }

    fun flatten(value: Boolean) {
        flatten = value
        prefs.edit().putBoolean("flatten", value).apply()
    }

    var info by mutableStateOf<ArchiveInfo?>(null)
        private set

    internal var tree by mutableStateOf<ArchiveTree?>(null)
        private set

    internal var folder by mutableStateOf("")
        private set

    internal var search by mutableStateOf("")
        private set

    internal var selecting by mutableStateOf(false)
        private set

    internal var selected by mutableStateOf(emptySet<Int>())
        private set

    var busy by mutableStateOf(false)
        private set

    var status by mutableStateOf("")
        private set

    var error by mutableStateOf<String?>(null)
        private set

    var preview by mutableStateOf<Preview?>(null)
        private set

    var bytes by mutableLongStateOf(0)
        private set

    var expectedBytes by mutableLongStateOf(0)
        private set

    var completedEntries by mutableStateOf(0)
        private set

    var expectedEntries by mutableStateOf(0)
        private set

    var cancelling by mutableStateOf(false)
        private set

    internal var history by mutableStateOf(historyStore.load(markRunningAsInterrupted = false))
        private set

    private data class PendingExtraction(
        val archive: ArchiveInfo,
        val selected: Set<Int>?,
        val deleteOriginal: Boolean,
    )

    private var pendingExtraction: PendingExtraction? = null
    private var engine: ArchiveEngine? = null
    private var activeWorkId: java.util.UUID? = null
    private var extractionRunning = false

    init {
        observeExtractionWork()
    }

    private fun observeExtractionWork() {
        viewModelScope.launch {
            workManager.getWorkInfosForUniqueWorkFlow(ExtractionWorker.UNIQUE_WORK_NAME).collect {
                infos ->
                val work = infos.firstOrNull()
                if (work == null) {
                    // Only downgrade stale Running records if WorkManager has no active job.
                    val cleaned = historyStore.load(markRunningAsInterrupted = true)
                    history = cleaned
                    historyStore.save(cleaned)
                    return@collect
                }
                when (work.state) {
                    WorkInfo.State.ENQUEUED,
                    WorkInfo.State.RUNNING,
                    WorkInfo.State.BLOCKED -> {
                        activeWorkId = work.id
                        extractionRunning = true
                        busy = true
                        cancelling = false
                        val p = work.progress
                        val pStatus = p.getString(ExtractionWorker.KEY_STATUS)
                        if (!pStatus.isNullOrBlank()) status = pStatus
                        val pExpectedBytes = p.getLong(ExtractionWorker.KEY_EXPECTED_BYTES, 0L)
                        val pExpectedEntries = p.getInt(ExtractionWorker.KEY_EXPECTED_ENTRIES, 0)
                        if (pExpectedBytes > 0L) expectedBytes = pExpectedBytes
                        if (pExpectedEntries > 0) expectedEntries = pExpectedEntries
                        bytes = maxOf(bytes, p.getLong(ExtractionWorker.KEY_BYTES, 0L))
                        completedEntries =
                            maxOf(
                                completedEntries,
                                p.getInt(ExtractionWorker.KEY_COMPLETED_ENTRIES, 0),
                            )
                        history = historyStore.load(markRunningAsInterrupted = false)
                    }
                    WorkInfo.State.SUCCEEDED -> {
                        if (extractionRunning || activeWorkId == work.id) {
                            extractionRunning = false
                            activeWorkId = null
                            busy = false
                            cancelling = false
                            val out = work.outputData
                            bytes = out.getLong(ExtractionWorker.KEY_BYTES, expectedBytes)
                            completedEntries =
                                out.getInt(ExtractionWorker.KEY_COMPLETED_ENTRIES, expectedEntries)
                            status =
                                out.getString(ExtractionWorker.KEY_STATUS) ?: "Extraction complete"
                            if (out.getBoolean(ExtractionWorker.KEY_ORIGINAL_DELETED, false)) {
                                info = null
                                tree = null
                                folder = ""
                                search = ""
                            }
                            clearSelection()
                            history = historyStore.load(markRunningAsInterrupted = true)
                        }
                    }
                    WorkInfo.State.FAILED -> {
                        if (extractionRunning || activeWorkId == work.id) {
                            extractionRunning = false
                            activeWorkId = null
                            busy = false
                            cancelling = false
                            val out = work.outputData
                            val cancelled = out.getBoolean(ExtractionWorker.KEY_CANCELLED, false)
                            val detail =
                                out.getString(ExtractionWorker.KEY_ERROR) ?: "Extraction failed"
                            status = if (cancelled) "Cancelled" else "Operation failed"
                            if (!cancelled) error = detail
                            history = historyStore.load(markRunningAsInterrupted = true)
                        }
                    }
                    WorkInfo.State.CANCELLED -> {
                        if (extractionRunning || activeWorkId == work.id) {
                            extractionRunning = false
                            activeWorkId = null
                            busy = false
                            cancelling = false
                            status = "Cancelled"
                            history = historyStore.load(markRunningAsInterrupted = true)
                        }
                    }
                }
            }
        }
    }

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

    internal fun navigate(path: String) {
        folder = path
        search = ""
    }

    internal fun setSearch(value: String) {
        search = value
    }

    internal fun up(): Boolean {
        if (selecting) {
            clearSelection()
            return true
        }
        if (search.isNotEmpty()) {
            search = ""
            return true
        }
        if (folder.isEmpty()) return false
        folder = folder.substringBeforeLast('/', "")
        return true
    }

    internal fun startSelection() {
        if (!busy) selecting = true
    }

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

    internal fun clearSelection() {
        selecting = false
        selected = emptySet()
    }

    internal fun clearHistory() {
        if (busy) return
        history = emptyList()
        historyStore.save(history)
    }

    fun dismissError() {
        error = null
    }

    fun dismissPreview() {
        preview = null
    }

    fun showError(message: String) {
        error = message
    }

    fun cancel() {
        if (!busy || cancelling) return
        cancelling = true
        status = "Cancelling…"
        if (extractionRunning) {
            workManager.cancelUniqueWork(ExtractionWorker.UNIQUE_WORK_NAME)
        } else {
            engine?.cancel()
        }
    }

    private fun run(
        message: String,
        block: suspend (ArchiveEngine) -> String,
    ) {
        if (busy) return
        val task = ArchiveEngine(resolver)
        engine = task
        busy = true
        cancelling = false
        status = message
        bytes = 0
        completedEntries = 0
        expectedEntries = 0
        expectedBytes = 0
        error = null
        viewModelScope.launch {
            val ticker = launch {
                while (isActive) {
                    bytes = maxOf(bytes, task.progress())
                    delay(200)
                }
            }
            try {
                status = block(task)
            } catch (e: CancellationException) {
                throw e
            } catch (e: ArchiveTreeLimitException) {
                status = "Archive too complex to browse"
                error = e.message ?: "Archive folder structure exceeds safe display limits."
            } catch (e: Exception) {
                val cancelled = task.isCancelled
                status = if (cancelled) "Cancelled" else "Operation failed"
                if (!cancelled) error = e.message ?: "Archive operation failed"
            } catch (_: UnsatisfiedLinkError) {
                status = "Operation failed"
                error = "Native ZIP engine is missing from this APK"
            } finally {
                ticker.cancel()
                busy = false
                cancelling = false
                engine = null
            }
        }
    }

    fun open(uri: Uri) {
        if (busy) {
            error = "Finish or cancel the current operation before opening another archive."
            return
        }
        run("Reading archive…") { task ->
            val (result, index) =
                withContext(Dispatchers.IO) {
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
        val total = runCatching {
            safeTotalBytes(targets)
        }
            .getOrElse {
                error = "Archive size exceeds supported limits."
                return
            }
        val jobId = System.currentTimeMillis()
        val selectionFile =
            ExtractionWorker.writeSelectionFile(getApplication(), jobId, selectedIndices)
        val record =
            ExtractionRecord(
                id = jobId,
                name = archive.name,
                entries = targets.size,
                bytes = total,
                state = ExtractionState.Running,
                sourceUri = archive.uri.toString(),
                destinationUri = uri.toString(),
            )
        historyStore.upsert(record)
        history = historyStore.load(markRunningAsInterrupted = false)

        busy = true
        extractionRunning = true
        cancelling = false
        status = "Extracting…"
        bytes = 0
        completedEntries = 0
        expectedEntries = targets.size
        expectedBytes = total
        error = null

        val request =
            OneTimeWorkRequestBuilder<ExtractionWorker>()
                .setInputData(
                    workDataOf(
                        ExtractionWorker.KEY_JOB_ID to jobId,
                        ExtractionWorker.KEY_SOURCE_URI to archive.uri.toString(),
                        ExtractionWorker.KEY_DEST_URI to uri.toString(),
                        ExtractionWorker.KEY_ARCHIVE_NAME to archive.name,
                        ExtractionWorker.KEY_FLATTEN to flattenFolders,
                        ExtractionWorker.KEY_DELETE_ORIGINAL to deleteOriginal,
                        ExtractionWorker.KEY_EXPECTED_ENTRIES to targets.size,
                        ExtractionWorker.KEY_EXPECTED_BYTES to total,
                        ExtractionWorker.KEY_SELECTION_FILE to selectionFile,
                    ),
                )
                .build()

        activeWorkId = request.id
        workManager.enqueueUniqueWork(
            ExtractionWorker.UNIQUE_WORK_NAME,
            ExistingWorkPolicy.KEEP,
            request,
        )
    }

    fun preview(entry: ArchiveEntry) {
        val archive = info ?: return
        if (busy) return
        val ext = entry.path.substringAfterLast('.', "").lowercase()
        if (
            entry.encrypted ||
                entry.size > maxPreviewBytes ||
                (ext !in imagePreviewTypes && ext !in textPreviewTypes)
        ) {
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

    override fun onCleared() {
        // Only cancel short-lived UI operations; WorkManager extractions survive ViewModel
        // teardown.
        engine?.cancel()
        super.onCleared()
    }
}
