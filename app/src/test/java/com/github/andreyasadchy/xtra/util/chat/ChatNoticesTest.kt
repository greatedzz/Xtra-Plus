package com.github.andreyasadchy.xtra.util.chat

import android.app.Application
import android.os.Looper
import com.github.andreyasadchy.xtra.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class, manifest = Config.NONE, qualifiers = "ru")
@ConscryptMode(ConscryptMode.Mode.OFF)
class ChatNoticesTest {
    private val job = SupervisorJob()
    private lateinit var notices: ChatNotices
    private lateinit var session: ChatNotices.Session
    private val status get() = notices.status.value
    private val active get() = job.children.count { it.isActive }

    @Before fun start() {
        notices = ChatNotices(CoroutineScope(job + Dispatchers.Main.immediate))
        notices.setVisible(true)
        session = notices.join("channel", "current_user", "42")
    }

    @After fun stop() {
        notices.leave()
        job.cancel()
        advance(0)
        assertFalse(job.children.any())
    }

    private fun advance(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
    private fun parse(line: String) = ChatUtils.parseIRCMessage(line)
    private fun receive(line: String) = session.handle(parse(line))
    private fun notice(id: String) = receive("@msg-id=$id :tmi.twitch.tv NOTICE #channel :server text")

    private fun verifyLifetime(text: Int) {
        assertEquals(text, status?.text)
        assertEquals(1, active)
        advance(14_999)
        assertEquals(text, status?.text)
        advance(1)
        assertNull(status)
        assertFalse(job.children.any())
    }

    @Test fun permanentBanOutlivesBothNoticesUntilUnban() {
        assertTrue(receive(":tmi.twitch.tv CLEARCHAT #channel :current_user"))
        verifyLifetime(R.string.plus_banned_event)
        assertTrue(session.restricted())
        verifyLifetime(R.string.plus_banned_send)
        assertFalse(notice("unban_success")) // Xtra can still show the ordinary command reply.
        assertFalse(session.restricted())
    }

    @Test fun timeoutUsesElapsedTimeAndRoundsUpUntilTheLastMillisecond() {
        assertTrue(receive("@ban-duration=600 :tmi.twitch.tv CLEARCHAT #channel :current_user"))
        assertEquals(600L, status?.seconds)
        verifyLifetime(R.string.plus_timeout_event)
        advance(1_234)
        assertTrue(session.restricted())
        assertEquals(584L, status?.seconds)
        assertEquals("Вы отстранены от чата. Осталось: 584 сек.",
            RuntimeEnvironment.getApplication().getString(status!!.text, status!!.seconds))
        verifyLifetime(R.string.plus_timeout_left)
        advance(568_765)
        assertTrue(session.restricted())
        assertEquals(1L, status?.seconds)
        advance(1)
        assertFalse(session.restricted())
        assertNull(status)
    }

    @Test fun otherChatterGuestDifferentChannelAndChatTextNeverRestrictSelf() {
        assertFalse(receive("@ban-duration=60 :tmi.twitch.tv CLEARCHAT #channel :other_user"))
        assertFalse(receive("@target-user-id=43 :tmi.twitch.tv CLEARCHAT #channel :current_user"))
        assertFalse(receive(":tmi.twitch.tv CLEARCHAT #other :current_user"))
        assertFalse(receive("@msg-id=msg_banned :tmi.twitch.tv NOTICE #other :irrelevant"))
        assertFalse(receive(":other!other@host PRIVMSG #channel :msg_banned"))
        assertFalse(session.restricted())
        val guest = notices.join("channel", null, null)
        assertFalse(guest.handle(parse(":tmi.twitch.tv CLEARCHAT #channel :current_user")))
        assertFalse(guest.restricted())
        assertNull(status)
    }

    @Test fun duplicateResetsOneTimerAndNoEchoCannotOverwriteIt() {
        assertTrue(notice("msg_duplicate"))
        advance(12_000)
        assertTrue(notice("msg_duplicate"))
        session.finishEcho(false)
        verifyLifetime(R.string.plus_duplicate)
        assertTrue(session.rejection(ChatDelivery.graphQL("""{"data":{"sendChatMessage":{"dropReason":"msg_duplicate"}}}""")))
        verifyLifetime(R.string.plus_duplicate)
    }

    @Test fun serverRejectionsWithAndWithoutLocalDeadline() {
        assertTrue(notice("msg_timedout"))
        verifyLifetime(R.string.plus_timeout_unknown)
        assertTrue(receive("@target-user-id=42;ban-duration=60 :tmi.twitch.tv CLEARCHAT #channel :old_name"))
        advance(7_000)
        assertTrue(notice("msg_timedout"))
        assertEquals(ChatNotices.Status(R.string.plus_timeout_left, 53), status)
        verifyLifetime(R.string.plus_timeout_left)
        assertTrue(notice("msg_banned"))
        verifyLifetime(R.string.plus_banned_send)
        assertEquals(ChatDelivery.TIMED_OUT, ChatDelivery.helix("""{"data":[{"drop_reason":{"code":"msg_timedout"}}]}""", 200))
        assertEquals(ChatDelivery.BANNED, ChatDelivery.graphQL("""{"data":{"sendChatMessage":{"dropReason":"msg_banned"}}}"""))
    }

    @Test fun reconnectCanRecoverTimeFromTaggedNoticeWithoutGuessingOtherNumbers() {
        receive("@msg-id=msg_timedout :tmi.twitch.tv NOTICE #channel :You are timed out for 35 more seconds.")
        assertEquals(35L, status?.seconds)
        advance(12_000)
        assertTrue(session.restricted())
        assertEquals(23L, status?.seconds)
        advance(23_000)
        assertFalse(session.restricted())
        receive("@msg-id=msg_timedout :tmi.twitch.tv NOTICE #channel :Channel 123 has timed you out.")
        verifyLifetime(R.string.plus_timeout_unknown)
    }

    @Test fun dismissClearAndUnbanHaveDifferentEffects() {
        assertTrue(receive("@ban-duration=60 :tmi.twitch.tv CLEARCHAT #CHANNEL :CURRENT_USER"))
        notices.dismiss()
        assertEquals(0, active)
        assertTrue(session.restricted())
        assertFalse(receive(":tmi.twitch.tv CLEARCHAT #channel"))
        assertEquals(0, active)
        assertNull(status)
        assertTrue(session.restricted())
        notice("unban_success")
        assertNull(status)
        assertFalse(session.restricted())
        assertEquals(0, active)
    }

    @Test fun hiddenViewAndOldCallbacksCannotRestartTimers() {
        notice("msg_duplicate")
        notices.setVisible(false)
        notice("msg_banned")
        assertNull(status)
        assertEquals(0, active)
        notices.setVisible(true)
        assertTrue(session.restricted())
        val next = notices.join("channel2", "current_user", "42")
        notice("msg_banned")
        session.rejection(ChatDelivery.DUPLICATE)
        assertFalse(next.restricted())
        assertNull(status)
        assertEquals(0, active)
        next.handle(parse("@msg-id=msg_duplicate :tmi.twitch.tv NOTICE #channel2 :duplicate"))
        assertEquals(1, active)
        notices.leave()
        assertEquals(0, active)
        advance(30_000)
        assertNull(status)
    }

    @Test fun malformedDurationAndHistoricalMessagesDoNotCreatePermanentBans() {
        for (invalid in listOf("0", "-1", "", "invalid", "99999999999999999999")) {
            receive("@ban-duration=$invalid :tmi.twitch.tv CLEARCHAT #channel :current_user")
        }
        assertTrue(session.isPersonal(parse(":tmi.twitch.tv CLEARCHAT #channel :current_user")))
        assertTrue(session.isPersonal(parse("@msg-id=msg_duplicate :tmi.twitch.tv NOTICE #channel :duplicate")))
        assertFalse(session.restricted())
        assertNull(status)
        session.feedback(R.string.plus_links)
        advance(20_000)
        assertEquals(R.string.plus_links, status?.text)
    }
}
