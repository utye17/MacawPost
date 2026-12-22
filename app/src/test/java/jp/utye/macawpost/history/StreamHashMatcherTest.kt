package jp.utye.macawpost.history

import java.io.ByteArrayInputStream
import java.nio.charset.StandardCharsets
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamHashMatcherTest {
    @Test
    fun matchesStreamsWithIdenticalContents() {
        assertTrue(
            streamsHaveSameSha256(
                "same content".byteStream(),
                "same content".byteStream(),
            ),
        )
    }

    @Test
    fun rejectsStreamsWithDifferentContents() {
        assertFalse(
            streamsHaveSameSha256(
                "first content".byteStream(),
                "other content".byteStream(),
            ),
        )
    }

    private fun String.byteStream() =
        ByteArrayInputStream(toByteArray(StandardCharsets.UTF_8))
}
