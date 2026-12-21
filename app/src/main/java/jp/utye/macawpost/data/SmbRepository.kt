package jp.utye.macawpost.data

import com.hierynomus.mserref.NtStatus
import com.hierynomus.msfscc.FileAttributes
import com.hierynomus.smbj.SMBClient
import com.hierynomus.smbj.auth.AuthenticationContext
import com.hierynomus.mssmb2.SMBApiException
import com.hierynomus.smbj.share.DiskShare
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class SharedEntry(
    val name: String,
    val isDirectory: Boolean,
    val sizeBytes: Long,
)

sealed interface SmbError {
    data object AuthenticationFailure : SmbError
    data object Unreachable : SmbError
    data object ShareNotFound : SmbError
    data object Other : SmbError
}

fun classifyNtStatus(status: NtStatus): SmbError? =
    when (status) {
        NtStatus.STATUS_LOGON_FAILURE,
        NtStatus.STATUS_ACCESS_DENIED,
        -> SmbError.AuthenticationFailure
        NtStatus.STATUS_BAD_NETWORK_NAME -> SmbError.ShareNotFound
        else -> null
    }

fun classifyError(error: Throwable): SmbError {
    var cause: Throwable? = error
    while (cause != null) {
        when (cause) {
            is SMBApiException -> classifyNtStatus(cause.status)?.let { return it }
            is UnknownHostException,
            is ConnectException,
            is SocketTimeoutException,
            is IOException,
            -> return SmbError.Unreachable
        }
        cause = cause.cause?.takeUnless { it === cause }
    }
    return SmbError.Other
}

class SmbRepository {
    suspend fun listRoot(username: String, password: String): List<SharedEntry> =
        withContext(Dispatchers.IO) {
            SMBClient().use { client ->
                client.connect(ServerConfig.HOST).use { connection ->
                    val authentication = AuthenticationContext(username, password.toCharArray(), null)
                    connection.authenticate(authentication).use { session ->
                        (session.connectShare(ServerConfig.SHARE_NAME) as DiskShare).use { share ->
                            share.list("").mapNotNull { item ->
                                val name = item.fileName
                                if (name == "." || name == "..") {
                                    null
                                } else {
                                    val isDirectory =
                                        item.fileAttributes and
                                            FileAttributes.FILE_ATTRIBUTE_DIRECTORY.value != 0L
                                    SharedEntry(
                                        name = name,
                                        isDirectory = isDirectory,
                                        sizeBytes = if (isDirectory) 0L else item.endOfFile,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
}
