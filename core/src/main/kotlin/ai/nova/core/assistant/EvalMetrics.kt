package ai.nova.core.assistant

/**
 * Метрики качества понимания фраз: сколько фраз из проверочного набора разобрано в нужное намерение.
 *
 * Считаем только то, что видно глазами: общая точность, точность по намерениям и список промахов
 * («сказали напоминание — поняли задачу»). Так регрессия от новой функции видна числом, а не на слух.
 */
object EvalMetrics {

    /** Одна проверочная фраза и намерение, в которое она должна попасть. */
    data class Case(val phrase: String, val intent: String)

    /** Фраза, где ожидание и факт разошлись. */
    data class Miss(val phrase: String, val expected: String, val got: String)

    /** Итог прогона: точность, разбивка по намерениям и промахи. */
    data class Report(val total: Int, val correct: Int, val misses: List<Miss>) {
        val accuracy: Double get() = if (total == 0) 1.0 else correct.toDouble() / total

        /** Точность по каждому намерению — видно, какая ветка просела. */
        fun byIntent(cases: List<Case>): Map<String, Double> = cases.groupBy { it.intent }.mapValues { (intent, group) ->
            val good = group.count { case -> misses.none { it.phrase == case.phrase && it.expected == intent } }
            good.toDouble() / group.size
        }

        /** Короткая сводка: «точность 92% (46 из 50), промахи: …». */
        fun text(): String {
            val percent = (accuracy * 100).toInt()
            if (misses.isEmpty()) return "Точность $percent% ($correct из $total) — промахов нет."
            val list = misses.take(5).joinToString("; ") { "«${it.phrase}»: ждали ${it.expected}, получили ${it.got}" }
            return "Точность $percent% ($correct из $total). Промахи: $list"
        }
    }

    /** Прогоняет набор: [intentOf] возвращает то намерение, которое распознала система. */
    fun evaluate(cases: List<Case>, intentOf: (String) -> String): Report {
        var correct = 0
        val misses = ArrayList<Miss>()
        cases.forEach { case ->
            val got = intentOf(case.phrase)
            if (got == case.intent) correct++ else misses += Miss(case.phrase, case.intent, got)
        }
        return Report(cases.size, correct, misses)
    }
}
