package com.jbuilds.unzipx.worker

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.jbuilds.unzipx.R
import com.jbuilds.unzipx.archive.ArchiveEngine
import com.jbuilds.unzipx.archive.canDeleteOriginal
import com.jbuilds.unzipx.archive.selectEntries
import com.jbuilds.unzipx.viewmodel.ExtractionHistory
import com.jbuilds.unzipx.viewmodel.ExtractionRecord
import com.jbuilds.unzipx.viewmodel.ExtractionState
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray

internal class ExtractionWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    private val prefs = appContext.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val historyStore = ExtractionHistory(prefs)

    override suspend fun doWork(): Result {
        val jobId = inputData.getLong(KEY_JOB_ID, System.currentTimeMillis())
        val sourceUriString = inputData.getString(KEY_SOURCE_URI) ?: return Result.failure()
        val destUriString = inputData.getString(KEY_DEST_URI) ?: return Result.failure()
        val archiveName = inputData.getString(KEY_ARCHIVE_NAME) ?: "Archive.zip"
        val flatten = inputData.getBoolean(KEY_FLATTEN, true)
        val deleteOriginal = inputData.getBoolean(KEY_DELETE_ORIGINAL, false)
        val expectedEntries = inputData.getInt(KEY_EXPECTED_ENTRIES, 0)
        val expectedBytes = inputData.getLong(KEY_EXPECTED_BYTES, 0L)
        val selectionFilePath = inputData.getString(KEY_SELECTION_FILE)

        val sourceUri = Uri.parse(sourceUriString)
        val destUri = Uri.parse(destUriString)
        val engine = ArchiveEngine(applicationContext.contentResolver)

        val record =
            ExtractionRecord(
                id = jobId,
                name = archiveName,
                entries = expectedEntries,
                bytes = expectedBytes,
                state = ExtractionState.Running,
                sourceUri = sourceUriString,
                destinationUri = destUriString,
            )
        historyStore.upsert(record)
        runCatching { setForeground(createForegroundInfo(archiveName, 0, expectedBytes)) }

        var lastProgressUpdate = 0L
        return try {
            val selectedIndices = readSelectionFile(selectionFilePath)
            val resultMessage =
                withContext(Dispatchers.IO) {
                    val info = engine.inspect(sourceUri)
                    val targets = selectEntries(info.entries, selectedIndices)
                    require(targets.isNotEmpty()) { "No files selected" }
                    if (deleteOriginal && !canDeleteOriginal(info.entries, selectedIndices)) {
                        throw IllegalArgumentException(
                            "The original ZIP can only be deleted after extracting every entry.",
                        )
                    }

                    engine.extract(info, destUri, flatten, selectedIndices) { index, _ ->
                        val now = System.currentTimeMillis()
                        if (isStopped) engine.cancel()
                        if (index % 16 == 0 || now - lastProgressUpdate >= 250L) {
                            lastProgressUpdate = now
                            val doneBytes =
                                engine.progress().coerceAtMost(expectedBytes.coerceAtLeast(0L))
                            setProgressAsync(
                                workDataOf(
                                    KEY_JOB_ID to jobId,
                                    KEY_BYTES to doneBytes,
                                    KEY_COMPLETED_ENTRIES to index,
                                    KEY_EXPECTED_BYTES to expectedBytes,
                                    KEY_EXPECTED_ENTRIES to targets.size,
                                    KEY_STATUS to "Extracting…",
                                ),
                            )
                        }
                    }

                    if (deleteOriginal && !engine.isCancelled && !isStopped) {
                        // Never delete a source that was only partially extracted.
                        val deleted = engine.deleteArchive(sourceUri)
                        if (deleted) "Extraction complete · Original ZIP deleted"
                        else "Extraction complete · Original ZIP retained"
                    } else {
                        "Extraction complete"
                    }
                }

            historyStore.upsert(
                record.copy(state = ExtractionState.Complete, detail = resultMessage),
            )
            Result.success(
                workDataOf(
                    KEY_JOB_ID to jobId,
                    KEY_BYTES to expectedBytes,
                    KEY_COMPLETED_ENTRIES to expectedEntries,
                    KEY_STATUS to resultMessage,
                    KEY_ORIGINAL_DELETED to resultMessage.contains("Original ZIP deleted"),
                ),
            )
        } catch (e: CancellationException) {
            engine.cancel()
            val detail = "Cancelled. Any removable temporary files were cleaned up."
            historyStore.upsert(record.copy(state = ExtractionState.Cancelled, detail = detail))
            throw e
        } catch (e: Exception) {
            val cancelled = engine.isCancelled || isStopped
            val detail = e.message ?: if (cancelled) "Cancelled." else "Extraction failed"
            historyStore.upsert(
                record.copy(
                    state = if (cancelled) ExtractionState.Cancelled else ExtractionState.Failed,
                    detail = detail,
                ),
            )
            Result.failure(
                workDataOf(
                    KEY_JOB_ID to jobId,
                    KEY_ERROR to detail,
                    KEY_CANCELLED to cancelled,
                ),
            )
        } catch (_: UnsatisfiedLinkError) {
            val msg = "Native ZIP engine is missing from this APK"
            historyStore.upsert(record.copy(state = ExtractionState.Failed, detail = msg))
            Result.failure(workDataOf(KEY_JOB_ID to jobId, KEY_ERROR to msg))
        } finally {
            if (!selectionFilePath.isNullOrBlank()) {
                runCatching { File(selectionFilePath).delete() }
            }
        }
    }

    private fun readSelectionFile(path: String?): Set<Int>? {
        if (path.isNullOrBlank()) return null
        val file = File(path)
        if (!file.exists()) return null
        val array = JSONArray(file.readText())
        return HashSet<Int>(array.length()).apply {
            for (i in 0 until array.length()) add(array.getInt(i))
        }
    }

    private fun createForegroundInfo(
        name: String,
        doneBytes: Long,
        totalBytes: Long,
    ): ForegroundInfo {
        ensureChannel()
        val cancelIntent = WorkManager.getInstance(applicationContext).createCancelPendingIntent(id)
        val progressMax = if (totalBytes > 0L) 100 else 0
        val progressCur =
            if (totalBytes > 0L)
                ((doneBytes.toDouble() / totalBytes) * 100).toInt().coerceIn(0, 100)
            else 0
        val notification =
            NotificationCompat.Builder(applicationContext, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_launcher)
                .setContentTitle("Extracting $name")
                .setContentText("Running in background")
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setProgress(progressMax, progressCur, totalBytes <= 0L)
                .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Cancel", cancelIntent)
                .build()

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            )
        } else {
            ForegroundInfo(NOTIFICATION_ID, notification)
        }
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager =
                applicationContext.getSystemService(Context.NOTIFICATION_SERVICE)
                    as NotificationManager
            if (manager.getNotificationChannel(CHANNEL_ID) == null) {
                manager.createNotificationChannel(
                    NotificationChannel(
                        CHANNEL_ID,
                        "Archive Extraction",
                        NotificationManager.IMPORTANCE_LOW,
                    ),
                )
            }
        }
    }

    companion object {
        const val UNIQUE_WORK_NAME = "unzipx_extraction"
        const val CHANNEL_ID = "unzipx_extraction_channel"
        private const val NOTIFICATION_ID = 4102

        const val KEY_JOB_ID = "job_id"
        const val KEY_SOURCE_URI = "source_uri"
        const val KEY_DEST_URI = "dest_uri"
        const val KEY_ARCHIVE_NAME = "archive_name"
        const val KEY_FLATTEN = "flatten"
        const val KEY_DELETE_ORIGINAL = "delete_original"
        const val KEY_EXPECTED_ENTRIES = "expected_entries"
        const val KEY_EXPECTED_BYTES = "expected_bytes"
        const val KEY_SELECTION_FILE = "selection_file"
        const val KEY_COMPLETED_ENTRIES = "completed_entries"
        const val KEY_BYTES = "bytes"
        const val KEY_STATUS = "status"
        const val KEY_ERROR = "error"
        const val KEY_CANCELLED = "cancelled"
        const val KEY_ORIGINAL_DELETED = "original_deleted"

        fun writeSelectionFile(context: Context, jobId: Long, selected: Set<Int>?): String? {
            if (selected == null) return null
            val file = File(context.cacheDir, "extraction_selection_$jobId.json")
            val array = JSONArray()
            selected.forEach { array.put(it) }
            file.writeText(array.toString())
            return file.absolutePath
        }
    }
}
