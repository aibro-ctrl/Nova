package ai.nova.core.assistant

import java.time.Instant
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Точность понимания фраз на проверочном наборе: если новая функция перехватит чужие фразы,
 * число упадёт до того, как это заметит человек.
 */
class EvalMetricsTest {

    private val now = Instant.parse("2026-09-25T09:00:00Z")
    private val zone = ZoneId.of("Europe/Moscow")
    private val parser = LocalCommandParser()

    /** Намерение фразы — тип первого действия, которое понял разбор команд. */
    private fun intentOf(phrase: String): String =
        parser.parse(phrase, now, zone)?.actions?.firstOrNull()?.let { it::class.simpleName } ?: "нет"

    private val golden = listOf(
        EvalMetrics.Case("напомни завтра в 18 позвонить маме", "CreateReminder"),
        EvalMetrics.Case("напомни купить хлеб", "CreateReminder"),
        EvalMetrics.Case("потратил 500 рублей на продукты", "CreateExpense"),
        EvalMetrics.Case("запиши расход 250 на такси", "CreateExpense"),
        EvalMetrics.Case("создай задачу помыть машину", "CreateTask"),
        EvalMetrics.Case("поставь задачу позвонить в банк", "CreateTask"),
        EvalMetrics.Case("запиши заметку про встречу", "CreateNote"),
        EvalMetrics.Case("что у меня на сегодня", "Agenda"),
        EvalMetrics.Case("план на завтра", "Agenda"),
        EvalMetrics.Case("покажи заметки", "QueryNotes"),
        EvalMetrics.Case("запомни что я не ем сладкое", "Remember"),
        EvalMetrics.Case("добавь в покупки молоко и хлеб", "AddToList"),
        EvalMetrics.Case("что в списке покупок", "QueryList"),
        EvalMetrics.Case("мой профиль", "ShowProfile"),
        EvalMetrics.Case("отмени последнее", "DeleteLast"),
    )

    @Test fun accuracyStaysAboveBaseline() {
        val report = EvalMetrics.evaluate(golden) { intentOf(it) }
        assertTrue(report.accuracy >= 0.8, report.text())
        assertTrue(report.misses.size <= 3, report.text())
    }

    @Test fun accuracyCountsMissesAndIntents() {
        val cases = listOf(
            EvalMetrics.Case("a", "CreateTask"),
            EvalMetrics.Case("b", "CreateTask"),
            EvalMetrics.Case("c", "CreateNote"),
        )
        val report = EvalMetrics.evaluate(cases) { if (it == "b") "CreateNote" else if (it == "c") "Search" else "CreateTask" }
        assertEquals(1, report.correct)
        assertEquals(2, report.misses.size)
        assertEquals(0.5, report.byIntent(cases)["CreateTask"])
        assertTrue(report.text().contains("Точность 33%"), report.text())
        assertTrue(report.text().contains("«b»"), report.text())
    }

    @Test fun perfectRunHasNoMisses() {
        val report = EvalMetrics.evaluate(listOf(EvalMetrics.Case("a", "X"))) { "X" }
        assertEquals(1.0, report.accuracy)
        assertTrue(report.text().contains("промахов нет"), report.text())
    }
}
