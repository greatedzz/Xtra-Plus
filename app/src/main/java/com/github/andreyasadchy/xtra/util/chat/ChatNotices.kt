package com.github.andreyasadchy.xtra.util.chat

import android.os.SystemClock
import androidx.annotation.MainThread
import androidx.annotation.StringRes
import com.github.andreyasadchy.xtra.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** One status line per live chat. Socket callbacks enter on Main, just like send and lifecycle events. */
@MainThread
internal class ChatNotices(private val scope: CoroutineScope) {
    data class Status(@StringRes val text: Int, val seconds: Long? = null)

    private val current = MutableStateFlow<Status?>(null)
    val status = current.asStateFlow()
    private var timer: Job? = null
    private var visible = false
    var session: Session? = null
        private set

    fun join(channel: String, login: String?, id: String?): Session {
        leave()
        return Session(channel, login, id).also { session = it }
    }

    fun leave() {
        session = null
        dismiss()
    }

    fun setVisible(value: Boolean) {
        visible = value
        if (!value) dismiss()
    }

    fun dismiss() {
        timer?.cancel()
        timer = null
        current.value = null
    }

    private fun show(@StringRes text: Int, seconds: Long? = null) {
        dismiss()
        if (!visible) return
        current.value = Status(text, seconds)
        timer = scope.launch {
            delay(15_000L)
            current.value = null
            timer = null
        }
    }

    inner class Session(private val channel: String, private val login: String?, private val id: String?) {
        private var banned = false
        private var expiresAt = 0L

        // A more specific IRC rejection takes precedence over a delayed "no echo" status.
        fun feedback(@StringRes text: Int?) {
            if (session === this && visible && timer == null) current.value = text?.let { Status(it) }
        }

        fun finishEcho(seen: Boolean) {
            if (current.value?.text == R.string.plus_wait_echo) feedback(if (seen) null else R.string.plus_no_echo)
        }

        private fun remaining(): Long {
            val left = expiresAt - SystemClock.elapsedRealtime()
            if (left <= 0L) {
                if (expiresAt != 0L && current.value?.seconds != null) dismiss()
                expiresAt = 0L
                return 0L
            }
            return (left + 999L) / 1000L
        }

        fun restricted(): Boolean {
            if (session !== this) return false
            val seconds = remaining()
            when {
                banned -> show(R.string.plus_banned_send)
                seconds > 0 -> show(R.string.plus_timeout_left, seconds)
                else -> return false
            }
            return true
        }

        fun rejection(result: ChatDelivery): Boolean {
            if (session !== this) return false
            when (result) {
                ChatDelivery.DUPLICATE -> show(R.string.plus_duplicate)
                ChatDelivery.BANNED -> {
                    expiresAt = 0L
                    banned = true
                    show(R.string.plus_banned_send)
                }
                ChatDelivery.TIMED_OUT -> {
                    banned = false
                    if (!restricted()) show(R.string.plus_timeout_unknown)
                }
                else -> return false
            }
            return true
        }

        private fun matchesTarget(message: ChatUtils.IRCMessage): Boolean {
            val target = message.tags["target-user-id"]
            if (target != null && !id.isNullOrBlank()) return target == id
            return !login.isNullOrBlank() && login.equals(message.params.getOrNull(1), true)
        }

        fun isPersonal(message: ChatUtils.IRCMessage): Boolean {
            if (login.isNullOrBlank() && id.isNullOrBlank()) return false
            if (!message.params.firstOrNull().equals("#$channel", true)) return false
            return when (message.command) {
                "CLEARCHAT" -> matchesTarget(message)
                "NOTICE" -> message.tags["msg-id"] in personalNoticeIds
                else -> false
            }
        }

        /** Consumed events must never be appended to the permanent message list. */
        fun handle(message: ChatUtils.IRCMessage): Boolean {
            if (session !== this) return true
            if (!message.params.firstOrNull().equals("#$channel", true)) return false
            if (message.command == "CLEARCHAT" && message.params.size == 1 && "target-user-id" !in message.tags) {
                dismiss()
                return false // Keep Xtra's normal room-clear event.
            }
            if (message.command == "NOTICE" && message.tags["msg-id"] == "unban_success") {
                unban(message)
                return false
            }
            if (!isPersonal(message)) return false
            if (message.command == "CLEARCHAT") {
                val duration = message.tags["ban-duration"]
                if (duration != null) {
                    val seconds = duration.toIntOrNull()?.takeIf { it > 0 } ?: return true
                    banned = false
                    expiresAt = SystemClock.elapsedRealtime() + seconds * 1000L
                    show(R.string.plus_timeout_event, seconds.toLong())
                } else {
                    // Xtra's IRC parser omits empty tag values. Never infer a ban from a broken duration.
                    if (message.fullMessage.substringBefore(' ').contains("ban-duration=")) return true
                    expiresAt = 0L
                    banned = true
                    show(R.string.plus_banned_event)
                }
                return true
            }
            return when (message.tags["msg-id"]) {
                "msg_duplicate" -> rejection(ChatDelivery.DUPLICATE)
                "msg_timedout" -> {
                    // After a reconnect we may only have Twitch's English NOTICE, without CLEARCHAT.
                    if (remaining() == 0L) {
                        val body = message.params.getOrNull(1).orEmpty()
                        val seconds = remainingSeconds.find(body)?.groupValues?.get(1)?.toIntOrNull()
                        if (seconds != null && seconds > 0) expiresAt = SystemClock.elapsedRealtime() + seconds * 1000L
                    }
                    rejection(ChatDelivery.TIMED_OUT)
                }
                "msg_banned" -> rejection(ChatDelivery.BANNED)
                else -> false
            }
        }

        private fun unban(message: ChatUtils.IRCMessage) {
            val target = message.tags["target-user-id"]
            if (target != null && target != id) return
            banned = false
            expiresAt = 0L
            if (current.value?.text != R.string.plus_duplicate && timer != null) dismiss()
        }
    }

    private companion object {
        val remainingSeconds = Regex("""timed out for ([0-9]+) (?:more )?seconds?\b""", RegexOption.IGNORE_CASE)
        val personalNoticeIds = setOf("msg_duplicate", "msg_timedout", "msg_banned")
    }
}
