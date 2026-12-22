package jp.utye.macawpost

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.core.content.ContextCompat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.clickable
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.Image
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import jp.utye.macawpost.R
import jp.utye.macawpost.data.SharedEntry
import jp.utye.macawpost.data.calculateOverallProgress
import jp.utye.macawpost.history.DeleteRequestPreparation
import jp.utye.macawpost.history.DeviceMediaHelper
import jp.utye.macawpost.history.SentHistoryEntry
import jp.utye.macawpost.history.SentHistoryScreen
import jp.utye.macawpost.upload.UploadItem
import jp.utye.macawpost.upload.UploadDestination
import jp.utye.macawpost.upload.UploadState
import jp.utye.macawpost.upload.UploadStatus
import jp.utye.macawpost.upload.isShownInUploadStatusArea
import jp.utye.macawpost.upload.uploadCompletionToastText
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val viewModel: MainViewModel by viewModels()
    private var pendingUploadUris: List<Uri> = emptyList()
    private var pendingUploadDestination: UploadDestination = UploadDestination.FamilyFolder
    private var pickerUploadDestination: UploadDestination = UploadDestination.FamilyFolder

    private val systemDeleteLauncher = registerForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult(),
    ) { result ->
        viewModel.finishSystemDelete(cancelled = result.resultCode != Activity.RESULT_OK)
    }

    private val notificationPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) {
        viewModel.enqueueUploads(pendingUploadUris, pendingUploadDestination)
        pendingUploadUris = emptyList()
        pendingUploadDestination = UploadDestination.FamilyFolder
    }

    private val photoPicker = registerForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(),
    ) { uris ->
        if (uris.isEmpty()) return@registerForActivityResult
        val hasNonPersistableUri = uris.any { uri ->
            try {
                contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                false
            } catch (_: SecurityException) {
                true
            }
        }
        if (hasNonPersistableUri) {
            Toast.makeText(
                this,
                "一部の写真・動画のアクセス権を保存できませんでした。送信中はアプリを終了しないでください。",
                Toast.LENGTH_LONG,
            ).show()
        }
        if (
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            pendingUploadUris = uris
            pendingUploadDestination = pickerUploadDestination
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            viewModel.enqueueUploads(uris, pickerUploadDestination)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    val state by viewModel.state.collectAsStateWithLifecycle()
                    val uploadState by viewModel.uploadState.collectAsStateWithLifecycle()
                    val lifecycleOwner = LocalLifecycleOwner.current
                    val context = LocalContext.current
                    val coroutineScope = rememberCoroutineScope()
                    LaunchedEffect(viewModel, lifecycleOwner) {
                        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                            viewModel.completedUploadEvents.collect { event ->
                                Toast.makeText(
                                    context,
                                    uploadCompletionToastText(event.displayName, event.alreadyExists),
                                    Toast.LENGTH_SHORT,
                                ).show()
                            }
                        }
                    }
                    BackHandler(
                        enabled = state is AppState.TextView ||
                            state is AppState.SentHistory ||
                            (state as? AppState.Listing)?.currentPath?.isNotEmpty() == true,
                    ) {
                        viewModel.goBack()
                    }
                    when (val currentState = state) {
                        AppState.Loading -> LoadingScreen()
                        is AppState.Login -> LoginScreen(
                            state = currentState,
                            onLogin = viewModel::login,
                        )
                        is AppState.Listing -> ListingScreen(
                            state = currentState,
                            uploadState = uploadState,
                            onPickMedia = { destination ->
                                pickerUploadDestination = destination
                                photoPicker.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo),
                                )
                            },
                            onOpenSentHistory = viewModel::openSentHistory,
                            onRetryUpload = viewModel::retryUpload,
                            onWifiOnlyChange = viewModel::setWifiOnly,
                            onRetry = viewModel::retryListing,
                            onEntryClick = viewModel::openEntry,
                            onNavigateUp = viewModel::goBack,
                        )
                        is AppState.TextView -> TextViewScreen(
                            state = currentState,
                            onBack = viewModel::goBack,
                            onCopy = viewModel::markTextCopied,
                        )
                        is AppState.SentHistory -> SentHistoryScreen(
                            state = currentState,
                            onBack = viewModel::goBack,
                            onToggleSelect = viewModel::toggleHistorySelection,
                            onDeleteSingle = viewModel::requestSingleDelete,
                            onDeleteSelected = viewModel::requestSelectedDelete,
                            onConfirmDelete = { targets ->
                                coroutineScope.launch {
                                    when (val preparation = DeviceMediaHelper.prepareDeleteRequest(this@MainActivity, targets)) {
                                        is DeleteRequestPreparation.Ready -> {
                                            viewModel.beginSystemDelete(
                                                requestedEntries = preparation.requestedEntries,
                                                unresolvableEntries = preparation.unresolvableEntries,
                                            )
                                            try {
                                                systemDeleteLauncher.launch(preparation.intentSenderRequest)
                                            } catch (_: Exception) {
                                                viewModel.clearPendingSystemDelete()
                                                viewModel.showSentHistoryMessage(
                                                    "システム削除確認を開けませんでした。写真アプリから削除してください。",
                                                )
                                            }
                                        }
                                        is DeleteRequestPreparation.Unavailable -> {
                                            viewModel.showSentHistoryMessage(preparation.message)
                                        }
                                    }
                                }
                            },
                            onCancelDelete = viewModel::cancelDeleteConfirmation,
                            formatFileSize = { it.asFileSize() },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LoadingScreen() {
    Column(
        modifier = Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        CircularProgressIndicator()
        Spacer(modifier = Modifier.height(16.dp))
        Text("接続しています")
    }
}

@Composable
private fun LoginScreen(
    state: AppState.Login,
    onLogin: (String, String) -> Unit,
) {
    var username by remember(state.username) { mutableStateOf(state.username) }
    var password by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Image(
            painter = painterResource(R.drawable.macaw_header),
            contentDescription = null,
            modifier = Modifier
                .size(120.dp)
                .align(Alignment.CenterHorizontally),
        )
        Spacer(modifier = Modifier.height(16.dp))
        Text("MacawPost", style = MaterialTheme.typography.headlineMedium)
        Spacer(modifier = Modifier.height(24.dp))
        OutlinedTextField(
            value = username,
            onValueChange = { username = it },
            label = { Text("ユーザー名") },
            singleLine = true,
            enabled = !state.isLoading,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(modifier = Modifier.height(12.dp))
        OutlinedTextField(
            value = password,
            onValueChange = { password = it },
            label = { Text("パスワード") },
            singleLine = true,
            enabled = !state.isLoading,
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth(),
        )
        state.errorMessage?.let {
            Spacer(modifier = Modifier.height(12.dp))
            Text(it, color = MaterialTheme.colorScheme.error)
        }
        Spacer(modifier = Modifier.height(20.dp))
        Button(
            onClick = { onLogin(username.trim(), password) },
            enabled = username.isNotBlank() && password.isNotEmpty() && !state.isLoading,
            modifier = Modifier.fillMaxWidth(),
        ) {
            if (state.isLoading) {
                CircularProgressIndicator()
            } else {
                Text("つなぐ")
            }
        }
    }
}

@Composable
private fun ListingScreen(
    state: AppState.Listing,
    uploadState: UploadState,
    onPickMedia: (UploadDestination) -> Unit,
    onOpenSentHistory: () -> Unit,
    onRetryUpload: (String) -> Unit,
    onWifiOnlyChange: (Boolean) -> Unit,
    onRetry: () -> Unit,
    onEntryClick: (SharedEntry) -> Unit,
    onNavigateUp: () -> Unit,
) {
    val shownUploadItems = uploadState.items.filter { isShownInUploadStatusArea(it.status) }
    LazyColumn(modifier = Modifier.fillMaxSize()) {
        item(key = "folder_header") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    state.currentPath.substringAfterLast('/').ifEmpty { "ホーム" },
                    style = MaterialTheme.typography.titleLarge,
                )
                if (state.currentPath.isNotEmpty()) {
                    Button(onClick = onNavigateUp) {
                        Text("← 上へ")
                    }
                }
            }
        }
        item(key = "upload_controls") {
            Button(
                onClick = { onPickMedia(UploadDestination.FamilyFolder) },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
            ) {
                Text("写真・動画を送る")
            }
            OutlinedButton(
                onClick = onOpenSentHistory,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
            ) {
                Text("送信済み")
            }
            if (state.currentPath.isNotEmpty()) {
                OutlinedButton(
                    onClick = { onPickMedia(UploadDestination.Folder(state.currentPath)) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                ) {
                    Text("このフォルダに送る")
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Wi-Fi の時だけ送る")
                Switch(checked = uploadState.wifiOnly, onCheckedChange = onWifiOnlyChange)
            }
        }
        if (shownUploadItems.isNotEmpty()) {
            item(key = "upload_progress") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        "送信状況 ${uploadState.sentBytes.asFileSize()} / ${uploadState.totalBytes.asFileSize()}",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    androidx.compose.material3.LinearProgressIndicator(
                        progress = { uploadState.progress },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            items(shownUploadItems, key = { "upload:${it.id}" }) { item ->
                UploadItemRow(item, onRetryUpload)
            }
        }
        when {
            state.isLoading -> item(key = "listing_loading") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    CircularProgressIndicator()
                    Spacer(modifier = Modifier.height(12.dp))
                    Text("読み込んでいます")
                }
            }
            state.errorMessage != null -> item(key = "listing_error") {
                Column(
                    modifier = Modifier.padding(24.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(state.errorMessage, color = MaterialTheme.colorScheme.error)
                    Button(onClick = onRetry) {
                        Text("再試行")
                    }
                }
            }
            else -> {
                state.notice?.let { notice ->
                    item(key = "listing_notice") {
                        Text(
                            notice,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                items(state.entries, key = { "entry:${it.name}" }) { entry ->
                    EntryRow(entry, onClick = { onEntryClick(entry) })
                }
            }
        }
    }
}

@Composable
private fun UploadItemRow(item: UploadItem, onRetry: (String) -> Unit) {
    val statusText = when (item.status) {
        UploadStatus.WAITING -> "待機中"
        UploadStatus.UPLOADING -> {
            val percent = if (item.sizeBytes != null && item.sizeBytes > 0L) {
                (calculateOverallProgress(item.bytesSent, item.sizeBytes) * 100).toInt()
            } else {
                0
            }
            "送信中 $percent%"
        }
        UploadStatus.COMPLETED -> "完了"
        UploadStatus.FAILED -> item.errorMessage ?: "失敗しました"
        UploadStatus.WIFI_WAITING -> "Wi-Fi待ち"
        UploadStatus.ALREADY_EXISTS -> "送信済み（同じファイルあり）"
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(item.displayName, style = MaterialTheme.typography.bodyLarge)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                statusText,
                color = if (item.status == UploadStatus.FAILED) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                modifier = Modifier.weight(1f),
            )
            if (item.status == UploadStatus.FAILED || item.status == UploadStatus.WIFI_WAITING) {
                Button(onClick = { onRetry(item.id) }) {
                    Text("送り直し")
                }
            }
        }
    }
}

@Composable
private fun EntryRow(entry: SharedEntry, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        androidx.compose.material3.Icon(
            imageVector = if (entry.isDirectory) {
                Icons.Default.Folder
            } else {
                Icons.AutoMirrored.Filled.InsertDriveFile
            },
            contentDescription = null,
        )
        Text(
            text = entry.name,
            modifier = Modifier
                .weight(1f)
                .padding(start = 16.dp),
        )
        if (!entry.isDirectory) {
            Text(entry.sizeBytes.asFileSize())
        }
    }
}

