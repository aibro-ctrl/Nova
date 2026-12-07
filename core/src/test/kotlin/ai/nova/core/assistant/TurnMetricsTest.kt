package ai.nova.core.assistant

import ai.nova.core.TestEnv
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Метрики фразы: этапы, время и источник ответа — чтобы видеть деградации числом. */
class TurnMetricsTest {

    @Test fun phraseIsMeasuredByStages() = runTest {
        TurnMetrics.reset()
        val e = TestEnv()
        e.settings = AssistantSettings(useAI = false)
        e.engine.handle("напомни завтра в 18 позвонить маме")

        val turn = assertNotNull(e.engine.lastTurn, "фраза должна оставить отчёт")
        assertTrue(turn.spans.size >= 2, "этапов несколько: ${turn.spans}")
        assertTrue(turn.spans.last().name == "ответ", "последний этап — ответ: ${turn.spans}")
        assertTrue(turn.totalMillis >= 0)
        assertEquals(TurnSource.RULES, turn.source)
        assertTrue(turn.text().contains("мс"), turn.text())
    }

    @Test fun metricsCollectSourcesAndStages() = runTest {
        TurnMetrics.reset()
        val e = TestEnv()
        e.settings = AssistantSettings(useAI = false)
        e.engine.handle("напомни завтра в 18 позвонить маме")
        e.engine.handle("привет")
        e.engine.handle("спасибо")

        val snapshot = TurnMetrics.snapshot()
        assertEquals(3, snapshot.turns)
        assertTrue(snapshot.bySource.containsKey(TurnSource.RULES), snapshot.text())
        assertTrue(snapshot.averageByStage.isNotEmpty(), snapshot.text())
        assertTrue(snapshot.text().contains("Фраз: 3"), snapshot.text())
    }

    @Test fun thanksAreAnsweredByPersona() = runTest {
        TurnMetrics.reset()
        val e = TestEnv()
        e.settings = AssistantSettings(useAI = false, persona = Persona.CARING)
        e.engine.handle("Понял, спасибо")
        assertEquals(TurnSource.PERSONA, e.engine.lastTurn?.source)
    }

    @Test fun windowKeepsLastTurnsOnly() {
        TurnMetrics.reset()
        repeat(TurnMetrics.WINDOW + 10) { TurnMetrics.record(TurnReport(TurnSource.RULES, listOf(StageSpan("ответ", 1)))) }
        assertEquals(TurnMetrics.WINDOW, TurnMetrics.snapshot().turns)
    }
}
