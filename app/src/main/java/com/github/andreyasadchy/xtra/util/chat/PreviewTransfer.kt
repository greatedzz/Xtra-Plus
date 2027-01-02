package com.github.andreyasadchy.xtra.util.chat

import okio.Buffer
import java.io.EOFException

/** One writer per shared GET. No references to rows, accounts or message text. */
internal class PreviewTransfer {
    @Volatile var unavailable = false
    @Volatile var total = -1L
    @Volatile var received = 0L
    @Volatile var firstFrame: ByteArray? = null
        private set
    private var nextProbe = 8 * 1024L
    val probing get() = nextProbe <= MAX_PREFIX && firstFrame == null

    // Inspect the already buffered prefix, never wait for more data or consume it here.
    fun inspect(buffer: Buffer) {
        received = buffer.size
        if (!probing || received < nextProbe) return
        if (buffer[0] != 'G'.code.toByte() || buffer[1] != 'I'.code.toByte() || buffer[2] != 'F'.code.toByte()) {
            nextProbe = MAX_PREFIX + 1
            return
        }
        val count = minOf(received, MAX_PREFIX)
        nextProbe = if (count < MAX_PREFIX) minOf(count * 2, MAX_PREFIX) else MAX_PREFIX + 1
        val prefix = Buffer().also { buffer.copyTo(it, 0, count) }
        val end = firstFrameEnd(prefix) ?: return
        firstFrame = Buffer().also { buffer.copyTo(it, 0, end) }.writeByte(0x3b).readByteArray()
    }

    private companion object {
        const val MAX_PREFIX = 512 * 1024L

        // Parse GIF blocks rather than searching compressed data for a marker byte.
        // Return only a complete first image. The full response still goes through
        // normal size, file type and decode checks before entering the chat.
        fun firstFrameEnd(input: Buffer): Long? {
            val size = input.size
            fun byte() = input.readByte().toInt() and 255
            fun skipTable(flags: Int) {
                if (flags and 128 != 0) input.skip(6L shl (flags and 7))
            }
            fun skipBlocks() {
                while (true) {
                    val length = byte()
                    if (length == 0) return
                    input.skip(length.toLong())
                }
            }
            try {
                val signature = input.readUtf8(6)
                if (signature != "GIF87a" && signature != "GIF89a") return null
                input.skip(4)
                val screen = byte()
                input.skip(2)
                skipTable(screen)
                while (true) {
                    when (byte()) {
                        0x21 -> {
                            input.skip(1)
                            skipBlocks()
                        }
                        0x2c -> {
                            input.skip(8)
                            skipTable(byte())
                            input.skip(1)
                            skipBlocks()
                            return size - input.size
                        }
                        else -> return null
                    }
                }
            } catch (_: EOFException) {
                return null
            }
        }
    }
}
