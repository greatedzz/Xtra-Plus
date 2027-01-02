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

    @Test fun smallGifShowsFirstFrameAtEightKiB() {
        val transfer = PreviewTransfer()
        val buffer = Buffer().write(gif.copyOf(8192))
        transfer.inspect(buffer)
        assertNotNull(transfer.firstFrame)
        assertEquals(8192L, buffer.size)
    }

    @Test fun irregularReadsStillProbeAtThePrefixLimit() {
        val transfer = PreviewTransfer()
        // Insert a long GIF comment just before the first image.
        val header = 13 + if (gif[10].toInt() and 128 != 0) 6 shl (gif[10].toInt() and 7) else 0
        val stream = Buffer().write(gif, 0, header).writeByte(0x21).writeByte(0xfe)
        repeat(1800) { stream.writeByte(255).write(ByteArray(255)) }
        stream.writeByte(0).write(gif, header, gif.size - header).write(ByteArray(65536))
        val buffer = Buffer().apply { write(stream, 300_000L) }
        transfer.inspect(buffer)
        assertNull(transfer.firstFrame)
        assertTrue(transfer.probing)
        buffer.write(stream, 524_288L - buffer.size)
        transfer.inspect(buffer)
        assertNotNull(transfer.firstFrame)
        assertFalse(transfer.probing)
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
