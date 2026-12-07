package ai.nova.core.nlp

/**
 * Приводит надиктованный текст в читаемый вид.
 *
 * Распознавание речи (и системное, и офлайн-Vosk) часто отдаёт «сплошной» текст: без заглавных букв,
 * точек и абзацев. Здесь мы, не меняя смысл и не переписывая слова:
 *  - ставим границы предложений по естественным зачинам («потом», «кстати», «во-первых»…);
 *  - поднимаем регистр в начале предложений и ставим точку в конце;
 *  - добавляем запятую после вводных слов («кстати, …», «например, …») и с двух сторон,
 *    если вводное слово стоит в середине («…, например, …»);
 *  - отделяем запятой придаточное: «думаю, что…», «не пойду, потому что…», дом, который…;
 *  - убираем заикание распознавания («я я думаю», «ээ», «мм») и рвём совсем длинные фразы;
 *  - разбиваем длинный текст на абзацы.
 *
 * Всё офлайн и детерминированно — текст пользователя никуда не отправляется.
 * Уже расставленные знаки препинания сохраняются: формат только дополняет текст.
 */
object DictationText {

    /** Длиннее этого — текст делим на абзацы по [PARAGRAPH_SIZE] предложений. */
    private const val PARAGRAPH_MIN_SENTENCES = 4

    /** Длиннее этого предложение без знаков рвём на части: читать «кирпич» из 30 слов невозможно. */
    private const val LONG_SENTENCE_WORDS = 26

    /** Меньше этого числа слов «сырой» текст не трогаем: короткая фраза и так читается. */
    private const val MIN_RAW_WORDS = 12
    private const val PARAGRAPH_SIZE = 3

    /** Зачины, после которых почти наверняка начинается новое предложение (даже без точки). */
    private val STRONG_STARTS: List<List<String>> = listOf(
        listOf("а", "еще"), listOf("а", "ещё"), listOf("кроме", "того"), listOf("после", "этого"),
        listOf("к", "тому", "же"), listOf("в", "общем"), listOf("в", "итоге"), listOf("таким", "образом"),
        listOf("с", "другой", "стороны"), listOf("во-первых"), listOf("во", "первых"),
        listOf("во-вторых"), listOf("во", "вторых"), listOf("в-третьих"), listOf("в", "третьих"),
    )

    /**
     * Более слабые зачины: они часто стоят и в середине фразы («я потом пойду»),
     * поэтому режем по ним только достаточно длинное предложение.
     */
    private val WEAK_STARTS: List<List<String>> = listOf(
        listOf("потом"), listOf("затем"), listOf("далее"), listOf("кстати"), listOf("теперь"),
        listOf("дальше"), listOf("поэтому"), listOf("короче"), listOf("значит"), listOf("например"),
    )

    /** Зачины, которые в устной речи почти всегда открывают новую мысль — даже внутри длинной фразы. */
    private val THOUGHT_STARTS: List<List<String>> = listOf(
        listOf("и", "вот"), listOf("а", "вот"), listOf("так", "вот"), listOf("вот"), listOf("причем"),
        listOf("причём"), listOf("однако"), listOf("итак"), listOf("словом"), listOf("в", "целом"),
        listOf("при", "этом"), listOf("теперь", "про"), listOf("еще"), listOf("ещё"),
    )

    /** Союзы и союзные слова: перед ними фразу не рвём — иначе получится «…и. Потом…». */
    private val BINDERS = setOf("и", "а", "но", "да", "или", "что", "чтобы", "когда", "если", "как", "хотя", "пока", "потому")

    /** Вводные слова: после них нужна запятая. */
    private val INTRO = Regex(
        """^(во[- ]первых|во[- ]вторых|в[- ]третьих|кстати|например|короче|значит|кроме того|к тому же|таким образом|с другой стороны|в общем|в итоге|пожалуйста|извини|прости|спасибо)\s+""",
        RegexOption.IGNORE_CASE,
    )

    /** Союзы и союзные слова, перед которыми в середине фразы нужна запятая: «думаю, что…». */
    private val COMMA_BEFORE = setOf(
        "что", "чтобы", "если", "когда", "который", "которая", "которое", "которые", "которых", "которым",
        "которой", "которого", "которому", "которыми", "куда", "откуда", "пока", "хотя", "зато", "чем",
        "поскольку", "если", "кем", "кому", "чей", "чья", "чьи",
    )

