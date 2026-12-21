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
import jp.utye.macawpost.upload.UploadManager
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
        val errorMessage: String? = null,
        val isLoading: Boolean = false,
    ) : AppState
}

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val credentialStore = CredentialStore(application)
    private val repository = SmbRepository()
    private val uploadManager = UploadManager.getInstance(application)
    val uploadState = uploadManager.state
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
        mutableState.value = previousState.copy(isLoading = true, errorMessage = null)
        viewModelScope.launch {
            try {
                val credentials = credentialStore.load()
                if (credentials == null) {
                    mutableState.value = AppState.Login()
                    return@launch
                }
                mutableState.value = AppState.Listing(repository.listRoot(credentials.username, credentials.password))
            } catch (error: Exception) {
                mutableState.value = previousState.copy(errorMessage = error.messageForUser())
            }
        }
    }

    fun enqueueUploads(uris: List<Uri>) {
        viewModelScope.launch {
            uploadManager.enqueue(uris)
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

    private fun Exception.messageForUser(): String = classifyError(this).messageForUser()

    private fun SmbError.messageForUser(): String = when (this) {
        SmbError.AuthenticationFailure -> "ユーザー名かパスワードが違うみたいです。入力した内容を確認してください。"
        SmbError.Unreachable -> "サーバーに届きません。家のWi-Fiに接続されているか確認してください。"
        SmbError.ShareNotFound -> "共有が見つかりません。"
        SmbError.Other -> "エラーが発生しました。時間をおいて再試行してください。"
    }
}
