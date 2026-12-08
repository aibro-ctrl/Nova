package ai.nova.desktop.voice

import ai.nova.core.nlp.RuTokenizer

/**
 * Слова, которые останавливают Нова, — те же, что на телефоне.
 *
 * На телефоне их ловит отдельный распознаватель с маленькой грамматикой. На компьютере микрофон
 * один, а во время ответа он свободен, поэтому «стоп» ищется тем же распознавателем речи, что и
 * остальное, — но только на этих словах: всё прочее во время ответа игнорируется.
 */
object StopWords {
    private val PHRASES = setOf(
        "стоп", "стой", "хватит", "замолчи", "замолчи пожалуйста", "тихо", "остановись", "прекрати", "перестань", "молчи",
        "стоп стоп", "всё стоп", "все стоп", "нова стоп", "стоп нова", "хватит говорить",
    )

    private val SINGLE = setOf("стоп", "стой", "хватит", "замолчи", "тихо", "молчи", "прекрати", "перестань", "остановись")

    /** Фраза целиком — просьба остановиться; имя ассистента и «пожалуйста» не мешают. */
    fun isStop(text: String, name: String = "нова"): Boolean {
        val words = words(text, name)
        if (words.isEmpty()) return false
        return words.joinToString(" ") in PHRASES || words.all { it in SINGLE }
    }

    /**
     * Просьба остановиться прозвучала в конце фразы: «нова, всё стоп», «…хватит».
     * Распознаватель копит слова кусками, поэтому конец фразы проверяем отдельно.
     */
    fun endsWithStop(text: String, name: String = "нова"): Boolean {
        val words = words(text, name)
        if (words.isEmpty()) return false
        return words.takeLast(2).joinToString(" ") in PHRASES || words.last() in SINGLE
    }

    fun matches(text: String, name: String = "нова"): Boolean = isStop(text, name) || endsWithStop(text, name)

    private fun words(text: String, name: String): List<String> {
        val skip = setOf(RuTokenizer.normalize(name).trim().ifBlank { "нова" }, "нова", "пожалуйста")
        return RuTokenizer.normalize(text).split(' ', ',', '.', '!', '?').map { it.trim() }.filter { it.isNotEmpty() && it !in skip }
    }
}
