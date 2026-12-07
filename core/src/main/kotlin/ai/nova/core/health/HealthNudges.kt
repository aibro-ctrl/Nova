package ai.nova.core.health

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * Короткая подсказка по здоровью, которую Нова говорит сама.
 *
 * Раньше всё здоровье было «по запросу»: человек должен был вспомнить, что можно спросить.
 * Здесь те же данные ([HealthDays]), но Нова смотрит на день сама и говорит только то,
 * что можно исправить сейчас: дойти до цели, лечь раньше, перемерить пульс.
 */
data class HealthNudge(val kind: Kind, val text: String) {
    enum class Kind { SLEEP, STEPS, PULSE, NO_DATA }
}

/** Правила подсказок: чистые функции, чтобы их можно было проверить тестом и позвать с телефона и с ПК. */
object HealthNudges {
    /** Ниже этой нормы сон считается коротким — та же граница, что в карточке сна. */
    const val SHORT_SLEEP = 6.0

    /** Верхняя граница пульса покоя — та же, что в ответах ассистента. */
    private const val RESTING_PULSE_MAX = 90

    /** Сколько шагов в минуту считается прогулкой — для «это N минут ходьбы». */
    private const val WALK_STEPS_PER_MINUTE = 110

    /** Раньше этого часа про шаги не напоминаем: утром цель ещё впереди, это не новость. */
    private const val STEPS_AFTER_HOUR = 15

    /**
     * Подсказки на сейчас: не больше двух, от важного к приятному.
     *
     * @param entries записи журнала здоровья (шаги, сон, пульс) — за последние дни
     * @param now текущий момент: по нему определяется день и уместность подсказки
     * @param goal цель по шагам из колец активности
     */
    fun of(
        entries: List<HabitEntry>,
        now: Instant,
        zone: ZoneId,
        goal: Int = ActivityRings.STEPS_GOAL,
    ): List<HealthNudge> {
        val today = LocalDate.ofInstant(now, zone)
        val day = HealthDays.byDate(entries, zone)[today] ?: HealthDay(today)
        val hour = now.atZone(zone).hour
        val result = mutableListOf<HealthNudge>()

        day.sleepHours?.let { slept ->
            if (slept < SHORT_SLEEP) {
                result += HealthNudge(HealthNudge.Kind.SLEEP, "Спали ${hours(slept)} — лягте сегодня на полчаса раньше.")
            }
        }

        if (day.steps <= 0) {
            // Днём пусто — возможно, телефон остался на столе или трекер не надет: об этом стоит сказать.
            if (hour >= 12) {
                result += HealthNudge(HealthNudge.Kind.NO_DATA, "За сегодня пока нет шагов. Если трекер не на руке — самое время надеть.")
            }
        } else if (hour >= STEPS_AFTER_HOUR && day.steps < goal) {
            val left = goal - day.steps
            val minutes = ((left + WALK_STEPS_PER_MINUTE - 1) / WALK_STEPS_PER_MINUTE).coerceAtLeast(1)
            result += HealthNudge(
                HealthNudge.Kind.STEPS,
                "До цели $goal осталось ${RuCount.steps(left)} — это $minutes ${RuCount.minutes(minutes)} прогулки.",
            )
        }

        day.pulse?.let { pulse ->
            if (pulse > RESTING_PULSE_MAX) {
                result += HealthNudge(HealthNudge.Kind.PULSE, "Пульс $pulse в покое — выше обычного. Отдохните и перемерьте.")
            }
        }

        return result.take(2)
    }

    /** «5 ч 20 мин» — так же коротко, как в карточке сна, без «с половиной». */
    private fun hours(value: Double): String {
        val total = Math.round(value * 60).toInt()
        val h = total / 60
        val m = total % 60
        return when {
            h == 0 -> RuCount.minutes(m)
            m == 0 -> "$h ч"
            else -> "$h ч $m мин"
        }
    }

    /** Склонения для подсказок: держим рядом, чтобы тексты не расходились с ответами ассистента. */
    private object RuCount {
        fun steps(n: Int): String = "$n ${plural(n, "шаг", "шага", "шагов")}"
        fun minutes(n: Int): String = plural(n, "минута", "минуты", "минут")

        private fun plural(n: Int, one: String, few: String, many: String): String =
            ai.nova.core.model.RuPlural.plural(n.toLong(), one, few, many)
    }
}
