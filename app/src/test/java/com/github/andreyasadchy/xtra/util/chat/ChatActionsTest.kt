package com.github.andreyasadchy.xtra.util.chat

import com.github.andreyasadchy.xtra.model.chat.ChatMessage
import com.github.andreyasadchy.xtra.model.chat.Reply
import kotlinx.coroutines.runBlocking
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test

class ChatActionsTest {
    @Test fun repeatOnlyTextNotCommands() {
        for (blocked in listOf(null, " ", " /ban Test", "!bot", ".me hello", "hello\r\n/announce", "hi\u0000there")) {
            assertNull(ChatActions.repeatable(blocked))
        }
        assertEquals("Kappa 😄", ChatActions.repeatable(" Kappa 😄 "))
        assertEquals("https://gifyu.com/image/abC", ChatActions.repeatable("https://gifyu.com/image/abC"))
    }

    @Test fun onlyDirectMentionsOrRepliesFromSomeoneElse() {
        fun matches(text: String, from: String = "Other", id: String = "2", reply: String? = null) =
            ChatActions.addressedTo(ChatMessage(type = ChatMessage.USER_MESSAGE, userId = id,
                userLogin = from, message = text, reply = Reply(userLogin = reply)), "Alex_1", "1")
        assertTrue(matches("hey, @aLeX_1!"))
        assertTrue(matches("hi", reply = "alex_1"))
        assertFalse(matches("test@alex_1.org"))
        assertFalse(matches("@Alex_123"))
        assertFalse(matches("@alex_1", id = "1"))
        assertFalse(matches("@Alex_1", from = "alex_1"))
        assertFalse(ChatActions.addressedTo(ChatMessage(message = "@Alex_1"), "Alex_1", "1"))
    }

    @Test fun gifyuResolvesOnlyApprovedImageServers() = runBlocking {
        val page = "https://gifyu.com/image/Example.abcd"
        val image = "https://s13.gifyu.com/images/2026/01/01/example.gif"
        val requests = mutableListOf<String>()
        val store = PreviewDownloads(previewClient().addInterceptor { chain ->
            val url = chain.request().url.toString()
            requests.add(url)
            val bytes = if (url == page) """<meta content="$image" property="og:image">""".toByteArray()
                else PreviewFixtures.samples[2]
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body(bytes.toResponseBody()).build()
        }.build())
        assertArrayEquals(PreviewFixtures.samples[2], (store.get(page) as PreviewData.Small).bytes)
        assertEquals(listOf(page, image), requests)
        for (bad in listOf("https://gifyu.com/login", "https://s13.gifyu.com.attacker.test/images/a.gif",
            "https://other.gifyu.com/images/a.gif", "https://s13.gifyu.com/images/../admin",
            "https://127.0.0.1/images/a.gif", "https://i.imgur.com/images/a.gif", page)) {
            assertNull(Gifyu.original("""<meta property="og:image" content="$bad">"""))
        }
    }
}
