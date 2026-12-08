package ai.nova.core.assistant

import ai.nova.core.nlp.WakeWordMatcher

/**
 * Обращение к Нове в начале фразы: «Нова, напомни…», «поставь, Нова, задачу…».
 *
 * Офлайн-распознаватель не знает слова «Нова» и пишет похожее настоящее слово — «ноль», «ну ли», «нава».
 * Такие ослышки убираем только перед командой: «ноль градусов на улице» — это про погоду, а не обращение.
 */
internal object WakeWordCleanup {

    /** Убирает обращение «Нова, …» из начала текстовой команды. */
    fun strip(input: String, name: String): String {
        val trimmed = misheardName(input.trim(), name)
        // Одно имя без команды («Нова») — приглашение слушать, а не фраза: отвечаем «Слушаю!».
        // А «Привет, Нова» — уже разговор, его отдаём дальше по обработке.
        WakeWordMatcher(name, threshold = 0.85).match(trimmed)?.let { m ->
            val rest = m.command.split(Regex("""\s+""")).filter { w -> w.isNotBlank() && ai.nova.core.nlp.RuTokenizer.normalize(w) !in MISHEARD_NOVA }
            if (rest.isEmpty()) return ""
            if (m.command.isNotBlank()) return m.command
        }
        // Распознаватель пишет имя по-разному («Ноль», «Нава»). Мягче сравниваем, если дальше идёт команда.
        WakeWordMatcher(name, threshold = 0.7).match(trimmed)?.let { m ->
            val first = ai.nova.core.nlp.RuTokenizer.normalize(m.command.substringBefore(' ').trim(',', '.'))
            if (first in COMMAND_WORDS || first.endsWith("ть") && first.length >= 5) return m.command
        }
        // «поставь, Нова, задачу…», «напомни мне, Нова, …», «…, Нова»
        val strict = WakeWordMatcher(name, threshold = 0.85)
        val cut = Regex(""",\s*([\p{L}-]+)\s*(?:,|$)""").findAll(trimmed).firstOrNull { strict.similarity(ai.nova.core.nlp.RuTokenizer.normalize(it.groupValues[1])) >= 0.85 }
        if (cut != null) {
            val joined = trimmed.substring(0, cut.range.first) + " " + trimmed.substring(cut.range.last + 1)
            return joined.replace(Regex("""\s{2,}"""), " ").trim().trim(',').trim()
        }
        return trimmed
    }

    /**
     * Офлайн-распознаватель не знает слова «Нова» и пишет вместо него похожее настоящее слово:
     * «ноль», «ну ли», «нова». В начале фразы перед командой это обращение — убираем,
     * иначе в задаче или напоминании появляется «Ноль …» или «00 …».
     */
    private fun misheardName(text: String, name: String): String {
        val novaLike = WakeWordMatcher(name, threshold = 0.85).similarity("нова") >= 0.85
        if (!novaLike) return text
        val words = text.split(Regex("""\s+""")).filter { it.isNotEmpty() }
        fun norm(i: Int) = words.getOrNull(i)?.let { ai.nova.core.nlp.RuTokenizer.normalize(it.trim(',', '.', '!', ':', '-', '—')) }
        var skip = 0
        while (skip < 2) {
            val w = norm(skip) ?: break
            val pair = norm(skip + 1)?.let { "$w $it" }
            when {
                pair != null && pair in MISHEARD_PAIRS -> skip += 2
                w in MISHEARD_NOVA -> skip += 1
                else -> break
            }
        }
        if (skip == 0) return text
        val next = norm(skip) ?: return text
        val command = next in COMMAND_WORDS || next in EXTRA_COMMAND_WORDS || (next.endsWith("ть") && next.length >= 5)
        return if (command) words.drop(skip).joinToString(" ") else text
    }

    internal val MISHEARD_NOVA = setOf(
        "ноль", "ноли", "ноле", "нолик", "нолли", "нова", "ново", "нава", "нову", "нуль",
    )
    internal val MISHEARD_PAIRS = setOf("ну ли", "но ли", "ноль ноль", "ну ль", "но ль")
    internal val EXTRA_COMMAND_WORDS = setOf(
        "купи", "засеки", "посчитай", "давай", "привет", "как", "отмени", "перенеси", "убери", "кто", "почему", "зачем", "можешь",
        "помоги", "сделай", "спой", "переключи", "поставить", "пожалуйста", "слушай", "скажи", "покажи", "надо", "нужно",
        "потратила", "потратил", "заплатила", "заплатил", "купила", "купил", "доброе", "спокойной", "итоги", "погода", "курс", "новости",
    )

    internal val COMMAND_WORDS = setOf(
        "добавь", "поставь", "заведи", "создай", "запиши", "напомни", "найди", "покажи", "удали", "отметь", "запомни",
        "сохрани", "внеси", "запланируй", "позвони", "напиши", "открой", "включи", "выключи", "сделай", "скажи", "расскажи",
        "сколько", "какая", "какой", "какие", "что", "когда", "где", "мне", "у", "разбуди", "переведи", "стоп", "задача", "задачу",
    )
}
