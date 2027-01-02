package com.github.andreyasadchy.xtra.util.chat

import android.graphics.Color
import android.os.SystemClock
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import com.github.andreyasadchy.xtra.model.chat.Image
import android.util.JsonReader
import android.util.JsonToken
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

internal data class RteRoster(
    val users: Map<String, String> = emptyMap(),
    val staff: Map<String, String> = emptyMap(),
) {
    fun append(id: String?, text: SpannableStringBuilder, images: MutableList<Image>) {
        if (id == null) return
        fun badge(url: String) {
            val start = text.length
            text.append(". ").setSpan(ForegroundColorSpan(Color.TRANSPARENT), start, start + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            images.add(Image(url1x = url, format = url.substringBefore('?').substringAfterLast('.'),
                size = Image.IMAGE_SIZE_BADGE, isAnimated = true, thirdParty = true, start = start, end = start + 1))
        }
        users[id]?.let(::badge)
        staff[id]?.takeUnless { it == users[id] }?.let(::badge)
    }

    fun changed(id: String, other: RteRoster) = users[id] != other.users[id] || staff[id] != other.staff[id]
}

/** One public snapshot for all channels. Never send Twitch credentials, chatters or channel names. */
internal class RteBadges(
    client: OkHttpClient? = null,
    private val clock: () -> Long = SystemClock::elapsedRealtime,
) {
    companion object {
        val shared by lazy { RteBadges() }
        const val INTERVAL = 300_000L
        private const val API = "https://ext.rte.net.ru:8443/api/"
        private const val LIMIT = 8L * 1024 * 1024
        fun validId(id: String) = id.length in 1..20 && id.first() != '0' && id.all { it in '0'..'9' }

        private fun validImage(raw: String): Boolean {
            if (raw.length > 2048) return false
            val url = raw.toHttpUrlOrNull() ?: return false
            if (!url.isHttps || url.host != "ext.rte.net.ru" || url.port != 8443 ||
                url.username.isNotEmpty() || url.password.isNotEmpty() || url.fragment != null) return false
            val path = url.encodedPath
            if (path.count { it == '/' } != 1 && !path.startsWith("/https://storage.yandexcloud.net/rte/")) return false
            return path.substringAfterLast('.').lowercase() in setOf("png", "webp", "jpg", "jpeg", "gif")
        }

        // Stream the array and share the versioned URL of a common badge across all its owners.
        internal fun parse(reader: JsonReader, staff: Boolean): Map<String, String>? {
            val result = HashMap<String, String>()
            val urls = HashMap<String, String>()
            var count = 0
            reader.beginArray()
            while (reader.hasNext()) {
                if (++count > 100_000) return null
                if (reader.peek() != JsonToken.BEGIN_OBJECT) {
                    reader.skipValue()
                    continue
                }
                reader.beginObject()
                var id = ""
                var image = ""
                while (reader.hasNext()) {
                    val key = reader.nextName()
                    val token = reader.peek()
                    when {
                        key == "userId" && (token == JsonToken.STRING || token == JsonToken.NUMBER) -> id = reader.nextString()
                        key == "badgeUrl" && token == JsonToken.STRING -> image = reader.nextString()
                        else -> reader.skipValue()
                    }
                }
                reader.endObject()
                if (!validId(id)) continue
                val checked = urls[image] ?: image.takeIf(::validImage)?.also { urls[it] = it } ?: continue
                result[id] = checked
            }
            reader.endArray()
            if (reader.peek() != JsonToken.END_DOCUMENT || (result.isEmpty() && !(staff && count == 0))) return null
            return result
        }
    }

    private val http by lazy {
        client ?: OkHttpClient.Builder().callTimeout(18, TimeUnit.SECONDS)
            .followRedirects(false).retryOnConnectionFailure(false).build()
    }
    private val lock = Mutex()
    private val current = MutableStateFlow(RteRoster())
    val roster = current.asStateFlow()
    private val validators = mutableMapOf<String, String>()
    private var next = 0L
    @Volatile var enabled = true
    val visible get() = if (enabled) roster.value else empty
    private val empty = RteRoster()

    private suspend fun <T> request(request: Request, read: (Response) -> T?): T? =
        suspendCancellableCoroutine { continuation ->
            val call = http.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) = continuation.resume(null)
                override fun onResponse(call: Call, response: Response) {
                    val value = try {
                        response.use(read)
                    } catch (_: Exception) {
                        null
                    }
                    continuation.resume(value)
                }
            })
        }

    private suspend fun fetch(staff: Boolean, old: Map<String, String>): Map<String, String>? {
        val path = if (staff) "staff-users" else "badge-users"
        val req = Request.Builder().url(API + path).apply {
            validators[path]?.let { header("If-None-Match", it) }
        }.build()
        val snapshot = request(req) { response ->
            if (response.code == 304 && validators[path] != null) return@request old to validators[path]
            if (response.code != 200 || response.body.contentLength() > LIMIT ||
                response.body.source().request(LIMIT + 1)) return@request null
            val users = JsonReader(response.body.charStream()).use { parse(it, staff) } ?: return@request null
            users to response.header("ETag")
        } ?: return null
        val tag = snapshot.second
        if (tag == null) validators.remove(path) else validators[path] = tag
        return snapshot.first
    }

    suspend fun refresh(force: Boolean = false) = withContext(Dispatchers.IO) {
        lock.withLock {
            if (!force && clock() < next) return@withLock
            val before = roster.value
            val users = fetch(false, before.users)
            current.value = before.copy(users = users ?: before.users)
            val staff = fetch(true, before.staff)
            if (staff != null) current.value = current.value.copy(staff = staff)
            next = clock() + if (users != null && staff != null) INTERVAL else 60_000L
        }
    }

    private suspend fun getJson(path: String): String? {
        val req = Request.Builder().url(API + path).header("Accept", "application/json").build()
        return request(req) { response ->
            if (response.code != 200 || response.body.source().request(1_048_577L)) null
            else response.body.string()
        }
    }

    /** Read the extension's own friends endpoints without sharing the Twitch session. */
    suspend fun friends(id: String): RteFriends? = withContext(Dispatchers.IO) {
        require(validId(id))
        val response = getJson("ext/friends/$id") ?: return@withContext null
        val list = runCatching { JSONArray(response) }.getOrNull() ?: return@withContext null
        val entries = LinkedHashMap<String, RteFriend>()
        for (i in 0 until list.length()) {
            val friend = RteFriend.parse(list.optJSONObject(i) ?: continue) ?: continue
            entries[friend.login.lowercase()] = friend
        }
        if (entries.isEmpty() && list.length() != 0) return@withContext null
        val pending = getJson("ext/friends/requests/count/$id")?.let {
            runCatching { JSONObject(it).getInt("count") }.getOrNull()?.takeIf { n -> n >= 0 }
        }
        RteFriends(entries.values.sortedByDescending { it.online }, pending)
    }

    /** Called only after confirming publication for the account currently signed in to Xtra+. */
    suspend fun publish(id: String): Boolean {
        require(validId(id))
        val body = """{"userId":"$id"}""".toRequestBody("application/json".toMediaType())
        return request(Request.Builder().url(API + "badge-users").post(body).build()) { it.isSuccessful } == true
    }
}

