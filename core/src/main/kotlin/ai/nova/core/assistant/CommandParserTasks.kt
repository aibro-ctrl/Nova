/** Разбор фраз про задачи и планы: постановка, перенос, выполнение и «что у меня на завтра». */

package ai.nova.core.assistant

import ai.nova.core.finance.PeriodPreset
import ai.nova.core.finance.ReportMode
import ai.nova.core.model.NoteKind
import ai.nova.core.model.RecordType
import ai.nova.core.model.Recurrence
import ai.nova.core.nlp.Calculator
import ai.nova.core.nlp.ExpenseCategories
import ai.nova.core.nlp.Money
import ai.nova.core.nlp.RuDateTimeParser
import ai.nova.core.nlp.RuTokenizer
import ai.nova.core.nlp.SmallTalk
import ai.nova.core.nlp.Rx
import ai.nova.core.nlp.Tok
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

fun LocalCommandParser.parseTaskQuery(n: String): AssistantAction? {
    if (Regex("""^(добавь|создай|запиши|внеси|поставь|заведи)\s""").containsMatchIn(n)) return null
    val hit = Regex("""(покажи|какие|мои|список|что у меня|что по|сколько( у меня)?|перечисли|выведи)\s.*(задач|дел\b|дела\b)|^(задачи|мои дела|список дел)$|^(?:просроченные|выполненные|невыполненные|активные|текущие|все|мои)\s+(?:задачи|дела)(?:\s+на\s+.+)?$""").containsMatchIn(n)
    if (!hit) return null
    val filter = when {
        n.contains("невыполн") -> TaskFilter.ACTIVE
        n.contains("просроч") || n.contains("не успел") -> TaskFilter.OVERDUE
        n.contains("сегодня") -> TaskFilter.TODAY
        n.contains("завтра") -> TaskFilter.TOMORROW
        n.contains("недел") -> TaskFilter.WEEK
        Regex("""(выполненн|сделанн|завершенн|готовые|закрыт)""").containsMatchIn(n) -> TaskFilter.COMPLETED
        Regex("""\bвсе\b""").containsMatchIn(n) -> TaskFilter.ALL
        else -> TaskFilter.ACTIVE
    }
    return AssistantAction.QueryTasks(filter)
}

/**
 * «Перенеси напоминание про мясо на 9 вечера», «сдвинь на час», «перенеси задачу купить молоко на завтра»,
 * «отложи на 10 минут». Без этого фраза превращалась в новое напоминание «Перенеси напоминание…».
 */
fun LocalCommandParser.parseReschedule(original: String, n: String, now: Instant, zone: ZoneId, today: LocalDate): AssistantAction? {
    val m = Regex("""^(?:пожалуйста\s+)?(?:перенеси|перенести|сдвинь|сдвинуть|передвинь|отодвинь|отложи)(?:те)?(?:\s+мне)?\s+(.+)$""").find(n) ?: return null
    val body = sub(original, m.groups[1]!!)
    val bn = m.groupValues[1]
    val isTask = Regex("""^(?:мою\s+|эту\s+)?(?:задач|дело(?:\s|$)|дела(?:\s|$))""").containsMatchIn(bn)
    val hasNoun = Regex("""^(?:мо[ёеию]\s+|эт\w+\s+)?(?:напоминани|задач|дело(?:\s|$)|дела(?:\s|$))""").containsMatchIn(bn)
    // «Отложи 5000 на отпуск» — накопления, а не перенос.
    if (Regex("""^отложи""").containsMatchIn(n) && !hasNoun && Regex("""\d""").containsMatchIn(bn) && !Regex("""(?:минут|час|дн|недел|сутк)""").containsMatchIn(bn)) return null
    val types = when { isTask -> setOf(RecordType.TASK); hasNoun -> setOf(RecordType.REMINDER); else -> setOf(RecordType.REMINDER, RecordType.TASK) }
    fun target(head: String): TargetRef {
        val q = head.trim(' ', ',', '«', '»', '"')
            .replace(Regex("""^(?:мо[ёеию]\s+|эт\w+\s+)?(?:напоминани\w*|задач\w*|дел[оа])\s*""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""^(?:про|о|об)\s+""", RegexOption.IGNORE_CASE), "")
            .trim()
        val pronoun = Regex("""^(?:его|ее|её|это|эту|этого)$""", RegexOption.IGNORE_CASE).matches(q)
        return TargetRef(null, if (q.isEmpty() || pronoun) null else q, types)
    }
    // Сдвиг на срок: «на час», «на полчаса», «на 10 минут», «на два дня». Разбираем как «через …».
    val tail = Regex("""^(.*?)\s*(?:^|\s)на\s+(.+)$""").find(body)
    if (tail != null) {
        val shifted = dates.parse("через " + tail.groupValues[2], today)
        val off = shifted.spec.offset
        if (off != null && shifted.spec.date == null && shifted.spec.time == null && shifted.remainder.isBlank() && !isTask) {
            return AssistantAction.RescheduleReminder(target(tail.groupValues[1]), shiftSeconds = off.seconds)
        }
    }
    // «Отложи 10 минут», «сдвинь полчаса» — без «на»: последнее напоминание на этот срок.
    if (tail == null && !isTask && !hasNoun && Regex("""^(?:\d+|полчаса|полтора|час|пару|пол\s?часа)\b""").containsMatchIn(bn)) {
        val bare = dates.parse("через $body", today)
        val off = bare.spec.offset
        if (off != null && bare.remainder.isBlank()) return AssistantAction.RescheduleReminder(TargetRef(null, null, types), shiftSeconds = off.seconds)
    }
    val parsed = dates.parse(body, today)
    val spec = parsed.spec
    if (spec.isEmpty) return null
    val head = parsed.remainder
    if (isTask) {
        if (spec.date == null && spec.time == null) return null
        return AssistantAction.RescheduleTask(target(head), spec.date, spec.time)
    }
    spec.offset?.let { off -> if (spec.date == null && spec.time == null) return AssistantAction.RescheduleReminder(target(head), triggerAt = now.plus(off)) }
    if (spec.date == null && spec.time == null) return null
    return AssistantAction.RescheduleReminder(target(head), date = spec.date, time = spec.time)
}

