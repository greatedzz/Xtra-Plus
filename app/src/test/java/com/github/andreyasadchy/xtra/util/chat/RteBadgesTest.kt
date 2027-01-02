package com.github.andreyasadchy.xtra.util.chat

import android.text.SpannableStringBuilder
import android.util.JsonReader
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.widget.PopupMenu
import android.widget.TextView
import com.github.andreyasadchy.xtra.R
import com.github.andreyasadchy.xtra.XtraApp
import com.github.andreyasadchy.xtra.databinding.DialogRteBinding
import com.github.andreyasadchy.xtra.model.chat.Image
import com.github.andreyasadchy.xtra.ui.following.RteAccount
import com.github.andreyasadchy.xtra.ui.following.RteFriendsAdapter
import org.json.JSONObject
import com.github.andreyasadchy.xtra.util.C
import com.github.andreyasadchy.xtra.util.tokenPrefs
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import java.util.concurrent.ConcurrentLinkedQueue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = XtraApp::class, manifest = Config.NONE, qualifiers = "ru")
@ConscryptMode(ConscryptMode.Mode.OFF)
class RteBadgesTest {
    private val host = "https://ext.rte.net.ru:8443"
    private val url = "$host/badge.webp?v=2"
    private val staff = "$host/https://storage.yandexcloud.net/rte/output_staff.png?v=3"
    private val requests = ConcurrentLinkedQueue<Request>()
    private val replies = ConcurrentLinkedQueue<Pair<Int, String>>()
    private val client = OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request()
        requests.add(request)
        val (code, body) = replies.remove()
        Response.Builder().request(request).protocol(Protocol.HTTP_2).code(code).message("mock")
            .header("ETag", "\"$code\"").body(body.toResponseBody()).build()
    }.build()
    private fun entry(id: String, image: String) = """{"userId":$id,"badgeUrl":"$image"}"""
    private fun parse(json: String) = JsonReader(json.reader()).use { RteBadges.parse(it, false) }

    @Test fun publicListIsSharedAcrossChatsAndKeepsLastGoodLists() = runBlocking {
        var time = 0L
        val cache = RteBadges(client) { time }
        replies.add(200 to "[${entry("42", url)}]")
        replies.add(200 to "[${entry("\"42\"", staff)}]")
        List(20) { async { cache.refresh() } }.awaitAll()
        val snapshot = cache.visible
        assertEquals(url, snapshot.users["42"])
        assertEquals(staff, snapshot.staff["42"])
        assertEquals(listOf("/api/badge-users", "/api/staff-users"), requests.map { it.url.encodedPath })
        cache.enabled = false
        assertTrue(cache.visible.users.isEmpty() && cache.visible.staff.isEmpty())
        cache.enabled = true
        time += RteBadges.INTERVAL - 1
        cache.refresh()
        assertEquals(2, requests.size)
        time++
        replies.add(304 to "")
        replies.add(503 to "")
        cache.refresh()
        assertSame(snapshot, cache.visible)
        assertTrue(requests.drop(2).all { it.header("If-None-Match") == "\"200\"" })
        for (invalid in listOf("[]", "not-json", "[{}", "[null]", "[{}]")) {
            replies.add(200 to invalid)
            replies.add(304 to "")
            cache.refresh(force = true)
            assertSame(snapshot, cache.visible)
        }
        replies.add(200 to "[${entry("123", url)}]")
        replies.add(200 to "[]")
        cache.refresh(force = true)
        assertTrue(snapshot.changed("42", cache.visible))
        assertTrue(cache.visible.staff.isEmpty())
        assertNull(cache.visible.users["42"])
        assertTrue(requests.all { it.method == "GET" && it.header("Authorization") == null && it.url.query == null })
    }

    @Test fun largeListUsesExactIdsAndOneImagePerDistinctUrl() {
        val records = (1..15000).joinToString(",", "[", "]") { entry(it.toString(), url) }
        val users = parse(records)!!
        assertEquals(15000, users.size)
        assertSame(users["1"], users["15000"])
        val roster = RteRoster(users, mapOf("42" to staff))
        repeat(4800) { i ->
            val id = (i % 150 + 1).toString()
            val images = arrayListOf<Image>()
            val text = SpannableStringBuilder("12:45 ")
            roster.append(id, text, images)
            text.append("Viewer: hello")
            assertEquals(if (id == "42") 2 else 1, images.size)
            assertEquals(url, images.first().url1x)
            for (image in images) {
                assertEquals(".", text.substring(image.start, image.end))
                assertEquals(Image.IMAGE_SIZE_BADGE, image.size)
                assertTrue(image.end < text.indexOf("Viewer"))
            }
        }
        assertNull(users["001"])
        assertTrue(requests.isEmpty())
    }

    @Test fun malformedIdsAndUntrustedHostsDoNotCreateBadges() {
        val bad = listOf("http://ext.rte.net.ru:8443/a.png", "$host/api/user.png",
            "https://ext.rte.net.ru.example:8443/a.png", "$host/https://example.org/a.png",
            "$host/test.svg", "https://user@ext.rte.net.ru:8443/test.png")
        val entries = bad.mapIndexed { i, image -> entry((i + 10).toString(), image) } +
            listOf(entry("\"name\"", url), entry("-1", url), entry("42", staff))
        assertEquals(mapOf("42" to staff), parse(entries.joinToString(",", "[", "]")))
    }

    @Test fun publicationSendsOnlyConfirmedNumericIdAndRequiresServerSuccess() = runBlocking {
        val cache = RteBadges(client)
        assertTrue(runCatching { cache.publish("not-an-id") }.isFailure)
        assertTrue(requests.isEmpty())
        replies.add(403 to "")
        assertFalse(cache.publish("42"))
        replies.add(200 to "{}")
        assertTrue(cache.publish("42"))
        for (request in requests) {
            assertEquals("POST", request.method)
            assertEquals("$host/api/badge-users", request.url.toString())
            assertNull(request.header("Authorization"))
            assertNull(request.header("Cookie"))
            assertEquals("""{"userId":"42"}""", Buffer().apply { request.body!!.writeTo(this) }.readUtf8())
        }
        assertTrue(cache.visible.users.isEmpty())
    }

    @Test fun friendsAreBoundOnlyToTheConfirmedTwitchAccountAndRefreshWithoutBrowserCookies() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        val prefs = app.tokenPrefs()
        val account = RteAccount(app, RteBadges(client))
        try {
            assertNull(account.sync("42", confirm = true))
            prefs.edit().putString(C.USER_ID, "42").putString(C.TOKEN, "test-fixture").commit()
            assertNull(account.sync("123", confirm = true))
            assertNull(account.sync("42"))
            assertTrue(requests.isEmpty())
            replies.add(403 to "")
            assertNull(account.sync("42", confirm = true))
            assertFalse(account.linked("42"))
            replies.add(200 to """[{"login":"first","is_online":false},{"display_name":"Второй","login":"second","is_online":true}]""")
            replies.add(200 to """{"count":3}""")
            val result = account.sync("42", confirm = true)!!
            assertEquals(listOf("Второй", "first"), result.entries.map { it.name })
            assertEquals(listOf(true, false), result.entries.map { it.online })
            assertEquals(3, result.pending)
            assertTrue(account.linked("42"))
            prefs.edit().putString(C.USER_ID, "55").commit()
            assertNull(account.sync("42"))
            assertNull(account.sync("55"))
            prefs.edit().putString(C.USER_ID, "42").commit()
            replies.add(200 to "[]")
            replies.add(503 to "")
            val refreshed = RteAccount(app, RteBadges(client)).sync("42")!!
            assertTrue(refreshed.entries.isEmpty())
            assertNull(refreshed.pending)
            account.unlink()
            assertNull(account.sync("42"))
            assertEquals(5, requests.size)
            assertTrue(requests.all { it.method == "GET" && it.url.encodedPath.endsWith("/42") &&
                it.header("Authorization") == null && it.header("Cookie") == null })
        } finally {
            prefs.edit().clear().commit()
        }
    }

    @Test fun avatarAndChannelsFollowTheCurrentPresenceOnly() = runBlocking {
        val api = RteBadges(client)
        val picture = "https://static-cdn.jtvnw.net/jtv_user_pictures/test-profile_image-70x70.png"
        replies.add(200 to """[
            {"login":"away","is_online":false,"channels":[{"channel_login":"old"}]},
            {"login":"friend","display_name":"Друг","profile_image_url":"$picture","is_online":true,
                "channels":[{"channel_login":"one","channel_display_name":"One"},
                            null,{},{"channel_login":"two","channel_display_name":null},{"channel_login":"one","channel_display_name":"One"}]},
            {"login":"private","is_online":true,"channels":null,"profile_image_url":"https://example.org/a.png"},
            {"login":"empty","display_name":null,"is_online":false}
        ]""")
        replies.add(200 to """{"count":2}""")
        val list = api.friends("42")!!
        assertEquals(2, list.pending)
        assertEquals(listOf("friend", "private", "away", "empty"), list.entries.map { it.login })
        val first = list.entries.first()
        assertEquals("Друг", first.name)
        assertEquals(picture, first.avatar)
        assertEquals(listOf(RteChannel("one", "One"), RteChannel("two", "two")), first.channels)
        assertTrue(list.entries[1].online)
        assertNull(list.entries[1].avatar)
        assertTrue(list.entries.drop(1).all { it.channels.isEmpty() })
        assertEquals("empty", list.entries.last().name)
        assertEquals(2, requests.size)
    }

    @Test fun onlyValidChannelLoginsCanStartStreams() {
        val friend = RteFriend.parse(JSONObject("""{"login":"friend","is_online":true,"channels":[
            {"channel_login":"https://example.org"},
            {"channel_login":"bad/name"},
            {"channel_display_name":"Only a name"},
            {"channel_login":"Test_1","channel_display_name":"Канал"},
            {"channel_login":"test_1"},
            {"channel_login":"abc?token=test"},
            {"channel_login":null}]}"""))!!
        assertEquals(listOf(RteChannel("test_1", "Канал")), friend.channels)
    }

    @Test fun untrustedAvatarsAreIgnoredWithoutDroppingFriends() {
        for (host in listOf("127.0.0.1", "static-cdn.jtvnw.net.example.org", "static-cdn.jtvnw.net:8080",
                "user@static-cdn.jtvnw.net", "static-cdn.jtvnw.net/other")) {
            val item = JSONObject().put("login", "user").put("profile_image_url", "https://$host/jtv_user_pictures/a.png")
            assertNull(RteFriend.parse(item)!!.avatar)
        }
    }

    @Test fun reusedRowClearsPreviousPhotoChannelAndOnlineIndicator() {
        val context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.DarkTheme)
        val streams = mutableListOf<com.github.andreyasadchy.xtra.model.ui.Stream>()
        val adapter = RteFriendsAdapter { streams.add(it) }
        val holder = adapter.onCreateViewHolder(android.widget.FrameLayout(context), 0)
        val row = holder.itemView
        val status = row.findViewById<TextView>(R.id.activityLabel)
        val avatar = row.findViewById<android.widget.ImageView>(R.id.avatar)
        val presence = row.findViewById<android.view.View>(R.id.presence)
        val user = RteFriend("viewer", "Зритель", null, true, listOf(RteChannel("first", "First"), RteChannel("second", "Второй")))
        val neutral = status.currentTextColor
        holder.bind(user)
        assertTrue(presence.isActivated)
        val channels = row.findViewById<android.widget.LinearLayout>(R.id.channelList)
        assertEquals(2, channels.childCount)
        assertEquals("Второй", (channels.getChildAt(1) as TextView).text.toString())
        assertTrue(channels.getChildAt(1).performClick())
        assertTrue(channels.getChildAt(0).performClick())
        assertEquals(listOf("second", "first"), streams.map { it.channelLogin })
        assertEquals("Второй", streams.first().channelName)
        avatar.setImageDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.RED))
        holder.bind(RteFriend("new", "Друг", null, false, emptyList()))
        assertNull(avatar.drawable)
        assertEquals(0, channels.childCount)
        assertEquals("Д", row.findViewById<TextView>(R.id.initial).text.toString())
        assertFalse(presence.isActivated)
        assertEquals("Не в сети", status.text.toString())
        assertEquals(neutral, status.currentTextColor)
        holder.bind(user.copy(channels = emptyList()))
        assertTrue(presence.isActivated)
        assertEquals("Онлайн", status.text.toString())
        assertEquals(0, channels.childCount)
        assertFalse(status.isClickable)
        adapter.onViewRecycled(holder)
    }

    @Test fun switchingAccountDuringSyncDoesNotSaveOldFriends() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        val prefs = app.tokenPrefs()
        prefs.edit().putString(C.USER_ID, "42").putString(C.TOKEN, "test-fixture").commit()
        val switching = OkHttpClient.Builder().addInterceptor { chain ->
            prefs.edit().putString(C.USER_ID, "55").commit()
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_2).code(200).message("mock")
                .body("[]".toResponseBody()).build()
        }.build()
        try {
            val account = RteAccount(app, RteBadges(switching))
            assertNull(account.sync("42", confirm = true))
            assertFalse(prefs.contains(C.RTE_FRIENDS_ID))
        } finally {
            prefs.edit().clear().commit()
        }
    }

    @Test fun friendsAndPublicationLabelsAreLocalized() {
        val app = RuntimeEnvironment.getApplication()
        for (tag in listOf("en", "ru", "ar", "de", "es", "fr", "gl", "id", "it", "ja", "pt-BR", "sc", "tr", "zh-CN", "zh-TW")) {
            val configuration = android.content.res.Configuration(app.resources.configuration)
            configuration.setLocale(java.util.Locale.forLanguageTag(tag))
            val local = app.createConfigurationContext(configuration)
            val notice = local.getString(R.string.rte_notice)
            if (tag != "en") assertNotEquals(tag, "Sign in to RTE", local.getString(R.string.rte_sign_in))
            assertTrue(tag, "Twitch" in notice && "ReYohoho" in notice)
            assertTrue(tag, local.getString(R.string.rte_count, 4).isNotBlank())
            assertTrue(tag, local.getString(R.string.rte_offline).isNotBlank())
        }
    }

    @Test fun friendsDialogHasNoPublicationActionVisibleBeforeSignIn() {
        val context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.DarkTheme)
        val menu = PopupMenu(context, TextView(context)).also { it.inflate(R.menu.top_menu) }
        assertFalse(menu.menu.findItem(R.id.rteFriends).isVisible)
        val ui = DialogRteBinding.inflate(LayoutInflater.from(context))
        // The signed-in footer contains just management and unlink for an existing badge.
        ui.unlink.visibility = android.view.View.VISIBLE
        val visible = (0 until ui.root.childCount).map(ui.root::getChildAt)
            .filter { it.visibility == android.view.View.VISIBLE }
        assertEquals(listOf(ui.friends, ui.unlink), visible)
        assertTrue(ui.friends.text.contains("Добавить друга"))
        assertEquals(android.view.View.GONE, ui.publish.visibility)
    }
}
