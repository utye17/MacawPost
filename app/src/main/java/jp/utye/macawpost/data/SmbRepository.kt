package jp.utye.macawpost.data

import android.content.ContentResolver
import android.net.Uri
import com.hierynomus.mserref.NtStatus
import com.hierynomus.msdtyp.AccessMask
import com.hierynomus.msfscc.FileAttributes
import com.hierynomus.mssmb2.SMB2CreateDisposition
import com.hierynomus.mssmb2.SMB2CreateOptions
import com.hierynomus.mssmb2.SMB2ShareAccess
import com.hierynomus.mssmb2.SMBApiException
import com.hierynomus.smbj.SMBClient
import com.hierynomus.smbj.auth.AuthenticationContext
import com.hierynomus.smbj.share.DiskShare
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.EnumSet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class SharedEntry(
    val name: String,
    val isDirectory: Boolean,
    val sizeBytes: Long,
)

data class TextFileContent(
    val text: String,
    val truncated: Boolean,
)

sealed interface UploadResult {
    data class Uploaded(val bytes: Long) : UploadResult
    data class SameSizeFileAlreadyExists(val bytes: Long) : UploadResult
}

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
        listEntries(username, password, "")

    suspend fun listEntries(
        username: String,
        password: String,
        path: String,
    ): List<SharedEntry> =
        withContext(Dispatchers.IO) {
            SMBClient().use { client ->
                client.connect(ServerConfig.HOST).use { connection ->
                    val authentication = AuthenticationContext(username, password.toCharArray(), null)
                    connection.authenticate(authentication).use { session ->
                        (session.connectShare(ServerConfig.SHARE_NAME) as DiskShare).use { share ->
                            share.list(path.trim('/')).mapNotNull { item ->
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

    suspend fun readTextFile(
        username: String,
        password: String,
        path: String,
        maxBytes: Int = 1_048_576,
    ): TextFileContent = withContext(Dispatchers.IO) {
        require(maxBytes in 0 until Int.MAX_VALUE) { "maxBytes must be between 0 and Int.MAX_VALUE - 1" }
        SMBClient().use { client ->
            client.connect(ServerConfig.HOST).use { connection ->
                val authentication = AuthenticationContext(username, password.toCharArray(), null)
                connection.authenticate(authentication).use { session ->
                    (session.connectShare(ServerConfig.SHARE_NAME) as DiskShare).use { share ->
                        share.openFile(
                            path.trim('/'),
                            EnumSet.of(AccessMask.GENERIC_READ),
                            EnumSet.of(FileAttributes.FILE_ATTRIBUTE_NORMAL),
                            EnumSet.of(
                                SMB2ShareAccess.FILE_SHARE_READ,
                                SMB2ShareAccess.FILE_SHARE_WRITE,
                                SMB2ShareAccess.FILE_SHARE_DELETE,
                            ),
                            SMB2CreateDisposition.FILE_OPEN,
                            EnumSet.of(SMB2CreateOptions.FILE_NON_DIRECTORY_FILE),
                        ).use { file ->
                            val bytes = file.getInputStream().use { input ->
                                val output = java.io.ByteArrayOutputStream()
                                val buffer = ByteArray(minOf(8192, maxBytes + 1))
                                var remaining = maxBytes + 1
                                while (remaining > 0) {
                                    val count = input.read(buffer, 0, minOf(buffer.size, remaining))
                                    if (count < 0) break
                                    if (count == 0) {
                                        val nextByte = input.read()
                                        if (nextByte < 0) break
                                        output.write(nextByte)
                                        remaining--
                                    } else {
                                        output.write(buffer, 0, count)
                                        remaining -= count
                                    }
                                }
                                output.toByteArray()
                            }
                            TextFileContent(
                                text = String(bytes, 0, minOf(bytes.size, maxBytes), Charsets.UTF_8),
                                truncated = bytes.size > maxBytes,
                            )
                        }
                    }
                }
            }
        }
    }

    suspend fun uploadFile(
        username: String,
        password: String,
        contentResolver: ContentResolver,
        uri: Uri,
        dateFolder: String,
        fileName: String,
        expectedSize: Long?,
        onProgress: (Long) -> Unit,
    ): UploadResult = withContext(Dispatchers.IO) {
        val remotePath = buildUploadPath(dateFolder, fileName)
        SMBClient().use { client ->
            client.connect(ServerConfig.HOST).use { connection ->
                val authentication = AuthenticationContext(username, password.toCharArray(), null)
                connection.authenticate(authentication).use { session ->
                    (session.connectShare(ServerConfig.SHARE_NAME) as DiskShare).use { share ->
                        ensureDirectory(share, ServerConfig.UPLOAD_FOLDER_NAME)
                        ensureDirectory(share, "${ServerConfig.UPLOAD_FOLDER_NAME}/$dateFolder")

                        if (share.fileExists(remotePath)) {
                            val localSize = expectedSize ?: contentResolver.openInputStream(uri)?.use(::countBytes)
                                ?: throw IOException("ファイルを開けませんでした。")
                            return@withContext verifyExistingFile(share, remotePath, localSize)
                        }

                        var createdRemoteFile = false
                        var completed = false
                        try {
                            val file = try {
                                share.openFile(
                                    remotePath,
                                    EnumSet.of(AccessMask.GENERIC_WRITE),
                                    EnumSet.of(FileAttributes.FILE_ATTRIBUTE_NORMAL),
                                    EnumSet.of(SMB2ShareAccess.FILE_SHARE_READ),
                                    SMB2CreateDisposition.FILE_CREATE,
                                    EnumSet.of(SMB2CreateOptions.FILE_NON_DIRECTORY_FILE),
                                )
                            } catch (error: SMBApiException) {
                                if (share.fileExists(remotePath)) {
                                    val localSize = expectedSize
                                        ?: contentResolver.openInputStream(uri)?.use(::countBytes)
                                        ?: throw IOException("ファイルを開けませんでした。")
                                    return@withContext verifyExistingFile(share, remotePath, localSize)
                                }
                                throw error
                            }
                            createdRemoteFile = true
                            var bytesWritten = 0L
                            file.use {
                                file.getOutputStream().use { output ->
                                    val input = contentResolver.openInputStream(uri)
                                        ?: throw IOException("ファイルを開けませんでした。")
                                    input.use { stream ->
                                        val buffer = ByteArray(128 * 1024)
                                        while (true) {
                                            val count = stream.read(buffer)
                                            if (count < 0) break
                                            output.write(buffer, 0, count)
                                            bytesWritten += count
                                            onProgress(bytesWritten)
                                        }
                                    }
                                }
                            }
                            val remoteSize = share.getFileInformation(remotePath).standardInformation.endOfFile
                            if (remoteSize != bytesWritten || (expectedSize != null && bytesWritten != expectedSize)) {
                                throw IOException("送信したファイルのサイズを確認できませんでした。")
                            }
                            completed = true
                            UploadResult.Uploaded(bytesWritten)
                        } finally {
                            if (createdRemoteFile && !completed) {
                                runCatching { share.rm(remotePath) }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun verifyExistingFile(share: DiskShare, path: String, localSize: Long): UploadResult {
        val remoteSize = share.getFileInformation(path).standardInformation.endOfFile
        if (remoteSize == localSize) return UploadResult.SameSizeFileAlreadyExists(localSize)
        throw FileNameConflictException()
    }

    private fun ensureDirectory(share: DiskShare, path: String) {
        if (!share.folderExists(path)) {
            try {
                share.mkdir(path)
            } catch (error: SMBApiException) {
                if (!share.folderExists(path)) throw error
            }
        }
    }

    private fun countBytes(input: java.io.InputStream): Long {
        val buffer = ByteArray(128 * 1024)
        var total = 0L
        while (true) {
            val count = input.read(buffer)
            if (count < 0) return total
            total += count
        }
    }
}

class FileNameConflictException : IOException("同名の別のファイルがあります。")