@Composable
private fun TextViewScreen(
    state: AppState.TextView,
    onBack: () -> Unit,
    onCopy: () -> Unit,
) {
    val clipboard = LocalClipboardManager.current
    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Button(onClick = onBack) {
                Text("← 戻る")
            }
            Text(
                state.name,
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 12.dp),
                style = MaterialTheme.typography.titleMedium,
            )
        }
        Button(
            onClick = {
                state.content?.let { clipboard.setText(AnnotatedString(it)) }
                onCopy()
            },
            enabled = state.content != null,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        ) {
            Text("全部コピー")
        }
        if (state.copied) {
            Text(
                "コピーしました",
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                color = MaterialTheme.colorScheme.primary,
            )
        }
        when {
            state.isLoading -> CircularProgressIndicator(modifier = Modifier.padding(24.dp))
            state.errorMessage != null -> Text(
                state.errorMessage,
                modifier = Modifier.padding(24.dp),
                color = MaterialTheme.colorScheme.error,
            )
            state.content != null -> SelectionContainer {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                ) {
                    Text(state.content)
                    if (state.truncated) {
                        Spacer(modifier = Modifier.height(16.dp))
                        Text("ファイルが大きいため、先頭だけを表示しています（以下省略）")
                    }
                }
            }
        }
    }
}

private fun Long.asFileSize(): String {
    if (this < 1024) return "$this B"
    val units = listOf("KB", "MB", "GB", "TB")
    var size = toDouble()
    var unitIndex = -1
    do {
        size /= 1024
        unitIndex++
    } while (size >= 1024 && unitIndex < units.lastIndex)
    return "%.1f %s".format(size, units[unitIndex])
}
