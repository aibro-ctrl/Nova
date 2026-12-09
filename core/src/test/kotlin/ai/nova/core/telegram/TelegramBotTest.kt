package ai.nova.core.telegram

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TelegramBotTest {
    private val json = headersOf(HttpHeaders.ContentType, "application/json")

    @Test fun findsPersonalGroupsAndChannels() = runTest {
        val updates = """
            {"ok":true,"result":[
              {"message":{"chat":{"id":101,"type":"private","first_name":"Маша","last_name":"Иванова","username":"masha"}}},
              {"message":{"chat":{"id":-202,"type":"supergroup","title":"Семья","username":"family_chat"}}},
              {"channel_post":{"chat":{"id":-303,"type":"channel","title":"Новости Нова","username":"nova_news"}}}
            ]}
        """.trimIndent()
        val http = HttpClient(MockEngine { respond(updates, HttpStatusCode.OK, json) })

        val chats = TelegramBot(http, "token").findChats().getOrThrow()

        assertEquals(listOf("101", "-202", "-303"), chats.map { it.id })
        assertEquals("Маша Иванова", chats[0].title)
        assertEquals("family_chat", chats[1].username)
        assertEquals("channel", chats[2].type)
    }

    @Test fun sendsTextToChatId() = runTest {
        val requests = mutableListOf<HttpRequestData>()
        val http = HttpClient(MockEngine { req ->
            requests += req
            respond("""{"ok":true,"result":{"message_id":1}}""", HttpStatusCode.OK, json)
        })

        val result = TelegramBot(http, "token").send("-202", "я задержусь")

        assertTrue(result.ok)
        val request = requests.single()
        assertTrue(request.url.toString().endsWith("/bottoken/sendMessage"), request.url.toString())
        val body = (request.body as TextContent).text
        assertTrue(body.contains("\"chat_id\":\"-202\""), body)
        assertTrue(body.contains("\"text\":\"я задержусь\""), body)
    }

    @Test fun reportsTelegramError() = runTest {
        val http = HttpClient(MockEngine {
            respond("""{"ok":false,"description":"Bad Request: chat not found"}""", HttpStatusCode.BadRequest, json)
        })

        val result = TelegramBot(http, "token").send("999", "привет")

        assertFalse(result.ok)
        assertTrue(result.error.orEmpty().contains("chat not found"))
    }
}
