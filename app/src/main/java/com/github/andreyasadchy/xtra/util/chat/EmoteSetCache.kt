package com.github.andreyasadchy.xtra.util.chat

import com.github.andreyasadchy.xtra.model.chat.Emote
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.zip.DeflaterOutputStream
import java.util.zip.InflaterInputStream

/** Keep the existing zlib file format. Write beside the old file, never truncate a working copy. */
internal class EmoteSetCache(private val directory: File) {
    private val key = Regex("(global|[0-9]{1,24})[.](stv|bttv|ffz)")

    suspend fun read(name: String): String? = withContext(Dispatchers.IO) {
        if (!key.matches(name)) return@withContext null
        try {
            val file = File(directory, name)
            if (!file.isFile || file.length() > MAX_BYTES) return@withContext null
            InflaterInputStream(file.inputStream().buffered()).bufferedReader().use { reader ->
                val result = StringBuilder()
                val chunk = CharArray(8192)
                while (true) {
                    val n = reader.read(chunk)
                    if (n < 0) break
                    if (result.length + n > MAX_BYTES) return@withContext null
                    result.append(chunk, 0, n)
                }
                result.toString()
            }
        } catch (_: IOException) {
            null
        }
    }

    suspend fun write(name: String, data: String) = withContext(Dispatchers.IO) {
        if (!key.matches(name) || data.length > MAX_BYTES) return@withContext
        try {
            directory.mkdirs()
            val temp = File.createTempFile("set", ".tmp", directory)
            try {
                DeflaterOutputStream(temp.outputStream().buffered()).bufferedWriter().use { it.write(data) }
                if (temp.length() > MAX_BYTES || !temp.renameTo(File(directory, name))) return@withContext
                val files = directory.listFiles()?.filter { key.matches(it.name) }?.sortedByDescending { it.lastModified() }
                var bytes = 0L
                files?.forEachIndexed { index, file ->
                    bytes += file.length()
                    if (index >= 100 || bytes > 32L * 1024 * 1024) file.delete()
                }
            } finally {
                temp.delete()
            }
        } catch (_: IOException) {
            // A full cache must not invalidate an in-memory set.
        }
    }

    private companion object { const val MAX_BYTES = 16 * 1024 * 1024 }
}

internal class EmoteSet(val items: List<Emote>, val id: String? = null)

internal suspend fun refreshEmoteSet(
    cache: EmoteSetCache,
    key: String,
    haveItems: Boolean,
    decode: suspend (String) -> EmoteSet,
    fetch: suspend () -> String,
    apply: (EmoteSet) -> Unit,
) {
    suspend fun parse(raw: String): EmoteSet? = try {
        decode(raw)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }
    val cached = if (!haveItems) cache.read(key) else null
    val previous = cached?.let { parse(it) }
    if (previous != null && previous.items.isNotEmpty()) apply(previous)
    val raw = try {
        fetch()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        return
    }
    if (previous != null && raw == cached) return
    val next = parse(raw) ?: return
    apply(next)
    cache.write(key, raw)
}
