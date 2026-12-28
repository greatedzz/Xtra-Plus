package com.github.andreyasadchy.xtra.util.chat

import okhttp3.ResponseBody.Companion.asResponseBody
import okio.Buffer
import okio.buffer
import okio.source
import org.junit.Assert.*
import org.junit.Test
import java.util.Base64

class PreviewTransferTest {
    private val gif = javaClass.getResourceAsStream("/preview-fixtures.txt")!!.bufferedReader().useLines { lines ->
        Base64.getDecoder().decode(lines.first { it.startsWith("motion.gif ") }.substringAfter(' '))
    }

    @Test fun firstFrameDoesNotConsumeOrChangeOriginalStream() {
        for (size in listOf(160_000, 6_000_000)) {
            val bytes = gif.copyOf(size)
            for (length in listOf(-1L, size.toLong())) {
                val transfer = PreviewTransfer()
                val body = bytes.inputStream().source().buffer().asResponseBody(contentLength = length)
                val data = body.use { readPreview(it, progress = transfer) }
                assertEquals(length, transfer.total)
                assertEquals(size.toLong(), transfer.received)
                val frame = transfer.firstFrame!!
                assertTrue(frame.size < gif.size)
                assertEquals(0x3b, frame.last().toInt())
                assertArrayEquals(gif.copyOf(frame.size - 1), frame.copyOf(frame.size - 1))
                when (data) {
                    is PreviewData.Small -> assertArrayEquals(bytes, data.bytes)
                    is PreviewData.Mapped -> assertArrayEquals(bytes, ByteArray(size).also { data.buffer.duplicate().get(it) })
                    null -> fail("Missing file")
                }
            }
        }
    }

    @Test fun incompleteBlocksAndDisguisedHtmlNeverBecomeFrames() {
        for (prefix in listOf("<html>".toByteArray(), "GIF89a".toByteArray(), gif.copyOf(100))) {
            val buffer = Buffer().write(prefix.copyOf(600_000))
            val transfer = PreviewTransfer()
            transfer.inspect(buffer)
            assertNull(transfer.firstFrame)
            assertEquals(600_000L, buffer.size)
            assertFalse(transfer.probing)
        }
    }

    @Test fun rejectedSizeIsNeverReadForAFrame() {
        val transfer = PreviewTransfer()
        val body = Buffer().write(gif.copyOf(100_000)).asResponseBody(contentLength = DEFAULT_PREVIEW_BYTES + 1)
        assertNull(body.use { readPreview(it, progress = transfer) })
        assertNull(transfer.firstFrame)
        assertEquals(0L, transfer.received)
    }
}
