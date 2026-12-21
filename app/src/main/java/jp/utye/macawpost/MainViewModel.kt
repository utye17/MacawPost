package jp.utye.macawpost

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import jp.utye.macawpost.data.CredentialStore
import jp.utye.macawpost.data.SharedEntry
import jp.utye.macawpost.data.SmbError
import jp.utye.macawpost.data.SmbRepository
import jp.utye.macawpost.data.StoredCredentials
import jp.utye.macawpost.data.classifyError
import jp.utye.macawpost.data.isTextFile
import jp.utye.macawpost.upload.UploadManager
import jp.utye.macawpost.upload.UploadDestination
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

sealed interface AppState {
    data object Loading : AppState
    data class Login(
        val username: String = "",
        val errorMessage: String? = null,
        val isLoading: Boolean = false,
    ) : AppState

    data class Listing(
        val entries: List<SharedEntry>,
        val currentPath: String = "",
        val errorMessage: String? = null,
        val isLoading: Boolean = false,
        val notice: String? = null,
    ) : AppState

    data class TextView(
        val name: String,
        val path: String,
        val previousListing: Listing,
        val isLoading: Boolean = true,
        val content: String? = null,
        val truncated: Boolean = false,
        val errorMessage: String? = null,
        val copied: Boolean = false,
    ) : AppState
}

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val credentialStore = CredentialStore(application)
    private val repository = SmbRepository()
    private val uploadManager = UploadManager.getInstance(application)
    val uploadState = uploadManager.state
    val completedUploadEvents = uploadManager.completedEvents
    private val mutableState = MutableStateFlow<AppState>(AppState.Loading)
    val state = mutableState.asStateFlow()

    init {
        viewModelScope.launch {
            val savedCredentials = try {
                credentialStore.load()
            } catch (_: Exception) {
                mutableState.value = AppState.Login(errorMessage = "保存した情報を読み込めませんでした。もう一度入力してください。")
                return@launch
            }
            if (savedCredentials == null) {
                mutableState.value = AppState.Login()
            } else {
                connect(savedCredentials, isSavedCredentials = true)
            }
        }
    }

    fun login(username: String, password: String) {
        mutableState.value = AppState.Login(username = username, isLoading = true)
        connect(StoredCredentials(username, password), isSavedCredentials = false)
    }

    fun retryListing() {
        val previousState = mutableState.value as? AppState.Listing ?: return
        val loadingState = previousState.copy(isLoading = true, errorMessage = null, notice = null)
        mutableState.value = loadingState
        viewModelScope.launch {
            try {
                val credentials = credentialStore.load()
                if (credentials == null) {
                    if (mutableState.value == loadingState) mutableState.value = AppState.Login()
                    return@launch
                }
                val entries = repository.listEntries(
                    credentials.username,
                    credentials.password,
                    previousState.currentPath,
                )
                if (mutableState.value == loadingState) {
                    mutableState.value = loadingState.copy(entries = entries, isLoading = false)
                }
            } catch (error: Exception) {
                if (mutableState.value == loadingState) {
                    mutableState.value = loadingState.copy(
                        isLoading = false,
                        errorMessage = error.messageForUser(),
                    )
                }
            }
        }
    }

    fun openEntry(entry: SharedEntry) {
        val listing = mutableState.value as? AppState.Listing ?: return
        val path = listOf(listing.currentPath, entry.name).filter(String::isNotEmpty).joinToString("/")
        if (entry.isDirectory) {
            loadListing(path)
        } else if (isTextFile(entry.name)) {
            openTextFile(entry.name, path, listing)
        } else {
            mutableState.value = listing.copy(notice = "このファイルはアプリで開けません")
        }
    }

    fun goBack() {
        when (val current = mutableState.value) {
            is AppState.TextView -> mutableState.value = current.previousListing
            is AppState.Listing -> {
                if (current.currentPath.isNotEmpty()) {
                    loadListing(current.currentPath.substringBeforeLast('/', ""))
                }
            }
            else -> Unit
        }
    }

    fun markTextCopied() {
        val current = mutableState.value as? AppState.TextView ?: return
        mutableState.value = current.copy(copied = true)
    }

    fun enqueueUploads(
        uris: List<Uri>,
        destination: UploadDestination = UploadDestination.FamilyFolder,
    ) {
        viewModelScope.launch {
            uploadManager.enqueue(uris, destination)
        }
    }

    fun retryUpload(itemId: String) {
        uploadManager.retry(itemId)
    }

    fun setWifiOnly(enabled: Boolean) {
        uploadManager.setWifiOnly(enabled)
    }

    private fun connect(credentials: StoredCredentials, isSavedCredentials: Boolean) {
        viewModelScope.launch {
            try {
                val entries = repository.listRoot(credentials.username, credentials.password)
                credentialStore.save(credentials.username, credentials.password)
                mutableState.value = AppState.Listing(entries)
            } catch (error: Exception) {
                val category = classifyError(error)
                if (isSavedCredentials && category == SmbError.AuthenticationFailure) {
                    credentialStore.clear()
                }
                mutableState.value = AppState.Login(
                    username = credentials.username,
                    errorMessage = category.messageForUser(),
                )
            }
        }
    }

    private fun loadListing(path: String) {
        val previousState = mutableState.value as? AppState.Listing ?: return
        val loadingState = previousState.copy(
            currentPath = path,
            isLoading = true,
            errorMessage = null,
            notice = null,
        )
        mutableState.value = loadingState
        viewModelScope.launch {
            try {
                val credentials = credentialStore.load()
                if (credentials == null) {
                    mutableState.value = AppState.Login()
                    return@launch
                }
                val entries = repository.listEntries(credentials.username, credentials.password, path)
                if (mutableState.value == loadingState) {
                    mutableState.value = loadingState.copy(entries = entries, isLoading = false)
                }
            } catch (error: Exception) {
                if (mutableState.value == loadingState) {
                    mutableState.value = loadingState.copy(
                        isLoading = false,
                        errorMessage = error.messageForUser(),
                    )
                }
            }
        }
    }

    private fun openTextFile(name: String, path: String, listing: AppState.Listing) {
        mutableState.value = AppState.TextView(
            name = name,
            path = path,
            previousListing = listing.copy(notice = null),
        )
        viewModelScope.launch {
            try {
                val credentials = credentialStore.load()
                if (credentials == null) {
                    mutableState.value = AppState.Login()
                    return@launch
                }
                val result = repository.readTextFile(credentials.username, credentials.password, path)
                val current = mutableState.value as? AppState.TextView
                if (current?.path == path) {
                    mutableState.value = current.copy(
                        isLoading = false,
                        content = result.text,
                        truncated = result.truncated,
                    )
                }
            } catch (error: Exception) {
                val current = mutableState.value as? AppState.TextView
                if (current?.path == path) {
                    mutableState.value = current.copy(
                        isLoading = false,
                        errorMessage = error.messageForUser(),
                    )
                }
            }
        }
    }

    private fun Exception.messageForUser(): String = classifyError(this).messageForUser()

    private fun SmbError.messageForUser(): String = when (this) {
        SmbError.AuthenticationFailure -> "ユーザー名かパスワードが違うみたいです。入力した内容を確認してください。"
        SmbError.Unreachable -> "サーバーに届きません。家のWi-Fiに接続されているか確認してください。"
        SmbError.ShareNotFound -> "共有が見つかりません。"
        SmbError.Other -> "エラーが発生しました。時間をおいて再試行してください。"
    }
}
