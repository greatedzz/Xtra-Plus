package com.github.andreyasadchy.xtra.util.chat

import org.junit.Assert.*
import org.junit.Test

class ChatDeliveryTest {
    @Test fun graphQLChecksNestedResultEvenForHttpSuccess() {
        fun result(fields: String) = ChatDelivery.graphQL("""{"data":{"sendChatMessage":{$fields}}}""")
        assertEquals(ChatDelivery.ACCEPTED, result(""""message":{"id":"a"},"dropReason":null"""))
        assertEquals(ChatDelivery.LINKS, result(""""dropReason":{"code":"msg_links"}"""))
        assertEquals(ChatDelivery.DUPLICATE, result(""""dropReason":"msg_duplicate""""))
        assertEquals(ChatDelivery.MODERATION, result(""""dropReason":"msg_rejected""""))
        assertEquals(ChatDelivery.REJECTED, result(""""isSent":false"""))
        assertEquals(ChatDelivery.UNCONFIRMED, result(""""message":null,"dropReason":null"""))
        assertEquals(ChatDelivery.INTEGRITY, ChatDelivery.graphQL("""{"errors":[{"message":"failed integrity check"}]}"""))
    }

    @Test fun helixChecksSentAndReason() {
        fun result(fields: String) = ChatDelivery.helix("""{"data":[{$fields}]}""", 200)
        assertEquals(ChatDelivery.ACCEPTED, result(""""is_sent":true,"drop_reason":null"""))
        assertEquals(ChatDelivery.LINKS, result(""""is_sent":false,"drop_reason":{"code":"msg_links"}"""))
        assertEquals(ChatDelivery.RATE_LIMIT, result(""""is_sent":false,"drop_reason":{"code":"msg_ratelimit"}"""))
        assertEquals(ChatDelivery.REJECTED, result(""""is_sent":false"""))
        assertEquals(ChatDelivery.CHAT_RULES, result(""""drop_reason":{"code":"msg_followersonly"}"""))
    }

    @Test fun unknownAndHttpErrorsAreNeverAccepted() {
        for (body in listOf("", "not JSON", "{}", """{"data":[]}""", """{"data":null}""")) {
            for ((code, expected) in mapOf(200 to ChatDelivery.UNCONFIRMED, 401 to ChatDelivery.AUTH,
                429 to ChatDelivery.RATE_LIMIT, 503 to ChatDelivery.UNCONFIRMED)) {
                assertEquals(expected, ChatDelivery.graphQL(body, code))
                assertEquals(expected, ChatDelivery.helix(body, code))
                assertFalse(expected.submitted)
            }
        }
    }
}
