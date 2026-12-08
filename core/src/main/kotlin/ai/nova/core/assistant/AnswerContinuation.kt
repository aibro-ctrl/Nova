package ai.nova.core.assistant

/**
 * Ответ, который не влез в лимит модели, обрывается на полуслове: всё найденное терялось.
 * Здесь решаем, обрезан ли ответ и как попросить продолжение.
 */
object AnswerContinuation {
    /** Сколько раз можно дописать ответ: дальше это уже не ответ, а поток. */
    const val ROUNDS = 2

    private val reasons = setOf("length", "max_tokens", "max_completion_tokens", "maxtokens", "token_limit")

    /** Провайдер сообщил, что упёрся в лимит: OpenAI — «length», Claude — «max_tokens». */
    fun truncated(stopReason: String?): Boolean =
        stopReason?.trim()?.lowercase()?.replace('-', '_') in reasons

    /** Просьба дописать. Слово «продолжи» модели понятнее, чем «тебя обрезало». */
    const val ASK = "Продолжи ответ ровно с того места, где остановился. Не повторяй уже сказанное, не начинай заново."

    /**
     * Склеить части. Модель часто начинает продолжение с того же слова, на котором оборвалась, —
     * такой повтор убираем, иначе в тексте будет «делать делать».
     */
    fun join(head: String, tail: String): String {
        val h = head.trimEnd()
        if (h.isEmpty()) return tail.trim()
        if (tail.isBlank()) return h
        // Перенос строки сохраняем: продолжение списка должно остаться списком. Смотрим на исходный
        // хвост — trimStart() его бы съел.
        val newLine = tail.startsWith("\n") || tail.startsWith("\r\n")
        var t = tail.trimStart()
        val lastWord = h.substringAfterLast(' ')
        val firstWord = t.substringBefore(' ')
        if (lastWord.isNotEmpty() && firstWord.equals(lastWord, ignoreCase = true)) {
            t = t.removePrefix(firstWord).trimStart()
        }
        if (t.isEmpty()) return h
        return if (newLine) "$h\n$t" else "$h $t"
    }
}
