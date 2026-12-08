package ai.nova.core.review

/**
 * Из чего складываются «Итоги недели». Человек сам решает, что ему важно слушать:
 * деньги, задачи, настроение, вода, привычки. Последняя строка-пожелание есть всегда.
 */
enum class ReviewSection(val id: String, val title: String, val hint: String) {
    MONEY("money", "Траты", "Сколько потрачено и на что больше всего"),
    TASKS("tasks", "Задачи", "Сколько закрыто и как это против прошлой недели"),
    MOOD("mood", "Настроение", "Средняя оценка дня из дневника здоровья"),
    WATER("water", "Вода", "Сколько стаканов в среднем за день"),
    HABITS("habits", "Привычки", "Сколько дней выполняли свои привычки");

    companion object {
        val ALL: Set<ReviewSection> = entries.toSet()

        fun fromId(id: String): ReviewSection? = entries.firstOrNull { it.id == id }

        /** Строка из настроек: «money,tasks,habits». Пусто — показываем всё. */
        fun parse(value: String?): Set<ReviewSection> {
            val ids = value.orEmpty().split(',', ' ', ';').map { it.trim().lowercase() }.filter { it.isNotEmpty() }
            if (ids.isEmpty()) return ALL
            val picked = ids.mapNotNull { fromId(it) }.toSet()
            return picked.ifEmpty { ALL }
        }

        fun encode(sections: Set<ReviewSection>): String =
            if (sections == ALL) "" else sections.sortedBy { it.ordinal }.joinToString(",") { it.id }
    }
}
