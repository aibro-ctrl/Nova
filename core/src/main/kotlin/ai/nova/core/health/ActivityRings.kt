package ai.nova.core.health

import java.util.Locale

/**
 * Кольца активности Новы: шаги, время активности и потраченные калории за сегодня.
 *
 * Считаются самостоятельно, без сторонних приложений: единственная цифра, которую Нова берёт
 * у телефона, — шаги. Время активности и калории выводятся из них по понятным правилам,
 * поэтому кольца есть всегда, даже когда Health Connect пуст, и не зависят от Samsung Health.
 */
object ActivityRings {
    /** Цели колец — привычные значения по умолчанию: 6000 шагов, 90 минут активности, 500 ккал. */
    const val STEPS_GOAL = 6_000
    const val ACTIVE_MINUTES_GOAL = 90
    const val CALORIES_GOAL = 500

    /** Сколько шагов человек делает за минуту активной ходьбы. */
    const val CADENCE_PER_MINUTE = 110

    /** Калории на шаг: примерно 0,03 ккал при весе около 70 кг. */
    const val KILOCALORIES_PER_STEP = 0.03

    /** Длина шага в метрах. */
    const val STRIDE_METERS = 0.7

    /** Цель по расстоянию — те же 6000 шагов в метрах: 4,2 км. */
    val DISTANCE_GOAL: Int = Math.round(STEPS_GOAL * STRIDE_METERS).toInt()

    /**
     * Расстояние в километрах одной строкой: «0,0», «2,2», «15,0».
     * Всегда километры: тогда единица рядом с цифрой не прыгает с «м» на «км».
     */
    fun kmLabel(meters: Int): String = String.format(Locale.forLanguageTag("ru"), "%.1f", meters.coerceAtLeast(0) / 1000.0)

    /** Цель по расстоянию словами — «4,2»: подпись под цифрой на часах. */
    val DISTANCE_GOAL_KM: String = kmLabel(DISTANCE_GOAL)

    /** Сегодняшние значения колец. */
    data class Rings(
        val steps: Int = 0,
        val activeMinutes: Int = 0,
        val calories: Int = 0,
        val distanceMeters: Int = 0,
    ) {
        /** Доля выполнения цели от 0 до 1 — для рисования дуги. */
        fun progress(value: Int, goal: Int): Float = if (goal <= 0) 0f else (value.toFloat() / goal).coerceIn(0f, 1f)
    }

    /** Посчитать кольца по шагам за день. */
    fun of(steps: Int): Rings {
        val safe = steps.coerceAtLeast(0)
        return Rings(
            steps = safe,
            activeMinutes = safe / CADENCE_PER_MINUTE,
            calories = Math.round(safe * KILOCALORIES_PER_STEP).toInt(),
            distanceMeters = Math.round(safe * STRIDE_METERS).toInt(),
        )
    }
}
