package jp.utye.macawpost.history

import java.io.InputStream
import java.security.MessageDigest

internal fun streamsHaveSameSha256(first: InputStream, second: InputStream): Boolean =
    MessageDigest.isEqual(first.sha256(), second.sha256())

private fun InputStream.sha256(): ByteArray {
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    while (true) {
        val bytesRead = read(buffer)
        if (bytesRead < 0) break
        digest.update(buffer, 0, bytesRead)
    }
    return digest.digest()
}
