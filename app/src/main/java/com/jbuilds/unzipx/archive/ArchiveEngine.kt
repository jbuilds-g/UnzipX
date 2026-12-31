package com.jbuilds.unzipx.archive

import android.content.ContentResolver
import android.net.Uri
import android.os.Environment
import android.os.StatFs
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import org.json.JSONArray

data class ArchiveEntry(
    val index: Int,
    val path: String,
    val size: Long,
    val compressed: Long,
    val directory: Boolean,
    val encrypted: Boolean,
)

data class ArchiveInfo(val uri: Uri, val name: String, val entries: List<ArchiveEntry>) {
    val totalBytes: Long = entries.fold(0L) { total, entry -> Math.addExact(total, entry.size) }
}

internal data class Layout(val root: String, val strip: String?) {
    fun path(entry: String): String =
        if (strip == null) entry else entry.removePrefix(strip).removePrefix("/")
}

internal fun layout(name: String, entries: List<ArchiveEntry>, flatten: Boolean): Layout {
    val fallback =
        name
            .substringBeforeLast('.', name)
            .replace(Regex("[^\\p{L}\\p{N}._ -]"), "_")
            .trim()
            .take(80)
            .takeUnless { it.isBlank() || it == "." || it == ".." } ?: "Archive"
    val first = entries.firstOrNull()?.path?.substringBefore('/')
    val common = first?.takeIf { root ->
        entries.all { it.path.startsWith(root + "/") || (it.path == root && it.directory) }
    }
    return if (flatten && common != null) Layout(common, common) else Layout(fallback, null)
}

internal fun selectEntries(
    entries: List<ArchiveEntry>,
    selectedIndices: Set<Int>?,
): List<ArchiveEntry> =
    if (selectedIndices == null) entries else entries.filter { it.index in selectedIndices }

internal fun toggleEntrySelection(
    entries: List<ArchiveEntry>,
    selected: Set<Int>,
    entry: ArchiveEntry,
): Set<Int> {
    if (!entry.directory) {
        return if (entry.index in selected) selected - entry.index else selected + entry.index
    }
    val prefix = entry.path.trimEnd('/') + "/"
    val group =
        entries
            .filter { it.index == entry.index || it.path.startsWith(prefix) }
            .map { it.index }
            .toSet()
    return if (group.all { it in selected }) selected - group else selected + group
}

internal fun safeTotalBytes(entries: List<ArchiveEntry>): Long =
    entries.fold(0L) { total, entry -> Math.addExact(total, entry.size) }

internal fun checkAvailableStorage(requiredBytes: Long, availableBytes: Long?) {
    if (availableBytes != null && requiredBytes > availableBytes) {
        val needMb = (requiredBytes + (1024L * 1024L - 1)) / (1024L * 1024L)
        val freeMb = availableBytes / (1024L * 1024L)
        throw IOException(
            "Not enough free storage space for extraction (need ~${needMb} MB, available ~${freeMb} MB).",
        )
    }
}

internal class ExtractionException(
    message: String,
    val extractedFiles: Int,
    val retainedItems: Int,
    cause: Throwable? = null,
) : IOException(message, cause)

internal fun formatExtractionFailure(
    reason: String,
    cancelled: Boolean,
    extractedFiles: Int,
    retainedItems: Int,
): String {
    val prefix = if (cancelled) "Cancelled." else reason.ifBlank { "Extraction failed." }
    return when {
        retainedItems == 0 && extractedFiles == 0 ->
            if (cancelled) "$prefix Destination folder was cleaned up."
            else "$prefix No files were left behind."
        retainedItems == 0 -> "$prefix Extracted files and temporary folders were cleaned up."
        else ->
            "$prefix Stopped after $extractedFiles file(s); $retainedItems item(s) could not be removed from the destination."
    }
}

private const val MAX_CLEANUP_ITEMS = 500

private fun defaultAvailableBytes(tree: Uri): Long? = runCatching {
    val docId = DocumentsContract.getTreeDocumentId(tree)
    val basePath =
        when {
            docId.startsWith("primary:") -> {
                val rel = docId.removePrefix("primary:").trimStart('/')
                File(Environment.getExternalStorageDirectory(), rel)
            }
            else -> return null
        }
    val probe = if (basePath.exists()) basePath else Environment.getExternalStorageDirectory()
    StatFs(probe.path).availableBytes
}
    .getOrNull()

