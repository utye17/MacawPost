package jp.utye.macawpost.upload

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.ContextCompat
import jp.utye.macawpost.data.CredentialStore
import jp.utye.macawpost.data.FileNameConflictException
import jp.utye.macawpost.data.SmbError
import jp.utye.macawpost.data.SmbRepository
import jp.utye.macawpost.data.UploadHistoryRecord
import jp.utye.macawpost.data.UploadHistoryStore
import jp.utye.macawpost.data.UploadResult
import jp.utye.macawpost.data.UploadSettingsStore
import jp.utye.macawpost.data.ServerConfig
import jp.utye.macawpost.data.buildDirectUploadPath
import jp.utye.macawpost.data.buildUploadPath
import jp.utye.macawpost.data.classifyError
import jp.utye.macawpost.data.calculateOverallProgress
import jp.utye.macawpost.upload.folderDestinationFailureMessage
import jp.utye.macawpost.history.DeviceMediaHelper
import java.io.IOException
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class UploadStatus {
    WAITING,
    UPLOADING,
    COMPLETED,
    FAILED,
    WIFI_WAITING,
    ALREADY_EXISTS,
}

sealed interface UploadDestination {
    data object FamilyFolder : UploadDestination
    data class Folder(val path: String) : UploadDestination
}

data class UploadItem(
    val id: String,
    val uri: Uri,
    val displayName: String,
    val sizeBytes: Long?,
    val status: UploadStatus = UploadStatus.WAITING,
    val bytesSent: Long = 0L,
    val errorMessage: String? = null,
    val destination: UploadDestination = UploadDestination.FamilyFolder,
)

data class UploadState(
    val items: List<UploadItem> = emptyList(),
    val wifiOnly: Boolean = true,
    val totalBytes: Long = 0L,
    val sentBytes: Long = 0L,
    val progress: Float = 0f,
) {
    val completedCount: Int
        get() = items.count { it.status == UploadStatus.COMPLETED || it.status == UploadStatus.ALREADY_EXISTS }

    val failedCount: Int
        get() = items.count { it.status == UploadStatus.FAILED }

    val isProcessing: Boolean
        get() = items.any { it.status == UploadStatus.WAITING || it.status == UploadStatus.UPLOADING }
}

data class CompletedUpload(
    val displayName: String,
    val alreadyExists: Boolean,
)

class UploadManager private constructor(context: Context) {
    private val appContext = context.applicationContext
    private val credentialStore = CredentialStore(appContext)
    private val settingsStore = UploadSettingsStore(appContext)
    private val historyStore = UploadHistoryStore(appContext)
    private val repository = SmbRepository()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val processingLock = Any()
    private var processingJob: Job? = null
    private val mutableState = MutableStateFlow(UploadState(wifiOnly = settingsStore.wifiOnly))
    val state = mutableState.asStateFlow()
    private val mutableCompletedEvents = MutableSharedFlow<CompletedUpload>(
        replay = 0,
        extraBufferCapacity = 64,
    )
    val completedEvents = mutableCompletedEvents.asSharedFlow()

    suspend fun enqueue(
        uris: List<Uri>,
        destination: UploadDestination = UploadDestination.FamilyFolder,
    ) {
        val newItems = withContext(Dispatchers.IO) { uris.map { readItemMetadata(it, destination) } }
        mutableState.update { current -> current.recalculate(current.items + newItems) }
        if (newItems.isNotEmpty()) {
            startServiceForUploads()
        }
    }

    fun setWifiOnly(enabled: Boolean) {
        settingsStore.wifiOnly = enabled
        mutableState.update { it.copy(wifiOnly = enabled) }
    }

    fun retry(itemId: String) {
        var found = false
        mutableState.update { current ->
            val items = current.items.map { item ->
                if (item.id == itemId && (item.status == UploadStatus.FAILED || item.status == UploadStatus.WIFI_WAITING)) {
                    found = true
                    item.copy(status = UploadStatus.WAITING, bytesSent = 0L, errorMessage = null)
                } else {
                    item
                }
            }
            current.recalculate(items)
        }
        if (found) {
            startServiceForUploads()
        }
    }

    fun startProcessing(): Job = synchronized(processingLock) {
        processingJob?.takeIf(Job::isActive) ?: scope.launch {
            processQueue()
        }.also { processingJob = it }
    }

