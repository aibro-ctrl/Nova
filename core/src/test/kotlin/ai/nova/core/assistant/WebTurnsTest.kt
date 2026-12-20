package ai.nova.core.assistant

import ai.nova.core.TestEnv
import ai.nova.core.skills.ResearchService
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Поиск в интернете: Google как источник, ответ собирает и рассказывает сама Нова, без браузера. */
class WebTurnsTest {
    private class Device : DeviceController {
        val commands = ArrayList<DeviceCommand>()
        override suspend fun perform(command: DeviceCommand): DeviceResult {
            commands += command
            return DeviceResult("Открыла браузер.")
        }
    }

    private val wiki = """{"batchcomplete":"","query":{"pages":{"1":{"pageid":1,"ns":0,"title":"Марс",""" +
        """"extract":"Марс — четвёртая планета от Солнца. У Марса есть два спутника — Фобос и Деймос."}}}}"""

    private fun http() = HttpClient(MockEngine { request ->
        val u = request.url.toString()
        when {
            u.contains("list=search") -> respond(
                """{"batchcomplete":"","query":{"search":[{"title":"Марс"}]}}""",
                HttpStatusCode.OK,
                headersOf("Content-Type", "application/json; charset=utf-8"),
            )
            u.contains("wikipedia") || u.contains("api.php") -> respond(
                wiki,
                HttpStatusCode.OK,
                headersOf("Content-Type", "application/json; charset=utf-8"),
            )
            else -> respond("", HttpStatusCode.OK, headersOf("Content-Type", "text/html; charset=utf-8"))
        }
    })

    @Test fun explicitWebSearchIsAnsweredByNovaNotBrowser() = runBlocking {
        val device = Device()
        val env = TestEnv(device = device, research = ResearchService(http())).apply { settings = AssistantSettings(useAI = false) }
        val r = env.engine.handle("найди в интернете что такое Марс")
        assertTrue(r.text.contains("Марс", ignoreCase = true), r.text)
        assertTrue(r.text.contains("планета", ignoreCase = true), r.text)
        assertTrue(r.sources.isNotEmpty(), "источники потерялись: ${r.text}")
        assertTrue(device.commands.isEmpty(), "поиск открыл устройство/браузер: ${device.commands}")
        assertFalse(r.text.contains("Яндекс", ignoreCase = true), r.text)
    }

    @Test fun googleCommandIsAnsweredByNovaNotBrowser() = runBlocking {
        val device = Device()
        val env = TestEnv(device = device, research = ResearchService(http())).apply { settings = AssistantSettings(useAI = false) }
        val r = env.engine.handle("загугли что такое Марс")
        assertTrue(r.text.contains("Марс", ignoreCase = true), r.text)
        assertTrue(device.commands.isEmpty(), "поиск открыл устройство/браузер: ${device.commands}")
    }

    @Test fun webQueryParserUnderstandsLivePhrases() {
        assertEquals("что такое Марс", explicitWebQuery("поищи в интернете, что такое Марс"))
        assertEquals("рецепт борща", explicitWebQuery("найди в интернете рецепт борща"))
        assertEquals("расписание электричек", explicitWebQuery("погугли расписание электричек"))
        assertEquals("Марсе", explicitWebQuery("что пишут в интернете о Марсе"))
        assertEquals("погоду в Париже", explicitWebQuery("найди погоду в Париже в интернете"))
    }
}