fun LocalCommandParser.parseCompleteTask(original: String, n: String): AssistantAction? {
    val patterns = listOf(
        Regex("""^(?:отметь|пометь|отметить|отмечай)\s+(?:задачу\s+)?(.+?)\s+(?:как\s+)?(?:выполненн\w*|сделанн\w*|готов\w*|завершенн\w*)$"""),
        Regex("""^(?:задача\s+)(.+?)\s+(?:выполнена|сделана|готова|завершена)$"""),
        Regex("""^(?:я\s+)?(?:сделал\w*|выполнил\w*|закончил\w*|доделал\w*|завершил\w*)\s+(?:задачу\s+)(.+)$"""),
        Regex("""^(?:вычеркни|закрой|заверши|отметь выполнение)\s+(?:задачу\s+)?(.+)$"""),
        Regex("""^(?:отметь|пометь)[,]?\s+что\s+(?:я\s+)?(?:уже\s+)?(.+)$"""),
        Regex("""^(.+?)\s*[—:-]\s*(?:готово|сделано|выполнено)$"""),
    )
    for (p in patterns) {
        val m = p.find(n) ?: continue
        val query = sub(original, m.groups[1]!!).trim('«', '»', '"', ' ')
        if (query.isEmpty()) continue
        return AssistantAction.CompleteTask(TargetRef(null, query, setOf(RecordType.TASK)))
    }
    return null
}

fun LocalCommandParser.parseTaskCreateExplicit(original: String, n: String, today: LocalDate): AssistantAction? {
    Regex("""^запланируй\s+(.+)$""").find(n)?.let { p ->
        if (!Regex("""^(?:задач|напомин|встреч|событ)""").containsMatchIn(p.groupValues[1])) return taskFrom(sub(original, p.groups[1]!!), today)
    }
    // «Задача купить молоко выполнена» — отметка, а не новая задача.
    if (Regex("""^(?:задача\s+)?.+\s(?:выполнена|сделана|готова|завершена)$""").containsMatchIn(n) && n.startsWith("задача ")) return null
    val m = Regex("""^(?:(?:мне\s+)?(?:надо|нужно)\s+)?(?:(?:добавь|добавить|создай|создать|запиши|записать|поставь|поставить|заведи|завести|внеси|сделай|запланируй)\s+)?(?:мне\s+)?(?:(?:новую\s+)?(?:задачу|задачку)|в\s+(?:мои\s+)?(?:задачи|задачки|задачу|планы|план)|в\s+список\s+задач|в\s+список\s+дел|в\s+(?:мои\s+)?дела|новая\s+задача|задача|в\s+туду|туду)[:,]?\s+(.+)$""").find(n) ?: return null
    // «задачи на завтра» / «задача на сегодня какая?» — это вопрос, а не создание
    if (Regex("""^(?:задачи|задача)\s""").containsMatchIn(n) && dates.parse(sub(original, m.groups[1]!!), today).remainder.isBlank()) return null
    return taskFrom(sub(original, m.groups[1]!!), today)
}

