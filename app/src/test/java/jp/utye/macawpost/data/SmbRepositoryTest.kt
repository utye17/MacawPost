package jp.utye.macawpost.data

import com.hierynomus.mserref.NtStatus
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import org.junit.Assert.assertEquals
import org.junit.Test

class SmbRepositoryTest {
    @Test
    fun supportedTextExtensionsAreCaseInsensitive() {
        listOf("txt", "md", "log", "csv", "json", "xml", "yml", "yaml", "ini", "properties")
            .forEach { extension ->
                assertEquals(true, isTextFile("file.$extension"))
                assertEquals(true, isTextFile("FILE.${extension.uppercase()}"))
            }
    }

    @Test
    fun unsupportedExtensionsAreNotTextFiles() {
        listOf("jpg", "pdf", "zip", "exe", "text", "").forEach { extension ->
            assertEquals(false, isTextFile("file.$extension"))
        }
    }

    @Test
    fun extensionlessAndDotPrefixedNamesAreNotTextFiles() {
        listOf("README", ".txt", ".", "file.", "").forEach { fileName ->
            assertEquals(false, isTextFile(fileName))
        }
    }

    @Test
    fun dotPrefixedNameWithRegularExtensionIsTextFile() {
        assertEquals(true, isTextFile(".config.json"))
    }

    @Test
    fun logonFailureStatusIsAuthenticationFailure() {
        assertEquals(SmbError.AuthenticationFailure, classifyNtStatus(NtStatus.STATUS_LOGON_FAILURE))
    }

    @Test
    fun accessDeniedStatusIsAuthenticationFailure() {
        assertEquals(SmbError.AuthenticationFailure, classifyNtStatus(NtStatus.STATUS_ACCESS_DENIED))
    }

    @Test
    fun badNetworkNameStatusIsShareNotFound() {
        assertEquals(SmbError.ShareNotFound, classifyNtStatus(NtStatus.STATUS_BAD_NETWORK_NAME))
    }

    @Test
    fun unrelatedNtStatusIsNotClassified() {
        assertEquals(null, classifyNtStatus(NtStatus.STATUS_SUCCESS))
    }

    @Test
    fun unknownHostIsUnreachable() {
        assertEquals(SmbError.Unreachable, classifyError(UnknownHostException()))
    }

    @Test
    fun connectionRefusedIsUnreachable() {
        assertEquals(SmbError.Unreachable, classifyError(ConnectException()))
    }

    @Test
    fun timeoutIsUnreachable() {
        assertEquals(SmbError.Unreachable, classifyError(SocketTimeoutException()))
    }

    @Test
    fun ioFailureIsUnreachable() {
        assertEquals(SmbError.Unreachable, classifyError(IOException()))
    }

    @Test
    fun unrelatedExceptionIsOther() {
        assertEquals(SmbError.Other, classifyError(Exception()))
    }

    @Test
    fun wrappedConnectionFailureIsUnreachable() {
        assertEquals(SmbError.Unreachable, classifyError(IllegalStateException(ConnectException())))
    }
}
