package com.jbuilds.unzipx.viewmodel

import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

internal enum class ExtractionState { Running, Complete, Failed, Cancelled, Interrupted }

internal data class ExtractionRecord(
    val id: Long,
    val name: String,
    val entries: Int,
    val bytes: Long,
    val state: ExtractionState,
    val detail: String = ""
)

internal class ExtractionHistory(private val prefs: SharedPreferences) {
    fun load(): List<ExtractionRecord> = runCatching {
        val array = JSONArray(prefs.getString("extractionHistory", "[]"))
        List(array.length()) { index ->
            val item = array.getJSONObject(index)
            val state = ExtractionState.valueOf(item.getString("state"))
            ExtractionRecord(
                item.getLong("id"), item.getString("name"), item.getInt("entries"),
                item.getLong("bytes"),
                if (state == ExtractionState.Running) ExtractionState.Interrupted else state,
                if (state == ExtractionState.Running) "App stopped before extraction finished" else item.optString("detail")
            )
        }
    }.getOrDefault(emptyList())

    fun save(records: List<ExtractionRecord>) {
        val array = JSONArray()
        records.take(100).forEach { record ->
            array.put(JSONObject().apply {
                put("id", record.id)
                put("name", record.name)
                put("entries", record.entries)
                put("bytes", record.bytes)
                put("state", record.state.name)
                put("detail", record.detail)
            })
        }
        prefs.edit().putString("extractionHistory", array.toString()).apply()
    }
}
