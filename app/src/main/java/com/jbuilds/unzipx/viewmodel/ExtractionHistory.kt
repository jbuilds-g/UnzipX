package com.jbuilds.unzipx.viewmodel

import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

internal enum class ExtractionState {
    Running,
    Complete,
    Failed,
    Cancelled,
    Interrupted,
}

internal data class ExtractionRecord(
    val id: Long,
    val name: String,
    val entries: Int,
    val bytes: Long,
    val state: ExtractionState,
    val detail: String = "",
    val sourceUri: String = "",
    val destinationUri: String = "",
)

internal class ExtractionHistory(private val prefs: SharedPreferences) {
    fun load(markRunningAsInterrupted: Boolean = true): List<ExtractionRecord> = runCatching {
        val array = JSONArray(prefs.getString("extractionHistory", "[]"))
        List(array.length()) { index ->
            val item = array.getJSONObject(index)
            val state = ExtractionState.valueOf(item.getString("state"))
            val effectiveState =
                if (markRunningAsInterrupted && state == ExtractionState.Running) {
                    ExtractionState.Interrupted
                } else {
                    state
                }
            val effectiveDetail =
                if (markRunningAsInterrupted && state == ExtractionState.Running) {
                    "App stopped before extraction finished"
                } else {
                    item.optString("detail")
                }
            ExtractionRecord(
                id = item.getLong("id"),
                name = item.getString("name"),
                entries = item.getInt("entries"),
                bytes = item.getLong("bytes"),
                state = effectiveState,
                detail = effectiveDetail,
                sourceUri = item.optString("sourceUri"),
                destinationUri = item.optString("destinationUri"),
            )
        }
    }
        .getOrDefault(emptyList())

    fun upsert(record: ExtractionRecord) {
        val existing = load(markRunningAsInterrupted = false)
        save((listOf(record) + existing.filterNot { it.id == record.id }).take(100))
    }

    fun save(records: List<ExtractionRecord>) {
        val array = JSONArray()
        records.take(100).forEach { record ->
            array.put(
                JSONObject().apply {
                    put("id", record.id)
                    put("name", record.name)
                    put("entries", record.entries)
                    put("bytes", record.bytes)
                    put("state", record.state.name)
                    put("detail", record.detail)
                    if (record.sourceUri.isNotBlank()) put("sourceUri", record.sourceUri)
                    if (record.destinationUri.isNotBlank())
                        put("destinationUri", record.destinationUri)
                },
            )
        }
        prefs.edit().putString("extractionHistory", array.toString()).apply()
    }
}