fun LocalCommandParser.parseTaskImplicit(original: String, n: String, now: Instant, zone: ZoneId, today: LocalDate): AssistantAction? {
    val m = Regex("""(?:^|\s)(?:мне\s+)?(?:надо|нужно|необходимо|следует|пора|не забыть|не забудь|запланируй|я должна|я должен|должна|должен)(?:\s+бы)?[,:]?\s+(.+)$""").find(n) ?: return null
    // Перед «надо» может стоять только время: «на выходных надо разобрать шкаф».
    var prefix = original.substring(0, m.range.first).trim()
    // «Дочь заболела, нужно купить лекарства» — вступление через запятую становится пояснением к задаче.
    var context = ""
    if (prefix.endsWith(",") && dates.parse(prefix, today).remainder.isNotBlank()) {
        context = prefix.trimEnd(',').trim().replaceFirstChar { it.uppercase() }
        prefix = ""
    }
    if (prefix.isNotEmpty() && dates.parse(prefix, today).remainder.isNotBlank()) return null
    val body = (prefix + " " + sub(original, m.groups[1]!!)).trim()
        .replace(Regex("""^(?:не забыть|не забудь)\s+""", RegexOption.IGNORE_CASE), "")
    val parsed = dates.parse(body, today)
    // С конкретным временем — это скорее напоминание: «не забыть в 18:00 забрать посылку».
    if (parsed.spec.time != null || parsed.spec.offset != null) {
        val trigger = dates.resolveTrigger(parsed.spec, now, zone)
        val text = parsed.remainder.trim(',', ' ').replaceFirstChar { it.uppercase() }
        if (trigger != null && trigger.isAfter(now) && text.isNotEmpty()) return AssistantAction.CreateReminder(text, trigger, dates.effectiveRecurrence(parsed.spec))
    }
    val task = taskFrom(body, today)
    return if (context.isNotEmpty() && task is AssistantAction.CreateTask) task.copy(details = context) else task
}

fun LocalCommandParser.taskFrom(raw: String, today: LocalDate): AssistantAction? {
    val parsed = dates.parse(raw, today)
    val rest = parsed.remainder.trim('«', '»', '"', ' ', ',').ifEmpty { return null }
    val title = ActionTitle.clean(rest).ifEmpty { return null }
    return AssistantAction.CreateTask(title, "", parsed.spec.date ?: parsed.spec.time?.let { today }, parsed.spec.time)
}

// --- Отмена и исправление ----------------------------------------------
fun LocalCommandParser.parseScheduledStatement(original: String, n: String, now: Instant, zone: ZoneId, today: LocalDate): AssistantAction? {
    if (original.trim().endsWith("?")) return null
    if (Regex("""^(что|где|когда|кто|какой|какая|какие|как|сколько|почему|зачем)\s""").containsMatchIn(n)) return null
    val parsed = dates.parse(original, today)
    if (parsed.spec.isEmpty) return null
    val text = parsed.remainder
        .replace(Regex("""^(?:у меня|у нас|мне|я|нам)\s+(?:будет\s+|есть\s+)?""", RegexOption.IGNORE_CASE), "")
        .trim().trim(',', '.', '-', '—').trim()
    if (text.isEmpty() || text.split(Regex("\\s+")).size > 10) return null
    val (head, context) = splitContext(text)
    val title = ActionTitle.clean(head)
    if (parsed.spec.time != null || parsed.spec.offset != null || parsed.spec.recurrence != null) {
        val trigger = dates.resolveTrigger(parsed.spec, now, zone) ?: return null
        if (!trigger.isAfter(now)) return null
        return AssistantAction.CreateReminder(title, trigger, dates.effectiveRecurrence(parsed.spec))
    }
    val date = parsed.spec.date ?: return null
    if (date.isBefore(today)) return null
    return AssistantAction.CreateTask(title, context, date, null)
}

/** «дочь заболела, позвонить врачу» → задача «позвонить врачу» с пояснением «Дочь заболела». */
fun LocalCommandParser.splitContext(text: String): Pair<String, String> {
    val idx = text.lastIndexOf(", ")
    if (idx <= 0) return text to ""
    val tail = text.substring(idx + 2).trim()
    return if (isInfinitive(RuTokenizer.normalize(tail).substringBefore(' '))) tail to text.substring(0, idx).trim().replaceFirstChar { it.uppercase() }
    else text to ""
}

fun LocalCommandParser.isInfinitive(first: String): Boolean =
    (first.endsWith("ть") || first.endsWith("ти") || first.endsWith("чь")) && first.length >= 4 && first !in LocalCommandParser.NOT_INFINITIVES

/** «купить корм коту», «позвонить в банк» — короткая фраза-действие без команды становится задачей. */
fun LocalCommandParser.parseBareInfinitiveTask(original: String, n: String, today: LocalDate): AssistantAction? {
    val words = n.split(" ").filter { it.isNotEmpty() }
    if (words.isEmpty() || words.size > 8) return null
    if (!isInfinitive(words.first())) return null
    return taskFrom(original, today)
}

// --- Поиск и вопросы ----------------------------------------------------------------
