package ai.nova.core.health

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * Один день здоровья: шаги, сон и пульс, сведённые вместе.
 *
 * Журнал хранит записи по видам, а человеку нужен день целиком: «сколько прошёл, сколько спал,
 * какой был пульс». Поэтому всё, что показывает статистика, идёт через [HealthDay].
 */
data class HealthDay(
    val date: LocalDate,
    val steps: Int = 0,
    val sleepHours: Double? = null,
    val pulse: Int? = null,
) {
    /** Кольца дня считаются из шагов — по тем же правилам, что и за сегодня. */
    val rings: ActivityRings.Rings get() = ActivityRings.of(steps)

    /** Был ли за этот день хоть один показатель: пустой день на графике — просто просвет. */
    val hasData: Boolean get() = steps > 0 || sleepHours != null || pulse != null
}

/** Периоды статистики: вчера показываем отдельным днём, неделю и месяц — по дням. */
enum class HealthPeriod(val label: String, val days: Int) {
    YESTERDAY("Вчера", 1),
    WEEK("7 дней", 7),
    MONTH("Месяц", 30);

    /** Дни периода от старого к новому; последний — [today] (для «Вчера» — сам вчерашний день). */
    fun dates(today: LocalDate): List<LocalDate> = when (this) {
        YESTERDAY -> listOf(today.minusDays(1))
        else -> (days - 1 downTo 0).map { today.minusDays(it.toLong()) }
    }

    companion object {
        val labels: List<String> get() = entries.map { it.label }
    }
}

/**
 * Сведение журнала здоровья по дням.
 *
 * Шаги, сон и пульс за день — снимки: более поздняя запись заменяет прежнюю. Складывать их нельзя,
 * иначе запись из облака и новая локальная за тот же день дают двойную цифру.
 */
object HealthDays {
    /** Дни с данными по датам; дни без записей в результат не попадают. */
    fun byDate(entries: List<HabitEntry>, zone: ZoneId): Map<LocalDate, HealthDay> {
        val steps = HashMap<LocalDate, Pair<Instant, Double>>()
        val sleep = HashMap<LocalDate, Pair<Instant, Double>>()
        val pulse = HashMap<LocalDate, Pair<Instant, Double>>()
        entries.forEach { e ->
            val day = LocalDate.ofInstant(e.at, zone)
            when (e.kind) {
                // Шаги за день — снимок, а не событие: более поздняя запись заменяет прежнюю.
                // Складывать облачную и локальную записи нельзя — получались двойные шаги.
                Vitals.STEPS -> if (e.at >= (steps[day]?.first ?: Instant.MIN)) steps[day] = e.at to e.amount
                Vitals.SLEEP -> if (e.at >= (sleep[day]?.first ?: Instant.MIN)) sleep[day] = e.at to e.amount
                Vitals.PULSE -> if (e.at >= (pulse[day]?.first ?: Instant.MIN)) pulse[day] = e.at to e.amount
            }
        }
        val dates = steps.keys + sleep.keys + pulse.keys
        return dates.associateWith { day ->
            HealthDay(
                date = day,
                steps = Math.round(steps[day]?.second ?: 0.0).toInt().coerceAtLeast(0),
                sleepHours = sleep[day]?.second,
                pulse = pulse[day]?.second?.toInt(),
            )
        }
    }

    /** Ровный ряд дней периода: пустые дни остаются на месте, чтобы график не сдвигался. */
    fun window(entries: List<HabitEntry>, zone: ZoneId, period: HealthPeriod, today: LocalDate): List<HealthDay> {
        val byDate = byDate(entries, zone)
        return period.dates(today).map { byDate[it] ?: HealthDay(it) }
    }

    /**
     * Средние шаги по дням, за которые счётчик что-то записал.
     *
     * Дни без записи не считаем нулями: телефон мог остаться дома, и «в среднем 1 200 шагов»
     * было бы неправдой. Нет данных — 0.
     */
    fun averageSteps(days: List<HealthDay>): Int {
        val withSteps = days.filter { it.steps > 0 }
        return if (withSteps.isEmpty()) 0 else Math.round(withSteps.map { it.steps }.average()).toInt()
    }

    /** Средний сон по ночам, где он записан; null — если не записано ни одной. */
    fun averageSleep(days: List<HealthDay>): Double? {
        val nights = days.mapNotNull { it.sleepHours }
        if (nights.isEmpty()) return null
        return Math.round(nights.average() * 10) / 10.0
    }

    /** Сколько дней периода закрыли цель по шагам. */
    fun goalDays(days: List<HealthDay>, goal: Int = ActivityRings.STEPS_GOAL): Int = days.count { it.steps >= goal }

    fun totalSteps(days: List<HealthDay>): Int = days.sumOf { it.steps }
}
