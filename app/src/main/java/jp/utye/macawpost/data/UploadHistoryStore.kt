package jp.utye.macawpost.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class UploadHistoryRecord(
    val sourceUri: String,
    val displayName: String,
    val sizeBytes: Long,
    val remotePath: String,
    val sentAtEpochMillis: Long,
)

class UploadHistoryStore(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)

    @Synchronized
    fun load(): List<UploadHistoryRecord> {
        val records = JSONArray(preferences.getString(KEY_RECORDS, "[]"))
        return buildList(records.length()) {
            for (index in 0 until records.length()) {
                val record = records.getJSONObject(index)
                add(
                    UploadHistoryRecord(
                        sourceUri = record.getString("sourceUri"),
                        displayName = record.getString("displayName"),
                        sizeBytes = record.getLong("sizeBytes"),
                        remotePath = record.getString("remotePath"),
                        sentAtEpochMillis = record.getLong("sentAtEpochMillis"),
                    ),
                )
            }
        }
    }

    @Synchronized
    fun record(record: UploadHistoryRecord) {
        val records = JSONArray().apply {
            load().forEach { put(it.toJson()) }
            put(record.toJson())
        }
        preferences.edit().putString(KEY_RECORDS, records.toString()).apply()
    }

    private fun UploadHistoryRecord.toJson(): JSONObject = JSONObject()
        .put("sourceUri", sourceUri)
        .put("displayName", displayName)
        .put("sizeBytes", sizeBytes)
        .put("remotePath", remotePath)
        .put("sentAtEpochMillis", sentAtEpochMillis)

    private companion object {
        const val PREFERENCES_NAME = "upload_history"
        const val KEY_RECORDS = "records"
    }
}
