package ai.nova.core.assistant

import ai.nova.core.TestEnv
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** «Расскажи ещё анекдот/шутку» и «ещё» после анекдота дают новый анекдот, а не отказ. */
class JokeMoreTest {
    private suspend fun env() = TestEnv().apply { settings = AssistantSettings(useAI = false) }

    @Test fun moreJokeVariantsContinue() = runTest {
        val e = env()
        val first = e.engine.handle("расскажи анекдот").text
        listOf("расскажи ещё анекдот", "расскажи ещё шутку", "ещё", "расскажи ещё", "пошути ещё").forEach { phrase ->
            val next = e.engine.handle(phrase).text
            assertFalse(next.contains("ещё не умею"), "$phrase → $next")
            assertTrue(next.isNotBlank(), phrase)
            assertNotEquals(first, next, "$phrase повторил тот же анекдот")
        }
    }

    @Test fun moreAfterJokeCyclesThroughDifferentJokes() = runTest {
        val e = env()
        val seen = LinkedHashSet<String>()
        seen += e.engine.handle("расскажи шутку").text
        repeat(4) { seen += e.engine.handle("расскажи ещё").text }
        assertTrue(seen.size >= 4, "анекдоты повторяются: $seen")
        assertFalse(seen.any { it.contains("ещё не умею") }, seen.toString())
    }
}
