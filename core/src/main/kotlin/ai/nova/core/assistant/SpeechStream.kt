package ai.nova.core.assistant

/**
 * Режет готовый ответ на фразы, чтобы озвучка начиналась с первой законченной,
 * а не после синтеза всего текста. Нужна там, где ответ приходит целиком (компьютер),
 * и как общий предохранитель для длинных ответов.
 *
 * Правила простые и предсказуемые: делим по «.», «!», «?», «…», не рвём дробные числа и время,
 * слишком длинную фразу дорезаем по запятой, а потом по словам — чтобы синтез не молчал секундами.
 */
object SpeechStream {

    /** Больше этого — фразу режем дальше: синтезатор на длинном куске отвечает слишком поздно. */
    private const val MAX_CHARS = 220
    /** Первую фразу короче этого не дробим: короткая вводная часть не стоит разрыва интонации. */
    private const val FIRST_CLAUSE_AFTER = 80
    /** Самая короткая вводная часть, которую уже можно произнести отдельно. */
    private const val FIRST_CLAUSE_MIN = 24

    /**
     * [allowFirstClause] — не ждать точки в длинной первой фразе: начать озвучку уже на запятой
     * или тире. На компьютере ответ приходит целиком, но синтез длинного куска всё равно
     * задерживает первые слова, а короткая вводная часть звучит на секунду раньше.
     */
    fun sentences(text: String, allowFirstClause: Boolean = false): List<String> {
        val parts = splitSentences(text)
        if (!allowFirstClause || parts.isEmpty()) return parts
        val first = parts.first()
        if (first.length <= FIRST_CLAUSE_AFTER) return parts
        val cut = firstClauseEnd(first)
        if (cut <= 0) return parts
        val head = first.take(cut + 1).trim()
        val tail = first.substring(cut + 1).trim()
        if (head.isEmpty() || tail.isEmpty()) return parts
        return listOf(head, tail) + parts.drop(1)
    }

    private fun splitSentences(text: String): List<String> {
        val out = ArrayList<String>()
        val buffer = StringBuilder()
        var i = 0
        while (i < text.length) {
            val c = text[i]
            buffer.append(c)
            val end = c == '.' || c == '!' || c == '?' || c == '…'
            if (end) {
                val decimal = c == '.' && i > 0 && text[i - 1].isDigit() && i + 1 < text.length && text[i + 1].isDigit()
                val stops = i + 1 >= text.length || text[i + 1].isWhitespace()
                if (!decimal && stops) {
                    flush(buffer, out)
                }
            }
            i++
        }
        flush(buffer, out)
        return out
    }

    /** Индекс запятой или тире, где кончается осмысленная вводная часть длинной фразы. */
    private fun firstClauseEnd(text: String): Int {
        for (i in text.indices) {
            val c = text[i]
            if (c != ',' && c != ':' && c != ';' && c != '—' && c != '–') continue
            if (i + 1 >= text.length || !text[i + 1].isWhitespace()) continue
            val head = text.substring(0, i + 1)
            if (head.length >= FIRST_CLAUSE_MIN && head.count { it == ' ' } >= 3) return i
        }
        return -1
    }

    private fun flush(buffer: StringBuilder, out: MutableList<String>) {
        val chunk = buffer.toString().trim()
        buffer.setLength(0)
        if (chunk.isEmpty() || chunk.none(Char::isLetterOrDigit)) return
        if (chunk.length <= MAX_CHARS) { out += chunk; return }
        // Длинную фразу делим по запятым, а если их нет — по словам.
        var rest = chunk
        while (rest.length > MAX_CHARS) {
            val window = rest.take(MAX_CHARS)
            val cut = window.lastIndexOf(',').takeIf { it > MAX_CHARS / 3 }
                ?: window.lastIndexOf(' ').takeIf { it > MAX_CHARS / 3 }
            if (cut == null) break
            out += rest.take(cut + 1).trim()
            rest = rest.substring(cut + 1).trim()
        }
        if (rest.isNotEmpty()) out += rest
    }
}
