package ai.nova.core.assistant

import ai.nova.core.TestEnv
import ai.nova.core.ai.AIProvider
import ai.nova.core.ai.AIProviderType
import ai.nova.core.ai.AIRequest
import ai.nova.core.ai.AIResponse
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AnswerContinuationTest {

    @Test fun providerStopReasonsMeanTruncated() {
        assertTrue(AnswerContinuation.truncated("length"))
        assertTrue(AnswerContinuation.truncated("MAX_TOKENS"))
        assertTrue(AnswerContinuation.truncated("max-tokens"))
        assertFalse(AnswerContinuation.truncated("stop"))
        assertFalse(AnswerContinuation.truncated("end_turn"))
        assertFalse(AnswerContinuation.truncated(null))
        // Пустая строка не должна считаться обрывом: иначе каждый провайдер без причины звал бы продолжение.
        assertFalse(AnswerContinuation.truncated(""))
    }

    @Test fun joiningDoesNotRepeatTheWordOnTheSeam() {
        assertEquals("делать зарядку и пить воду", AnswerContinuation.join("делать зарядку и", "и пить воду"))
        assertEquals("Вот шаги: раз, два", AnswerContinuation.join("Вот шаги: раз,", "два"))
        // Список остаётся списком.
        assertEquals("Шаги:\n— раз\n— два", AnswerContinuation.join("Шаги:\n— раз", "\n— два"))
        assertEquals("одно", AnswerContinuation.join("", "одно"))
        assertEquals("одно", AnswerContinuation.join("одно", "   "))
    }

    /** Ответ упёрся в лимит — Нова дописывает его, а не обрывает на полуслове. */
    @Test fun cutAnswerIsFinishedInSecondRequest() = runTest {
        val env = TestEnv()
        var calls = 0
        val asked = mutableListOf<List<ai.nova.core.ai.ChatMessage>>()
        val provider = object : AIProvider {
            override val type = AIProviderType.OPENAI
            override val model = "test-model"
            override suspend fun complete(request: AIRequest): AIResponse {
                calls++
                asked += request.messages
                return if (calls == 1) AIResponse("Вот что важно про бег: начинать с", "test-model", "length")
                else AIResponse("коротких пробежек и растяжки.", "test-model", "stop")
            }
        }
        val reply = env.engine.chatReply(provider, "как начать бегать по утрам", env.settings)
        assertEquals(2, calls)
        assertTrue(reply!!.text.contains("коротких пробежек"), reply.text)
        // Продолжение просим отдельным ходом, отдавая модели уже сказанное.
        val second = asked[1]
        assertEquals(AnswerContinuation.ASK, second.last().content)
        assertEquals("Вот что важно про бег: начинать с", second[second.size - 2].content)
    }
}
