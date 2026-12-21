package jp.utye.macawpost.data

import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import org.junit.Assert.assertEquals
import org.junit.Test

class SmbRepositoryTest {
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