    /** Перед этими словами запятую не ставим: они служебные и стоят в начале придаточного. */
    private val NO_COMMA_AFTER = setOf("и", "а", "но", "да", "или", "не", "ни", "же", "ли", "ведь", "вот", "что", "как", "так")

    /** Вводные слова и обороты: выделяются запятыми с двух сторон, если стоят в середине фразы. */
    private val PARENTHETICAL: List<List<String>> = listOf(
        listOf("например"), listOf("кстати"), listOf("конечно"), listOf("наверное"), listOf("возможно"),
        listOf("кажется"), listOf("по-моему"), listOf("по", "моему"), listOf("к", "сожалению"), listOf("к", "счастью"),
        listOf("во-первых"), listOf("во", "первых"), listOf("во-вторых"), listOf("во", "вторых"),
        listOf("в-третьих"), listOf("в", "третьих"), listOf("впрочем"), listOf("итак"), listOf("словом"),
        listOf("одним", "словом"), listOf("честно", "говоря"), listOf("как", "правило"), listOf("в", "общем"),
        listOf("в", "итоге"), listOf("кроме", "того"), listOf("к", "тому", "же"), listOf("таким", "образом"),
        listOf("с", "другой", "стороны"), listOf("короче"), listOf("правда"),
    )

    /** Заикание распознавания: «ээ», «эм», «мм» — это не слова. */
    private val HESITATION = Regex("""^(?:э{1,4}|эм{1,3}|мм{1,3}|м{1,2}|а{2,4}|ээм)$""", RegexOption.IGNORE_CASE)

    /**
     * Частые ошибки распознавания речи: слова, которые модель слышит «как слышит».
     * Правим только точные совпадения — остальные слова не трогаем.
     */
    private val FIXUPS = mapOf(
        "вообщем" to "вообще", "ваще" to "вообще", "кароче" to "короче", "корочи" to "короче",
        "исчо" to "ещё", "ищо" to "ещё", "щас" to "сейчас", "тока" to "только", "че" to "что",
        "ниче" to "ничего", "чево" to "чего", "ево" to "его", "канеш" to "конечно", "конеш" to "конечно",
        "пасибо" to "спасибо", "пожалуста" to "пожалуйста", "пожалусто" to "пожалуйста",
        "здраствуй" to "здравствуй", "здраствуйте" to "здравствуйте", "извени" to "извини",
        "прийду" to "приду", "прийдёт" to "придёт", "прийдет" to "придет", "ихний" to "их",
        "ложить" to "класть", "покласть" to "положить", "хотим" to "хотим", "нету" to "нет",
    )

    /** Время в два слова: «в 7 30» — это «в 7:30». */
    private val SPOKEN_TIME = Regex("""(?<![\p{L}\d])(в|к|до|после|около)\s+(\d{1,2})\s+(\d{2})(?!\d)""", RegexOption.IGNORE_CASE)

    /** Обращение в начале фразы: «Нова, …». */
    private val ADDRESS = Regex("""^(Нова)\s+(?!,)""")

    private val SENTENCE_END = Regex("""(?<=[.!?…])\s+""")
    private val SPACE_BEFORE_PUNCT = Regex("""\s+([,.;:!?…])""")
    private val MULTI_SPACE = Regex("""\s+""")

    /**
     * Форматирует надиктованный текст. Пустая строка → пустая строка.
     * Идемпотентно: повторный вызов уже отформатированный текст не меняет.
     */
    fun format(raw: String): String {
        val base = clean(raw)
        if (base.isEmpty()) return ""
        val sentences = base.split(SENTENCE_END)
            .flatMap { splitByStarts(it.trim()) }
            .flatMap { splitLong(it) }
            .map { it.trim().trim(',', ';', ':') }
            .filter { it.isNotEmpty() }
            .map { sentence(it) }
        if (sentences.isEmpty()) return ""
        return paragraphs(sentences).joinToString("\n\n") { it.joinToString(" ") }
    }