internal data class RteFriends(val entries: List<RteFriend>, val pending: Int?)

internal data class RteChannel(val login: String, val name: String)

internal data class RteFriend(
    val login: String,
    val name: String,
    val avatar: String?,
    val online: Boolean,
    val channels: List<RteChannel>,
) {
    companion object {
        private val twitchLogin = Regex("[a-zA-Z0-9_]{1,25}")
        private fun JSONObject.label(key: String) = (opt(key) as? String)
            ?.filterNot { it.isISOControl() }?.trim()?.take(100)?.takeIf { it.isNotBlank() && it != "null" }

        // Only accept Twitch profile pictures, never arbitrary URLs supplied by a roster.
        private fun avatar(raw: String?): String? {
            val url = raw?.takeIf { it.length <= 2048 }?.toHttpUrlOrNull() ?: return null
            if (!url.isHttps || url.host != "static-cdn.jtvnw.net" || url.port != 443 ||
                url.username.isNotEmpty() || url.password.isNotEmpty() || url.fragment != null) return null
            return raw.takeIf { url.encodedPath.startsWith("/jtv_user_pictures/") ||
                url.encodedPath.startsWith("/user-default-pictures-uv/") }
        }

        fun parse(item: JSONObject): RteFriend? {
            val login = item.label("login") ?: return null
            val online = item.optBoolean("is_online")
            val watching = item.optJSONArray("channels")?.takeIf { online }
            val channels = linkedMapOf<String, RteChannel>()
            if (watching != null) for (i in 0 until watching.length()) {
                val channel = watching.optJSONObject(i) ?: continue
                // Only Twitch logins can be playback targets. Never navigate to an RTE-provided URL.
                val slug = (channel.opt("channel_login") as? String)?.takeIf(twitchLogin::matches)
                    ?.lowercase() ?: continue
                val name = channel.label("channel_display_name") ?: slug
                if (slug !in channels) channels[slug] = RteChannel(slug, name)
            }
            return RteFriend(login, item.label("display_name") ?: login,
                avatar(item.opt("profile_image_url") as? String), online, channels.values.toList())
        }
    }
}
