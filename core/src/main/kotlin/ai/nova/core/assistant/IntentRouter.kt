package ai.nova.core.assistant

import ai.nova.core.nlp.RuTokenizer

/**
 * Второй этап обработки фразы — понять, что от Новы хотят.
 *
 * Здесь только чтение текста: вопрос это или просьба действия, не пора ли проверить в интернете,
 * не отказалась ли модель отвечать, не просит ли она поиск. Ничего не выполняется и не запоминается,
 * поэтому все правила этапа проверяются на одних лишь фразах.
 */
internal object IntentRouter {

/**
 * Человек прямо просит проверить: «поищи в интернете», «исследуй». Тогда не ждём решения модели,
 * а сразу приносим материалы — он этого и хотел. В режиме «без интернета» просьба игнорируется.
 */
fun wantsResearch(
    text: String,
    cfg: AssistantSettings,
    intent: ai.nova.core.nlp.QueryIntent? = null,
): Boolean {
    if (cfg.webMode == ai.nova.core.web.WebMode.OFF) return false
    if (cfg.webMode == ai.nova.core.web.WebMode.RESEARCH) return true
    val t = RuTokenizer.normalize(text)
    // Прямая просьба и вопросы, где ответ по памяти устарел в любом случае: версии, курсы, цены,
    // расписания, новости, «последняя», «сейчас». Остальное модель отвечает сама.
    // Даты встроенная модель путает («10 ноября 2022» вместо 5 октября 2021), а проверяемая
    // дата стоит одного поиска: ошибка в годе хуже, чем лишние секунды ожидания.
    // Перечень по памяти не собрать: модель называет первое, что вспомнит, и путает эпохи
    // («легионы» у неё то римские, то китайские). Страницы поиска дают настоящие названия.
    val stale = intent != null && (
        intent.fresh && intent.shape.asksForFact ||
            intent.shape == ai.nova.core.nlp.AnswerShape.DATE ||
            intent.shape == ai.nova.core.nlp.AnswerShape.LIST
        )
    return RESEARCH_HINT.containsMatchIn(t) || FRESH_FACTS.containsMatchIn(t) || stale
}

/**
 * Служебные пометки поиска в ответе модели, в том числе жирным шрифтом:
 * «**Поиск:** "запрос"», «**Поиск: анализ данных.**». Маленькая модель рисует их как подзаголовки,
 * а человеку они не нужны: это не часть ответа.
 */
private val MARKDOWN_SEARCH = Regex(
    """(?iu)\*{1,2}\s*(?:поиск|search)\s*[:：]\s*[^*\n]{0,140}?\*{1,2}\s*(?:["«“][^"»”\n]{2,140}["»”]\s*)?""",
)

/** Служебная строка поиска целиком — до конца строки, чтобы обрывок запроса не попал в ответ. */
private val SEARCH_TAIL = Regex("""(?iu)(?:^|[ \t])\[?\*{0,2}(?:поиск|search)\*{0,2}\s*[:：][^\n]*""")

/**
 * Человек прямо попросил искать: «поищи в интернете», «исследуй» или включён режим проверки.
 * Встроенная модель на телефоне отвечает сама, и поиск до ответа запускаем только по такой просьбе —
 * иначе каждый вопрос о мире начинался бы с ожидания сети.
 */
fun explicitResearch(text: String, cfg: AssistantSettings): Boolean {
    if (cfg.webMode == ai.nova.core.web.WebMode.OFF) return false
    if (cfg.webMode == ai.nova.core.web.WebMode.RESEARCH) return true
    return RESEARCH_HINT.containsMatchIn(RuTokenizer.normalize(text))
}

/** Ответ без служебной строки «ПОИСК: …»: если кроме неё ничего нет — null, ответа нет. */
fun stripSearchRequest(answer: String?): String? =
    answer?.let {
        val cleaned = SEARCH_TAIL.replace(MARKDOWN_SEARCH.replace(it, " "), " ")
        cleaned.replace(Regex("""[ \t]+([,.;:!?])"""), "$1")
            .replace(Regex("""[ \t]{2,}"""), " ")
            .trim()
            .takeIf { s -> s.isNotEmpty() }
    }

/** Модель просит поиск строкой «ПОИСК: запрос» — это её собственное решение, а не список слов. */
fun searchRequest(answer: String?): String? {
    val text = answer?.trim().orEmpty()
    if (text.isEmpty()) return null
    return SEARCH_REQUEST.find(text)?.groupValues?.get(1)?.trim()?.takeIf { it.length in 2..120 }
}

/**
 * Запрос в интернет из просьбы модели. «ПОИСК: рыбалка, щука, вода, приманка, глубина» — это список
 * слов, а не запрос: по нему находится статья «Рыбалка». Такой список заменяем самим вопросом.
 */
fun searchQuery(asked: String, question: String): String {
    val words = asked.split(',', ';', '·').map { it.trim() }.filter { it.isNotEmpty() }
    return if (words.size >= 3) question else asked
}

/** Ответ и правда перечень: две строки и больше начинаются с маркера пункта. */
fun hasListItems(reply: String): Boolean = reply.lineSequence()
    .map { it.trim() }
    .count { it.startsWith("•") || it.startsWith("- ") || it.startsWith("* ") || NUMBERED_LINE.containsMatchIn(it) } >= 2

/**
 * Просьба модели о поиске говорит о другом предмете: в ней есть слово, которого нет в вопросе.
 * «Warhammer 40 000 лояльные легионы» против «какие легионы лояльны императору» — другой предмет,
 * а «какие легионы лояльны императору» против того же вопроса — тот же.
 */
fun anotherTopic(asked: String, question: String): Boolean {
    val known = RuTokenizer.normalize(question).split(' ').filter { it.length >= 4 }.toSet()
    val fresh = RuTokenizer.normalize(asked).split(' ').filter { it.length >= 4 && it !in known }
    return fresh.size >= 1
}

/** Модель вместо ответа сказала, что не знает: повод сходить в интернет, а не готовый ответ. */
fun looksUnsure(reply: String): Boolean {
    if (reply.length > 260) return false
    val r = RuTokenizer.normalize(reply)
    return UNSURE.containsMatchIn(r)
}

/** Честная пометка, если проверить в интернете не удалось: ответ остаётся, но без проверки. */
fun unverifiedNote(answer: String, found: ai.nova.core.web.ResearchManager.Research?): String {
    if (found == null || found.sources.isNotEmpty()) return answer
    if (answer.isBlank() || answer.contains(NOT_VERIFIED)) return answer
    return "$answer $NOT_VERIFIED"
}

/** Вопрос о мире, а не команда и не вопрос о своих записях. */
fun looksLikeWorldQuestion(text: String): Boolean {
    val t = ai.nova.core.nlp.RuTokenizer.normalize(text)
    if (t.isEmpty() || t.length > 200) return false
    if (COMMAND_VERB.containsMatchIn(t)) return false
    if (PERSONAL_TOPIC.containsMatchIn(t)) return false
    if (text.trim().endsWith("?") || QUESTION_WORD.containsMatchIn(t) || QUESTION_INSIDE.containsMatchIn(t)) return true
    // «Назови все легионы», «сравни Москву и Питер» — просьба о знаниях, а не команда телефону.
    if (ASK_FOR_KNOWLEDGE.containsMatchIn(t)) return true
    // «игра года 2026» без вопросительного слова — всё равно фактический вопрос: год выдаёт запрос о событии.
    return YEAR_IN_TEXT.containsMatchIn(t) && t.any { it == ' ' }
}

/**
 * Похоже на просьбу что-то сделать, а не на вопрос: «надо не забыть позвонить маме».
 * Влияет только на порядок попыток (команда, потом разговор) и никогда не отменяет ответ модели.
 */
fun looksLikeActionRequest(text: String): Boolean {
    if (text.trim().endsWith("?")) return false
    val t = ai.nova.core.nlp.RuTokenizer.normalize(text)
    return COMMAND_VERB.containsMatchIn(t) || ACTION_INTENT.containsMatchIn(t)
}

/** Модель вместо ответа сказала, что не поняла фразу. */
fun looksLikeRefusal(reply: String): Boolean {
    if (reply.isBlank()) return true
    val r = RuTokenizer.normalize(reply).trim()
    return Regex(
        """^(?:не\s+понял\w*|не\s+понимаю|не\s+могу\s+(?:понять|ответить|выполнить)|не\s+удалось|извините[,\s]+не\s+понял\w*|я\s+не\s+понял\w*)""",
    ).containsMatchIn(r)
}

/** «найди рецепт борща» → «дай рецепт борща»: так фразу понимает кухня, а не поиск по записям. */
fun canonicalRecipe(text: String): String = FIND_RECIPE.replace(text.trim()) { "дай рецепт " + it.groupValues[1] }

val FIND_RECIPE = Regex(
    """^(?:нова[,!]?\s*)?(?:найди|поищи|покажи|подбери|подскажи|дай)\s+(?:мне\s+)?рецепт\w*\s+(.+)$""",
    RegexOption.IGNORE_CASE,
)

/** Вопрос, ответ на который меняется каждый день: по памяти тут отвечать нельзя. */
val FRESH_FACTS = Regex(
    """(?iu)(?:последн(?:яя|ий|ее|ие)\s+(?:верси|обновлени|новост)|свеж(?:ая|ие|ую)\s+(?:верси|данн)|""" +
        """курс\s+(?:доллара|евро|валют|рубл|битко)|цены?\s+на|сколько\s+(?:сейчас\s+)?стоит|""" +
        """расписани|последние\s+новости|новости\s+за|кто\s+выиграл|счёт\s+матча|результат\s+матча)""",
)
/** Явная просьба проверить: поиск уместен сразу, не дожидаясь решения модели. */
val RESEARCH_HINT = Regex(
    """(?iu)(?:поищи|поискать|исследуй|изучи подробно|разберись подробно|проверь информацию|загугли|погугли|""" +
        """(?:найди|посмотри|проверь|глянь|поищи)\s+(?:это\s+)?в\s+(?:интернете|сети|гугле)|""" +
        """что пишут в интернете)""",
)
/**
 * «ПОИСК: запрос» — так модель сама просит свежие данные.
 *
 * В JVM флаг `(?i)` без `(?u)` не сворачивает регистр кириллицы, поэтому «ПОИСК:» иначе не ловился.
 */
val SEARCH_REQUEST = Regex("""(?imu)(?:^|\s)\[?поиск\s*[:：]\s*(.{2,120}?)\]?(?:\s|$|\.)""")
/** Строка перечня: «1.», «1)», «2 —». Модель нумерует пункты по-разному. */
val NUMBERED_LINE = Regex("""^\d{1,2}[.)]\s+""")
/** Модель не уверена — повод проверить в интернете. */
val UNSURE = Regex(
    """(?iu)(?:не\s+знаю|не\s+уверен\w*|не\s+могу\s+(?:ответить|сказать|подтвердить)|""" +
        """у\s+меня\s+нет\s+(?:информации|данных)|информации\s+(?:нет|не\s+хватает)|""" +
        """не\s+располагаю|мне\s+неизвестно|затрудняюсь\s+ответить)""",
)
/** Пометка к ответу, который не удалось проверить по интернету. */
const val NOT_VERIFIED = "Проверить в интернете сейчас не удалось, так что это без проверки."
/** Глагол действия: фраза остаётся командой, даже если начинается с «как» или кончается «?». */
val COMMAND_VERB = Regex(
    """(?:^|\s)(?:включи|включай|выключи|переключи|поставь|поставьте|включите|выключите|установи|скачай|открой|откройте|запусти|позвони|позвоните|напиши|напишите|отправь|прочитай|прочти|покажи|покажите|запиши|запишите|добавь|добавьте|напомни|напомните|купи|купите|удали|убери|отмени|найди|поищи|закажи|забронируй|создай|сделай|переведи|загугли|построй)(?:\s|$)""",
)
/** Просьба о знаниях: «назови», «перечисли», «сравни», «опиши». */
val ASK_FOR_KNOWLEDGE = Regex(
    """(?:^|\s)(?:назови|назовите|перечисли|перечислите|сравни|сравните|опиши|опишите|объясни|объясните)(?:\s|$)""",
)
/** «Надо», «пора», «не забыть» — человек просит действие, даже без глагола команды. */
val ACTION_INTENT = Regex(
    """(?:^|\s)(?:надо|нужно|пора|хочу|хотел\w*|не\s+забуд\w*|не\s+забыть|купить|позвонить|напомнить|сохрани|запиши|добавь)(?:\s|$)""",
)
/** Вопрос о своих записях, деньгах и устройстве: там интернет не нужен. */
val PERSONAL_TOPIC = Regex(
    """(?:^|\s)(?:у меня|у тебя|мне|меня|мной|мо[йяеюи]|моего|моей|моих|наш(?:а|и|е|его|ей|их)?|тво[йяеюи]|тебя|себя|я|таймер|будильник)(?:\s|$)|(?<![а-яё])(?:заряд|напомин|задач|заметк|расход|трат|потрат|покупк|сообщени|календар)""",
)
/** Вопросительный оборот внутри фразы: «метод помидора что это», «правила игры в шахматы». */
val QUESTION_INSIDE = Regex(
    """(?:^|\s)что\s+(?:это|такое)(?:\s|$)|(?:^|\s)правила\s+\S|(?:^|\s)(?:самый|самая|самое|самые)\s+\S""",
)
/** Год в фразе: «игра года 2026» — вопрос о событии, даже без вопросительного слова. */
val YEAR_IN_TEXT = Regex("""(?:^|[^\d])(?:19|20)\d{2}(?:[^\d]|$)""")
/** С какого слова начинается вопрос о мире. */
val QUESTION_WORD = Regex(
    """^(?:а\s+|и\s+|ну\s+)?(?:что|кто|как|какой|какая|какое|какие|каким|какую|чем|где|когда|почему|зачем|сколько|откуда|куда|чей|чь[яёи]|правда\s+ли|можно\s+ли|стоит\s+ли|есть\s+ли|бывает\s+ли|расскажи|расскажите|объясни|объясните|подскажи|подскажите|поясни|сам(?:ый|ая|ое|ые)|правила|инструкция|история|определение|биография|о\s*ч[её]м)(?:\s|$)""",
)
}
