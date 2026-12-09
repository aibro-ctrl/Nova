package ai.nova.app.widget

/**
 * Подписи виджета «Здоровье» без Android-ресурсов и RemoteViews — чтобы их можно было проверить тестом.
 *
 * Здесь же закреплено правило: «Сон» добавляется ровно один раз. Пустая строка из ресурсов уже
 * содержит это слово, поэтому раньше получалось «Сон Сон —».
 */
internal object HealthWidgetText {

    fun steps(steps: Int, empty: String): String = if (steps > 0) steps.toString() else empty

    fun percent(steps: Int, goal: Int): String =
        if (steps > 0) "${(steps * 100 / goal).coerceIn(0, 999)}%" else ""

    fun sleep(hours: Double?, empty: String): String =
        hours?.let { "Сон ${duration(it)}" } ?: empty

    fun pulse(value: Int?, empty: String): String =
        value?.let { "Пульс $it" } ?: empty

    /** Расстояние, калории и время активности — те же цифры, что в кольцах на экране здоровья. */
    fun metrics(steps: Int): String {
        val rings = ai.nova.core.health.ActivityRings.of(steps)
        return "${ai.nova.core.health.ActivityRings.kmLabel(rings.distanceMeters)} км · " +
            "${rings.calories} ккал · ${rings.activeMinutes} мин"
    }

    /** «7 ч 20 мин» — так же, как на экране здоровья. */
    fun duration(value: Double): String {
        val total = Math.round(value * 60).toInt()
        val h = total / 60
        val m = total % 60
        return when {
            h == 0 -> "$m мин"
            m == 0 -> "$h ч"
            else -> "$h ч $m мин"
        }
    }
}