    /** Пробелы, запятые, заикание и повторы — до расстановки знаков. */
    private fun clean(raw: String): String {
        val base = raw.replace(MULTI_SPACE, " ").replace(SPACE_BEFORE_PUNCT, "$1").trim()
        if (base.isEmpty()) return ""
        val words = ArrayList<String>()
        for (w in base.split(' ')) {
            if (w.isEmpty()) continue
            if (HESITATION.matches(w.trim(',', '.', '!', '?', '…'))) continue
            // «я я думаю» → «я думаю»: распознавание иногда повторяет слово на стыке фраз.
            val prev = words.lastOrNull()
            if (prev != null && prev.length <= 4 && w.length <= 4 && key(prev) == key(w) && key(w).isNotEmpty()) continue
            words += fix(w)
        }
        // «Ну, я пошёл» — «ну» в начале мысли только мешает.
        while (words.isNotEmpty() && key(words.first()) == "ну") words.removeAt(0)
        return SPOKEN_TIME.replace(words.joinToString(" ")) { "${it.groupValues[1]} ${it.groupValues[2]}:${it.groupValues[3]}" }
    }

    /** Правит слово по словарю частых ошибок распознавания, сохраняя регистр первой буквы. */
    private fun fix(word: String): String {
        val bare = word.trim(',', '.', '!', '?', '…', ';', ':')
        val tail = word.substring(bare.length)
        val k = RuTokenizer.normalize(bare)
        val fixed = FIXUPS[k] ?: if (k == "нова") "Нова" else return word
        val capitalized = bare.firstOrNull()?.isUpperCase() == true || k == "нова"
        val body = if (capitalized) fixed.replaceFirstChar { it.uppercase() } else fixed
        return body + tail
    }

    /** Совсем длинную фразу без знаков рвём по союзу или зачину — иначе её невозможно читать. */
    private fun splitLong(chunk: String): List<String> {
        val out = ArrayList<String>()
        var rest = chunk.trim()
        var guard = 0
        while (guard++ < 20) {
            val words = rest.split(' ')
            if (words.size <= LONG_SENTENCE_WORDS) break
            var cut = -1
            val from = words.size / 3
            val to = words.size - 4
            for (i in from..to) {
                val w = key(words[i])
                if (w in SPLIT_CONJUNCTIONS && wordCountBefore(words, i) >= 6) cut = i else if (markerAt(words, i, THOUGHT_STARTS) > 0) cut = i
            }
            if (cut <= 0) break
            out += words.subList(0, cut).joinToString(" ")
            rest = words.subList(cut, words.size).joinToString(" ")
        }
        out += rest
        return out
    }

    /** Сколько слов слева от позиции с момента последнего знака (для проверки, что кусок не обрезан). */
    private fun wordCountBefore(words: List<String>, at: Int): Int = at

    private val SPLIT_CONJUNCTIONS = setOf("потом", "затем", "далее", "потому", "поэтому", "но", "однако")

    /**
     * Мягкая правка текста, который пришёл не из диктовки: если это явно распознанная речь
     * (длинно, без единого знака препинания), приводим её в читаемый вид. Аккуратно: всё,
     * где знаки уже есть, не трогаем — там punctuation уже расставлена человеком или моделью.
     */
    fun polishRaw(text: String): String {
        val t = text.trim()
        if (t.length < 60) return text
        if (t.any { it in ".,!?;:" }) return text
        if (t.split(' ').count { it.isNotEmpty() } < MIN_RAW_WORDS) return text
        return format(t)
    }

    /**
     * Заголовок заметки: первое предложение, не длиннее [maxWords] слов.
     * Так заголовок остаётся коротким и узнаваемым, а весь текст — в самой заметке.
     */
    fun title(text: String, maxWords: Int = 6, maxChars: Int = 80): String {
        val firstLine = text.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty()
        val firstSentence = Regex("""(?<=[.!?…])\s+""").split(firstLine).firstOrNull().orEmpty()
        val words = firstSentence.split(' ').filter { it.isNotBlank() }
        val short = words.take(maxWords).joinToString(" ")
            .trimEnd(',', '.', ':', ';', '!', '?', '…')
            .take(maxChars)
            .trimEnd()
        return short.ifEmpty { text.take(maxChars) }
    }

