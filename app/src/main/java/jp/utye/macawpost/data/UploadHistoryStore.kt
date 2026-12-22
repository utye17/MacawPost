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
    val deletedFromPhoneAtEpochMillis: Long? = null,
    val sizeConfirmed: Boolean = true,
    val mediaStoreUri: String? = null,
) {
    val historyKey: String
        get() = "$sourceUri|$remotePath|$sentAtEpochMillis"
}

class UploadHistoryStore(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)

    @Synchronized
    fun load(): List<UploadHistoryRecord> {
        val raw = preferences.getString(KEY_RECORDS, "[]") ?: "[]"
        val records = try {
            JSONArray(raw)
        } catch (_: Exception) {
            return emptyList()
        }
        return buildList(records.length()) {
            for (index in 0 until records.length()) {
                val record = records.optJSONObject(index) ?: continue
                val sourceUri = record.optString("sourceUri").takeIf(String::isNotBlank) ?: continue
                val displayName = record.optString("displayName").takeIf(String::isNotBlank) ?: continue
                val remotePath = record.optString("remotePath").takeIf(String::isNotBlank) ?: continue
                val sizeBytes = record.optLong("sizeBytes", 0L)
                val sentAtEpochMillis = record.optLong("sentAtEpochMillis", 0L)
                val deletedAt = if (record.has("deletedFromPhoneAtEpochMillis") && !record.isNull("deletedFromPhoneAtEpochMillis")) {
                    record.optLong("deletedFromPhoneAtEpochMillis")
                } else {
                    null
                }
                val mediaStoreUri = if (record.has("mediaStoreUri") && !record.isNull("mediaStoreUri")) {
                    record.optString("mediaStoreUri").takeIf(String::isNotBlank)
                } else {
                    null
                }
                val sizeConfirmed = if (record.has("sizeConfirmed") && !record.isNull("sizeConfirmed")) {
                    record.optBoolean("sizeConfirmed", true)
                } else {
                    true
                }
                add(
                    UploadHistoryRecord(
                        sourceUri = sourceUri,
                        displayName = displayName,
                        sizeBytes = sizeBytes,
                        remotePath = remotePath,
                        sentAtEpochMillis = sentAtEpochMillis,
                        deletedFromPhoneAtEpochMillis = deletedAt,
                        sizeConfirmed = sizeConfirmed,
                        mediaStoreUri = mediaStoreUri,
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

    @Synchronized
    fun markDeletedFromPhone(keys: Set<String>, deletedAtEpochMillis: Long) {
        if (keys.isEmpty()) return
        var changed = false
        val updated = load().map { record ->
            if (record.historyKey in keys && record.deletedFromPhoneAtEpochMillis == null) {
                changed = true
                record.copy(deletedFromPhoneAtEpochMillis = deletedAtEpochMillis)
            } else {
                record
            }
        }
        if (!changed) return
        val records = JSONArray().apply {
            updated.forEach { put(it.toJson()) }
        }
        preferences.edit().putString(KEY_RECORDS, records.toString()).apply()
    }

    private fun UploadHistoryRecord.toJson(): JSONObject = JSONObject()
        .put("sourceUri", sourceUri)
        .put("displayName", displayName)
        .put("sizeBytes", sizeBytes)
        .put("remotePath", remotePath)
        .put("sentAtEpochMillis", sentAtEpochMillis)
        .put("sizeConfirmed", sizeConfirmed)
        .apply {
            if (mediaStoreUri != null) {
                put("mediaStoreUri", mediaStoreUri)
            } else {
                put("mediaStoreUri", JSONObject.NULL)
            }
            if (deletedFromPhoneAtEpochMillis != null) {
                put("deletedFromPhoneAtEpochMillis", deletedFromPhoneAtEpochMillis)
            } else {
                put("deletedFromPhoneAtEpochMillis", JSONObject.NULL)
            }
        }

    private companion object {
        const val PREFERENCES_NAME = "upload_history"
        const val KEY_RECORDS = "records"
    }
}
