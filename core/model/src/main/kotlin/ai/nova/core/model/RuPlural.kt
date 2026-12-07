package ai.nova.core.model

/**
 * Русские формы слова по числу: «1 час», «2 часа», «5 часов».
 * Живёт в модели, потому что правила повторения сами собирают текст («каждые 3 дня»),
 * а модель не должна зависеть от форматирования ассистента.
 */
object RuPlural {
    fun plural(n: Long, one: String, few: String, many: String): String {
        val m10 = Math.floorMod(n, 10L)
        val m100 = Math.floorMod(n, 100L)
        return when {
            m10 == 1L && m100 != 11L -> one
            m10 in 2..4 && m100 !in 12..14 -> few
            else -> many
        }
    }

    fun plural(n: Int, one: String, few: String, many: String): String = plural(n.toLong(), one, few, many)
}