    /** Рвёт кусок на предложения по зачинам; уже имеющиеся точки не трогает. */
    private fun splitByStarts(chunk: String): List<String> {
        if (chunk.isEmpty()) return emptyList()
        if (chunk.last() in ".!?…") return listOf(chunk)
        val words = chunk.split(' ')
        val out = ArrayList<String>()
        var start = 0
        var i = 0
        while (i < words.size) {
            val strong = markerAt(words, i, STRONG_STARTS)
            val weak = if (strong == 0) markerAt(words, i, WEAK_STARTS) else 0
            val len = if (strong > 0) strong else weak
            val enoughBefore = i - start >= if (strong > 0) 3 else 4
            val enoughAfter = words.size - i >= 2
            val binds = i > 0 && key(words[i - 1]) in BINDERS
            if (len > 0 && i > start && enoughBefore && enoughAfter && !binds) {
                out += words.subList(start, i).joinToString(" ")
                start = i
                i += len
            } else {
                i++
            }
        }
        out += words.subList(start, words.size).joinToString(" ")
        return out
    }

    /** Длина совпавшего зачина в словах или 0. */
    private fun markerAt(words: List<String>, at: Int, markers: List<List<String>>): Int {
        if (at >= words.size) return 0
        return markers.maxOfOrNull { m ->
            if (at + m.size <= words.size && m.indices.all { key(words[at + it]) == m[it] }) m.size else 0
        } ?: 0
    }

    private fun key(word: String) = RuTokenizer.normalize(word).trim('.', ',', '!', '?', '…', ';', ':', '«', '»', '"')

    /** Регистр, запятые внутри фразы и точка в конце. */
    private fun sentence(raw: String): String {
        var s = raw.trim()
        if (s.isEmpty()) return s
        s = INTRO.replace(s) { m -> m.value.trimEnd() + ", " }.trimEnd()
        s = commas(s)
        s = s.replaceFirstChar { it.uppercase() }
        // Обращение к Нове: «Нова, напомни…».
        s = ADDRESS.replace(s) { m -> m.groupValues[1] + ", " }
        if (s.last() !in ".!?…") s += "."
        return s
    }

    /**
     * Запятые внутри фразы: перед придаточным («думаю, что…»), вокруг вводных слов
     * («…, например, …») и перед «потому что». Уже стоящие знаки не трогаем.
     */
    private fun commas(text: String): String {
        val words = text.split(' ').toMutableList()
        val out = ArrayList<String>(words.size + 8)
        var i = 0
        while (i < words.size) {
            val word = words[i]
            val norm = key(word)
            val prev = out.lastOrNull()
            val prevNorm = prev?.let(::key).orEmpty()
            val prevPunct = prev == null || prev.last() in ",.;:!?…—(«\"-"
            val atStart = out.isEmpty()

            // Вводный оборот: запятая перед ним и после него.
            val intro = markerAt(words, i, PARENTHETICAL)
            val subordinate = norm in COMMA_BEFORE && prevNorm !in NO_COMMA_AFTER && prevNorm != "потому"
            val because = norm == "потому" && i + 1 < words.size && key(words[i + 1]) == "что"

            if (!atStart && !prevPunct && (intro > 0 || subordinate || because) && prevNorm != ",") {
                out[out.size - 1] = prev!!.trimEnd(',') + ","
            }
            out += word
            if (intro > 0) {
                val lastWord = words.getOrNull(i + intro - 1).orEmpty()
                val next = words.getOrNull(i + intro)
                if (next != null && next.last() !in ",.;:!?…" && !lastWord.endsWith(",")) {
                    out[i + intro - 1] = lastWord + "," // «например, яблоки»
                }
            }
            i += 1
        }
        return out.joinToString(" ").replace(Regex(""",\s*,"""), ",").replace(MULTI_SPACE, " ").trim()
    }

    private fun paragraphs(sentences: List<String>): List<List<String>> {
        if (sentences.size < PARAGRAPH_MIN_SENTENCES) return listOf(sentences)
        val out = ArrayList<MutableList<String>>()
        var current = ArrayList<String>()
        for (s in sentences) {
            // «Дальше», «теперь про…», «ещё одно» — начало новой мысли.
            val newTopic = current.isNotEmpty() && TOPIC_START.containsMatchIn(s)
            if (current.isNotEmpty() && (newTopic || current.size >= PARAGRAPH_SIZE)) {
                out += current
                current = ArrayList()
            }
            current += s
        }
        if (current.isNotEmpty()) out += current
        return out
    }

    private val TOPIC_START = Regex(
        """^(Теперь|Дальше|Далее|Насч[её]т|По поводу|Ещ[её] одно|Вторая мысль|И ещ[её])\b""",
        RegexOption.IGNORE_CASE,
    )
}