    private suspend fun processQueue() {
        while (true) {
            val item = mutableState.value.items.firstOrNull { it.status == UploadStatus.WAITING } ?: return
            if (mutableState.value.wifiOnly && !isWifiConnected()) {
                updateItem(item.id) { it.copy(status = UploadStatus.WIFI_WAITING, bytesSent = 0L) }
                continue
            }

            updateItem(item.id) { it.copy(status = UploadStatus.UPLOADING, bytesSent = 0L) }
            try {
                val credentials = credentialStore.load()
                    ?: throw IOException("ログインし直してから送信してください。")
                val dateFolder = LocalDate.now().format(DateTimeFormatter.ISO_LOCAL_DATE)
                val safeName = item.displayName
                    .replace('/', '_')
                    .replace('\\', '_')
                    .ifBlank { "upload-${item.id}" }
                val (remotePath, parentFoldersToCreate) = when (val destination = item.destination) {
                    UploadDestination.FamilyFolder -> {
                        buildUploadPath(dateFolder, safeName) to listOf(
                            ServerConfig.UPLOAD_FOLDER_NAME,
                            "${ServerConfig.UPLOAD_FOLDER_NAME}/$dateFolder",
                        )
                    }
                    is UploadDestination.Folder ->
                        buildDirectUploadPath(destination.path, safeName) to emptyList()
                }
                val result = repository.uploadFile(
                    username = credentials.username,
                    password = credentials.password,
                    contentResolver = appContext.contentResolver,
                    uri = item.uri,
                    remotePath = remotePath,
                    parentFoldersToCreate = parentFoldersToCreate,
                    expectedSize = item.sizeBytes,
                    onProgress = { sent -> updateItem(item.id) { it.copy(bytesSent = sent) } },
                )
                val uploadedSize = when (result) {
                    is UploadResult.Uploaded -> result.bytes
                    is UploadResult.SameSizeFileAlreadyExists -> result.bytes
                }
                val historyRecord = UploadHistoryRecord(
                    sourceUri = item.uri.toString(),
                    displayName = item.displayName,
                    sizeBytes = uploadedSize,
                    remotePath = remotePath,
                    sentAtEpochMillis = System.currentTimeMillis(),
                )
                historyStore.record(
                    historyRecord.copy(
                        mediaStoreUri = DeviceMediaHelper.resolveMediaStoreUri(appContext, historyRecord)?.toString(),
                    ),
                )
                updateItem(item.id) {
                    it.copy(
                        sizeBytes = uploadedSize,
                        bytesSent = uploadedSize,
                        status = if (result is UploadResult.SameSizeFileAlreadyExists) {
                            UploadStatus.ALREADY_EXISTS
                        } else {
                            UploadStatus.COMPLETED
                        },
                        errorMessage = null,
                    )
                }
                mutableCompletedEvents.tryEmit(
                    CompletedUpload(
                        displayName = item.displayName,
                        alreadyExists = result is UploadResult.SameSizeFileAlreadyExists,
                    ),
                )
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                updateItem(item.id) {
                    it.copy(
                        status = UploadStatus.FAILED,
                        bytesSent = 0L,
                        errorMessage = error.messageForUpload(item.destination),
                    )
                }
            }
        }
    }

    private fun readItemMetadata(uri: Uri, destination: UploadDestination): UploadItem {
        return try {
            var displayName = uri.lastPathSegment?.substringAfterLast('/')?.takeIf(String::isNotBlank)
            var sizeBytes: Long? = null
            appContext.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                null,
                null,
                null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (nameIndex >= 0) displayName = cursor.getString(nameIndex) ?: displayName
                    val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) {
                        sizeBytes = cursor.getLong(sizeIndex).takeIf { it >= 0L }
                    }
                }
            }
            UploadItem(
                id = UUID.randomUUID().toString(),
                uri = uri,
                displayName = displayName?.takeIf(String::isNotBlank) ?: "ファイル",
                sizeBytes = sizeBytes,
                destination = destination,
            )
        } catch (_: Exception) {
            UploadItem(
                id = UUID.randomUUID().toString(),
                uri = uri,
                displayName = uri.lastPathSegment?.substringAfterLast('/')?.ifBlank { null } ?: "ファイル",
                sizeBytes = null,
                status = UploadStatus.FAILED,
                errorMessage = "ファイル情報を読み込めませんでした。",
                destination = destination,
            )
        }
    }

    private fun isWifiConnected(): Boolean {
        val connectivityManager = appContext.getSystemService(ConnectivityManager::class.java)
        val network = connectivityManager.activeNetwork ?: return false
        val capabilities = connectivityManager.getNetworkCapabilities(network) ?: return false
        return capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
    }

    private fun startServiceForUploads() {
        try {
            ContextCompat.startForegroundService(appContext, UploadService.createIntent(appContext))
        } catch (error: Exception) {
            mutableState.update { current ->
                current.recalculate(
                    current.items.map { item ->
                        if (item.status == UploadStatus.WAITING) {
                            item.copy(
                                status = UploadStatus.FAILED,
                                errorMessage = error.message ?: "バックグラウンド送信を開始できませんでした。",
                            )
                        } else {
                            item
                        }
                    },
                )
            }
        }
    }

    private fun updateItem(id: String, transform: (UploadItem) -> UploadItem) {
        mutableState.update { current ->
            current.recalculate(current.items.map { item -> if (item.id == id) transform(item) else item })
        }
    }

    private fun UploadState.recalculate(updatedItems: List<UploadItem>): UploadState {
        val total = updatedItems.sumOf { it.sizeBytes ?: 0L }
        val sent = updatedItems.sumOf { item ->
            when (item.status) {
                UploadStatus.COMPLETED, UploadStatus.ALREADY_EXISTS -> item.sizeBytes ?: item.bytesSent
                UploadStatus.UPLOADING -> item.bytesSent
                else -> 0L
            }
        }
        val allFinished = updatedItems.isNotEmpty() && updatedItems.all {
            it.status == UploadStatus.COMPLETED ||
                it.status == UploadStatus.ALREADY_EXISTS ||
                it.status == UploadStatus.FAILED ||
                it.status == UploadStatus.WIFI_WAITING
        }
        return copy(
            items = updatedItems,
            totalBytes = total,
            sentBytes = sent,
            progress = if (allFinished && total == 0L) 1f else calculateOverallProgress(sent, total),
        )
    }

    private fun Exception.messageForUpload(destination: UploadDestination): String = when {
        this is FileNameConflictException -> message ?: "同名の別のファイルがあります。"
        destination is UploadDestination.Folder ->
            folderDestinationFailureMessage(classifyError(this))
                ?: message?.takeIf(String::isNotBlank)
                ?: "送信に失敗しました。接続を確認して再試行してください。"
        else -> message?.takeIf(String::isNotBlank)
            ?: "送信に失敗しました。接続を確認して再試行してください。"
    }

    companion object {
        @Volatile
        private var instance: UploadManager? = null

        fun getInstance(context: Context): UploadManager =
            instance ?: synchronized(this) {
                instance ?: UploadManager(context).also { instance = it }
            }
    }
}
