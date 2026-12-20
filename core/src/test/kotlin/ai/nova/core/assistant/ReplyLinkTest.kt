package ai.nova.core.assistant

import ai.nova.core.TestEnv
import ai.nova.core.model.MessageRole
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Ссылка на найденное остаётся в истории чата: её можно нажать ещё раз, а вслух она не читается. */
class ReplyLinkTest {
    private val url = "https://example.com/page"

    /** Телефон, который «открывает» ссылку и возвращает её адрес. */
    private class Device(private val link: String) : DeviceController {
        val commands = ArrayList<DeviceCommand>()
        override suspend fun perform(command: DeviceCommand): DeviceResult {
            commands += command
            return DeviceResult("Открыла сайт.", link = link)
        }
    }

    @Test fun openedLinkStaysInHistory() = runTest {
        val device = Device(url)
        val env = TestEnv(device = device).apply { settings = AssistantSettings(useAI = false) }
        val reply = env.engine.handle("открой сайт example.com")
        assertEquals("Открыла сайт.", reply.text)
        assertEquals(url, reply.link)
        assertTrue(device.commands.single() is DeviceCommand.OpenUrl)
        val stored = env.store.conversations.recent(10).last { it.role == MessageRole.ASSISTANT }
        assertTrue(stored.content.contains("[Открыть снова]($url)"), stored.content)
        // Модели и озвучке служебная разметка не нужна.
        assertEquals("Открыла сайт.", MessageLinks.strip(stored.content))
        assertEquals(url, MessageLinks.url(stored.content))
    }

    @Test fun webSearchDoesNotOpenBrowser() = runTest {
        val device = Device(url)
        val env = TestEnv(device = device).apply { settings = AssistantSettings(useAI = false) }
        val reply = env.engine.handle("загугли погоду в Париже")
        assertTrue(device.commands.isEmpty(), "поиск снова открыл браузер: ${device.commands}")
        assertTrue(!reply.text.contains("Яндекс"), reply.text)
        assertTrue(!reply.text.contains("Открыла поиск"), reply.text)
    }

    @Test fun plainReplyHasNoLink() = runTest {
        val env = TestEnv().apply { settings = AssistantSettings(useAI = false) }
        val reply = env.engine.handle("сколько дней до нового года")
        assertNull(reply.link)
        assertEquals(reply.text, MessageLinks.strip(reply.text))
        assertNull(MessageLinks.url(reply.text))
    }
}
