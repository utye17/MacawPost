package jp.utye.macawpost.history

import android.app.PendingIntent
import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.activity.result.IntentSenderRequest
import androidx.core.net.toUri
import jp.utye.macawpost.data.UploadHistoryRecord
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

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
     * 既存の存在確認向けであり、履歴情報との照合は行わない。
     */
    fun resolveMediaStoreUri(context: Context, sourceUriString: String): Uri? {
        val uri = runCatching { sourceUriString.toUri() }.getOrNull() ?: return null
        if (uri.scheme != "content") return null

        if (isDirectMediaStoreUri(uri)) {
            return uri
        }
        return resolveUnverifiedPickerUri(context, uri)
    }

    /**
     * 削除向けの候補解決。候補URIの読み取り照合は行わない。
     */
    suspend fun resolveMediaStoreUri(context: Context, record: UploadHistoryRecord): Uri? =
        withContext(Dispatchers.IO) {
            resolveMediaStoreUrisOnIo(context, record).firstOrNull()
        }

    private fun resolveMediaStoreUrisOnIo(context: Context, record: UploadHistoryRecord): List<Uri> {
        val storedUri = record.mediaStoreUri
            ?.let { runCatching { it.toUri() }.getOrNull() }
                ?.takeIf { it.scheme == "content" }
        if (storedUri != null) {
            return listOf(storedUri)
        }

            val sourceUri = runCatching { record.sourceUri.toUri() }.getOrNull() ?: return emptyList()
            if (sourceUri.scheme != "content") return emptyList()

        if (isDirectMediaStoreUri(sourceUri)) {
            return listOf(sourceUri)
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val resolved = runCatching { MediaStore.getMediaUri(context, sourceUri) }.getOrNull()
            if (resolved != null) {
                return listOf(resolved)
            }
        }

        // Photo Picker の grant は元 URI にだけ有効で、IDから組み直した MediaStore URI は
        // 権限なしアプリから query / open できない。事前の読み取り照合はせず、
        // 安全性はシステム削除確認と削除後の picker URI による照合に委ねる。
        val id = MediaStoreUriRules.extractPhotoPickerMediaId(sourceUri.toString()) ?: return emptyList()
        return pickerIdCandidates(context, sourceUri, id)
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
    suspend fun prepareDeleteRequest(
        context: Context,
        targets: List<SentHistoryEntry>,
    ): DeleteRequestPreparation = withContext(Dispatchers.IO) {
        prepareDeleteRequestOnIo(context, targets)
    }

    private fun prepareDeleteRequestOnIo(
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
        val mediaUris = linkedSetOf<Uri>()
        val entryCandidates = mutableListOf<Pair<SentHistoryEntry, List<Uri>>>()

        for (entry in eligible) {
            val candidates = resolveMediaStoreUrisOnIo(context, entry.record)
            if (candidates.isNotEmpty()) {
                entryCandidates += entry to candidates
                mediaUris += candidates
            } else {
                unresolvableEntries += entry
            }
        }

        if (mediaUris.isEmpty()) {
            return DeleteRequestPreparation.Unavailable(
                "このファイルはシステム削除確認に渡せませんでした。写真アプリから削除してください。",
            )
        }

        val successfulRequest = createDeleteRequestWithFallback(context, mediaUris.toList())
        return if (successfulRequest == null) {
            DeleteRequestPreparation.Unavailable(
                "システム削除確認を開けませんでした。写真アプリから削除してください。",
            )
        } else {
            val (acceptedUris, pendingIntent) = successfulRequest
            val acceptedUriSet = acceptedUris.toSet()
            for ((entry, candidates) in entryCandidates) {
                if (candidates.any { it in acceptedUriSet }) {
                    requestedEntries += entry
                } else {
                    unresolvableEntries += entry
                }
            }
            DeleteRequestPreparation.Ready(
                intentSenderRequest = IntentSenderRequest.Builder(pendingIntent.intentSender).build(),
                requestedEntries = requestedEntries,
                unresolvableEntries = unresolvableEntries,
            )
        }
    }

    private fun createDeleteRequestWithFallback(
        context: Context,
        mediaUris: List<Uri>,
    ): Pair<List<Uri>, PendingIntent>? {
        var candidates = mediaUris
        while (candidates.isNotEmpty()) {
            try {
                return candidates to MediaStore.createDeleteRequest(context.contentResolver, candidates)
            } catch (_: Exception) {
                val reducedRequest = candidates.indices.firstNotNullOfOrNull { excludedIndex ->
                    val reduced = candidates.filterIndexed { index, _ -> index != excludedIndex }
                    if (reduced.isEmpty()) {
                        null
                    } else {
                        try {
                            reduced to MediaStore.createDeleteRequest(context.contentResolver, reduced)
                        } catch (_: Exception) {
                            null
                        }
                    }
                }
                if (reducedRequest != null) {
                    return reducedRequest
                }
                candidates = candidates.dropLast(1)
            }
        }
        return null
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

    private fun resolveUnverifiedPickerUri(context: Context, sourceUri: Uri): Uri? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val resolved = runCatching { MediaStore.getMediaUri(context, sourceUri) }.getOrNull()
            if (resolved != null && resolved.scheme == "content") return resolved
        }

        val id = MediaStoreUriRules.extractPhotoPickerMediaId(sourceUri.toString()) ?: return null
        return pickerIdCandidates(context, sourceUri, id)
            .firstOrNull { candidate ->
                try {
                    context.contentResolver.query(
                        candidate,
                        arrayOf(MediaStore.MediaColumns._ID),
                        null,
                        null,
                        null,
                    )?.use { it.moveToFirst() } ?: false
                } catch (_: Exception) {
                    false
                }
            }
    }

    private fun pickerIdCandidates(context: Context, sourceUri: Uri, id: Long): List<Uri> {
        val mimeType = runCatching { context.contentResolver.getType(sourceUri) }.getOrNull()
        val kind = MediaStoreUriRules.collectionKindForMimeType(mimeType)
        val collections = when (kind) {
            MediaStoreCollectionKind.IMAGES -> listOf(MediaStore.Images.Media.EXTERNAL_CONTENT_URI)
            MediaStoreCollectionKind.VIDEOS -> listOf(MediaStore.Video.Media.EXTERNAL_CONTENT_URI)
            MediaStoreCollectionKind.OTHER -> listOf(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
            )
        }
        return collections.map { ContentUris.withAppendedId(it, id) }
    }
}