internal class ArchiveEngine(
    private val resolver: ContentResolver,
    private val availableBytesProvider: (Uri) -> Long? = ::defaultAvailableBytes,
) {
    private val cancelled = AtomicBoolean(false)
    @Volatile private var active: Long = 0
    @Volatile private var lastProgress: Long = 0
    val isCancelled: Boolean
        get() = cancelled.get()

    fun cancel() {
        cancelled.set(true)
        active.takeIf { it != 0L }?.let(NativeZip::cancel)
    }

    fun progress(): Long = active.takeIf { it != 0L }?.let(NativeZip::progress) ?: lastProgress

    fun checkCancelled() {
        if (cancelled.get()) throw IOException("Cancelled")
    }

    private fun <T> session(uri: Uri, block: (Long) -> T): T {
        checkCancelled()
        val handle =
            resolver.openFileDescriptor(uri, "r")?.use { NativeZip.open(it.fd) }
                ?: throw IOException("Cannot open archive")
        active = handle
        try {
            checkCancelled()
            return block(handle)
        } finally {
            lastProgress = NativeZip.progress(handle)
            active = 0
            NativeZip.close(handle)
        }
    }

    private fun entries(handle: Long): List<ArchiveEntry> {
        val data = JSONArray(NativeZip.list(handle))
        return List(data.length()) { i ->
                val e = data.getJSONObject(i)
                ArchiveEntry(
                    e.getInt("index"),
                    e.getString("path"),
                    e.getLong("size"),
                    e.getLong("compressed"),
                    e.getBoolean("directory"),
                    e.getBoolean("encrypted"),
                )
            }
            .also {
                require(it.all { e -> e.size >= 0 && e.compressed >= 0 }) { "Invalid archive size" }
            }
    }

    fun inspect(uri: Uri): ArchiveInfo =
        session(uri) { handle ->
            val name =
                resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                    if (it.moveToFirst()) it.getString(0) else null
                } ?: "Archive.zip"
            ArchiveInfo(uri, name, entries(handle)).also { it.totalBytes }
        }

    fun preview(info: ArchiveInfo, entry: ArchiveEntry): ByteArray =
        session(info.uri) { handle ->
            require(entries(handle) == info.entries) { "Archive changed; reopen it" }
            NativeZip.preview(handle, entry.index)
        }

    fun deleteArchive(uri: Uri): Boolean {
        checkCancelled()
        return runCatching { DocumentsContract.deleteDocument(resolver, uri) }.getOrDefault(false)
    }

    fun extract(
        info: ArchiveInfo,
        tree: Uri,
        flatten: Boolean,
        selectedIndices: Set<Int>? = null,
        onEntry: (Int, String) -> Unit,
    ): Uri =
        session(info.uri) { handle ->
            val current = entries(handle)
            require(current == info.entries) { "Archive changed; reopen it" }
            val targets = selectEntries(current, selectedIndices)
            require(targets.isNotEmpty()) { "No files selected" }
            require(targets.none { it.encrypted }) {
                "Password-protected ZIPs are not supported yet"
            }
            val max = 32L * 1024 * 1024 * 1024
            val targetBytes = safeTotalBytes(targets)
            require(targetBytes <= max) { "Archive exceeds the 32 GB safety limit" }
            checkAvailableStorage(targetBytes, availableBytesProvider(tree))

            val plan = layout(info.name, targets, flatten)
            val parent =
                DocumentsContract.buildDocumentUriUsingTree(
                    tree,
                    DocumentsContract.getTreeDocumentId(tree),
                )
            fun create(dir: Uri, mime: String, name: String): Uri =
                DocumentsContract.createDocument(resolver, dir, mime, name)
                    ?: throw IOException("Cannot create $name")

            // Always create a new root; never overwrite a pre-existing document.
            val root = create(parent, DocumentsContract.Document.MIME_TYPE_DIR, plan.root)
            val dirs = hashMapOf("" to root)
            val createdDocs = ArrayList<Uri>()
            createdDocs.add(root)
            var extractedFiles = 0

            fun directory(path: String): Uri {
                dirs[path]?.let {
                    return it
                }
                var key = ""
                var dir = root
                for (part in path.split('/')) {
                    checkCancelled()
                    key = if (key.isEmpty()) part else "$key/$part"
                    val previous = dir
                    dir =
                        dirs.getOrPut(key) {
                            create(previous, DocumentsContract.Document.MIME_TYPE_DIR, part).also {
                                createdDocs.add(it)
                            }
                        }
                }
                return dir
            }

            fun cleanupPartialExtraction(): Int {
                var remaining = 0
                // Remove newest documents first (files before their parent directories, root last).
                val toDelete = createdDocs.asReversed()
                val limit = minOf(toDelete.size, MAX_CLEANUP_ITEMS)
                for (i in 0 until limit) {
                    val deleted = runCatching {
                        DocumentsContract.deleteDocument(resolver, toDelete[i])
                    }
                        .getOrDefault(false)
                    if (!deleted) remaining++
                }
                if (toDelete.size > limit) remaining += (toDelete.size - limit)
                return remaining
            }

            try {
                var remaining = max
                targets.forEachIndexed { index, entry ->
                    checkCancelled()
                    val path = plan.path(entry.path)
                    onEntry(index, path)
                    if (path.isEmpty()) return@forEachIndexed
                    if (entry.directory) {
                        directory(path)
                        return@forEachIndexed
                    }
                    val dir = directory(path.substringBeforeLast('/', ""))
                    val filename = path.substringAfterLast('/')
                    val mime =
                        android.webkit.MimeTypeMap.getSingleton()
                            .getMimeTypeFromExtension(
                                filename.substringAfterLast('.', "").lowercase(),
                            ) ?: "application/octet-stream"
                    val out = create(dir, mime, filename)
                    var committed = false
                    try {
                        resolver.openFileDescriptor(out, "w")?.use { fd ->
                            remaining -= NativeZip.extract(handle, entry.index, fd.fd, remaining)
                        } ?: throw IOException("Cannot write $filename")
                        committed = true
                        extractedFiles++
                        createdDocs.add(out)
                    } finally {
                        if (!committed) {
                            runCatching { DocumentsContract.deleteDocument(resolver, out) }
                        }
                    }
                }
                checkCancelled()
                root
            } catch (e: Exception) {
                val retained = cleanupPartialExtraction()
                val message =
                    formatExtractionFailure(
                        reason = e.message ?: "Archive extraction failed.",
                        cancelled = isCancelled,
                        extractedFiles = extractedFiles,
                        retainedItems = retained,
                    )
                throw ExtractionException(message, extractedFiles, retained, e)
            }
        }
}
