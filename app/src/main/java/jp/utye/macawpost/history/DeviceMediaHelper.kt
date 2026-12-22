package jp.utye.macawpost.history

import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.activity.result.IntentSenderRequest
import androidx.core.net.toUri

sealed interface DeleteRequestPreparation {
    data class Ready(
        val intentSenderRequest: IntentSenderRequest,
        val requestedEntries: List<SentHistoryEntry>,
        val unresolvableEntries: List<SentHistoryEntry>,
    ) : DeleteRequestPreparation

    data class Unavailable(val message: String) : DeleteRequestPreparation
}

object DeviceMediaHelper {
    /**
     * 履歴に記録された sourceUri から MediaStore の実体 URI への解決を試みる。
     * Photo Picker URI (content://media/picker/...) の場合は Android 10+ で MediaStore.getMediaUri を使う。
     */
    fun resolveMediaStoreUri(context: Context, sourceUriString: String): Uri? {
        val uri = runCatching { sourceUriString.toUri() }.getOrNull() ?: return null
        if (uri.scheme != "content") return null

        if (isDirectMediaStoreUri(uri)) {
            return uri
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolved = runCatching {
                MediaStore.getMediaUri(context, uri)
            }.getOrNull()
            if (resolved != null && resolved.scheme == "content") {
                return resolved
            }
        }
        return null
    }

    /**
     * ファイルがまだスマホ上に存在するかを確認する。
     * エラーやアクセス不能（既に削除された等）は例外にせず false（存在しない）として扱う。
     */
    fun existsOnDevice(context: Context, sourceUriString: String): Boolean {
        val uri = runCatching { sourceUriString.toUri() }.getOrNull() ?: return false
        val candidateUri = resolveMediaStoreUri(context, sourceUriString) ?: uri
        return try {
            val foundByQuery = context.contentResolver.query(
                candidateUri,
                arrayOf(MediaStore.MediaColumns._ID),
                null,
                null,
                null,
            )?.use { cursor ->
                cursor.moveToFirst()
            } ?: false
            if (foundByQuery) {
                true
            } else {
                // 一部のプロバイダでは query で行が返らない場合があるため、Descriptor の有無だけ確認する
                context.contentResolver.openAssetFileDescriptor(candidateUri, "r")?.use { true } ?: false
            }
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Android 11 (API 30) 以降でシステム標準の削除確認 (MediaStore.createDeleteRequest) を構築する。
     * API 30 未満では確認なしの自動削除を絶対に行わず、案内メッセージを返す。
     */
    fun prepareDeleteRequest(
        context: Context,
        targets: List<SentHistoryEntry>,
    ): DeleteRequestPreparation {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            return DeleteRequestPreparation.Unavailable(
                "この端末のAndroidバージョンではアプリからの削除確認に対応していません。写真アプリから削除してください。",
            )
        }

        val eligible = targets.filter { it.canDeleteFromPhone }
        if (eligible.isEmpty()) {
            return DeleteRequestPreparation.Unavailable("削除できるファイルがありません。")
        }

        val requestedEntries = mutableListOf<SentHistoryEntry>()
        val unresolvableEntries = mutableListOf<SentHistoryEntry>()
        val mediaUris = mutableListOf<Uri>()

        for (entry in eligible) {
            val mediaUri = resolveMediaStoreUri(context, entry.record.sourceUri)
            if (mediaUri != null) {
                requestedEntries += entry
                mediaUris += mediaUri
            } else {
                unresolvableEntries += entry
            }
        }

        if (mediaUris.isEmpty()) {
            return DeleteRequestPreparation.Unavailable(
                "このファイルはシステム削除確認に渡せませんでした。写真アプリから削除してください。",
            )
        }

        return try {
            val pendingIntent = MediaStore.createDeleteRequest(context.contentResolver, mediaUris)
            DeleteRequestPreparation.Ready(
                intentSenderRequest = IntentSenderRequest.Builder(pendingIntent.intentSender).build(),
                requestedEntries = requestedEntries,
                unresolvableEntries = unresolvableEntries,
            )
        } catch (_: Exception) {
            DeleteRequestPreparation.Unavailable(
                "システム削除確認を開けませんでした。写真アプリから削除してください。",
            )
        }
    }

    private fun isDirectMediaStoreUri(uri: Uri): Boolean {
        val authority = uri.authority ?: return false
        if (authority != MediaStore.AUTHORITY) return false
        val path = uri.path ?: return false
        return path.contains("/images/media/") ||
            path.contains("/video/media/") ||
            path.contains("/audio/media/") ||
            path.contains("/file/")
    }
}
