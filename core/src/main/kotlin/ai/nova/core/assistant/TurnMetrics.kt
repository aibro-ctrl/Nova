package ai.nova.core.assistant

/**
 * Чем закончилась обработка фразы: правила, характер, навык, модель на телефоне или облако.
 * По этой разметке видно, куда уходит время и как часто мы отвечаем без модели.
 */
enum class TurnSource { PERSONA, SKILL, RULES, LOCAL_MODEL, CLOUD_AI, FALLBACK }

/** Один этап обработки: имя по-русски (его читает человек в журнале) и длительность. */
data class StageSpan(val name: String, val millis: Long)

/** Итог одной фразы: этапы по порядку и откуда взялся ответ. */
data class TurnReport(val source: TurnSource, val spans: List<StageSpan>) {
    val totalMillis: Long get() = spans.sumOf { it.millis }

    /** Строка для журнала: «правила 4 мс · модель 120 мс · ответ 1 мс — всего 125 мс, правила». */
    fun text(): String {
        val stages = spans.joinToString(" · ") { "${it.name} ${it.millis} мс" }
        return "$stages — всего $totalMillis мс, ${source.label}"
    }
}

/** Названия источника по-русски: ими подписаны метрики в журнале. */
val TurnSource.label: String
    get() = when (this) {
        TurnSource.PERSONA -> "характер"
        TurnSource.SKILL -> "навык"
        TurnSource.RULES -> "правила"
        TurnSource.LOCAL_MODEL -> "модель на телефоне"
        TurnSource.CLOUD_AI -> "облачная модель"
        TurnSource.FALLBACK -> "без ответа"
    }

/**
 * Копилка последних фраз: сколько ответила каждая стадия, медиана и самый долгий этап.
 * Живёт в памяти и никуда не отправляется — это инструмент, чтобы замечать деградации
 * («стало на 300 мс медленнее», «половина фраз уходит в облако») без внешней аналитики.
 */
object TurnMetrics {
    /** Сколько последних фраз помним. */
    const val WINDOW = 50

    /** Сводка: по ней видно, где время и кто отвечает. */
    data class Snapshot(
        val turns: Int,
        val bySource: Map<TurnSource, Int>,
        val medianMillis: Long,
        val slowest: StageSpan?,
        val averageByStage: Map<String, Long>,
    ) {
        fun text(): String {
            if (turns == 0) return "Пока ни одной фразы."
            val sources = bySource.entries.sortedByDescending { it.value }
                .joinToString(", ") { "${it.key.label} — ${it.value}" }
            val stages = averageByStage.entries.joinToString(", ") { "${it.key} ${it.value} мс" }
            val worst = slowest?.let { " · дольше всего: ${it.name} ${it.millis} мс" } ?: ""
            return "Фраз: $turns · медиана $medianMillis мс$worst · источники: $sources · этапы: $stages"
        }
    }

    private val last = ArrayDeque<TurnReport>()

    @Synchronized
    fun record(report: TurnReport) {
        last.addLast(report)
        while (last.size > WINDOW) last.removeFirst()
    }

    @Synchronized
    fun snapshot(): Snapshot {
        if (last.isEmpty()) return Snapshot(0, emptyMap(), 0, null, emptyMap())
        val totals = last.map { it.totalMillis }.sorted()
        val median = totals[totals.size / 2]
        val bySource = last.groupingBy { it.source }.eachCount()
        val slowest = last.flatMap { it.spans }.maxByOrNull { it.millis }
        val stageTotals = HashMap<String, Long>()
        val stageCounts = HashMap<String, Int>()
        last.forEach { report ->
            report.spans.forEach { span ->
                stageTotals[span.name] = (stageTotals[span.name] ?: 0L) + span.millis
                stageCounts[span.name] = (stageCounts[span.name] ?: 0) + 1
            }
        }
        val average = stageTotals.mapValues { (name, sum) -> sum / (stageCounts[name] ?: 1).coerceAtLeast(1) }
        return Snapshot(last.size, bySource, median, slowest, average)
    }

    @Synchronized
    fun reset() = last.clear()
}
