/** Разбор напоминаний и плана дня: время, повтор, важность. */

package ai.nova.core.assistant

import ai.nova.core.nlp.RuTokenizer
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

fun LocalCommandParser.parseAgenda(original: String, n: String, today: LocalDate): AssistantAction? {
    val hit = Regex("""^(что у меня|что мне (надо|нужно) (сделать|успеть)|какие (у меня )?планы|мои планы|мой план|план на|планы на|расписание|что запланировано|что на сегодня|что на завтра|мой день$|чем я занята|чем я занят)""").containsMatchIn(n)
    if (!hit) return null
    if (Regex("""(задач|расход|трат|напоминан|заметк|иде)""").containsMatchIn(n) && !n.startsWith("что у меня")) return null
    if (n.startsWith("что у меня") && Regex("""(задач|расход|трат|напоминан|заметк|иде|записано)""").containsMatchIn(n)) return null
    if (Regex("""\bнедел""").containsMatchIn(n)) return AssistantAction.QueryTasks(TaskFilter.WEEK)
    val date = dates.parse(original, today).spec.date ?: today
    return AssistantAction.Agenda(date)
}

// --- Напоминания --------------------------------------------------------
fun LocalCommandParser.parseReminder(original: String, n: String, now: Instant, zone: ZoneId, prev: AssistantAction?): AssistantPlan? {
    val today = now.atZone(zone).toLocalDate()
    val start = Regex("""^(?:(?:не забудь(?:те)?|не забыть|пожалуйста)\s+)?(напомни(те)?|напоминай(те)?|напомнить|поставь напоминание|создай напоминание|сделай напоминание|напоминание|не дай(те)? (мне )?забыть|разбуди(те)?( меня)?|поставь будильник)\b[,:]?\s*(мне|нам)?\s*""").find(n)
    var wake = false
    val body = when {
        start != null -> {
            wake = start.value.startsWith("разбуди") || start.value.startsWith("поставь будильник")
            original.substring(minOf(start.range.last + 1, original.length))
        }
        else -> {
            val mid = Regex("""\s(напомни(те)?|напоминай(те)?)(\s+(мне|нам))?(\s|$)""").find(n) ?: return null
            original.substring(0, mid.range.first) + " " + original.substring(minOf(mid.range.last + 1, original.length))
        }
    }
    // «…настойчиво», «…пока не отмечу», «…не отстану»: напоминание повторяется, пока его не отметят.
    // «…критично», «…очень важно», «…разбуди»: будильник с полным экраном и сигналом до «Готово».
    val critical = LocalCommandParser.CRITICAL.containsMatchIn(body)
    val nagCue = critical || LocalCommandParser.NAG.containsMatchIn(body)
    // «каждые 5 минут пока не отмечу»: запоминаем интервал, а из текста напоминания его убираем.
    val everyMatch = if (nagCue) LocalCommandParser.EVERY_NAG.find(body) else null
    val everyMinutes = everyMatch?.let { m ->
        DevicePhrases.duration(m.groupValues[1])?.let { sec ->
            ((sec + 30) / 60).coerceAtLeast(1)
        }
    }
    val nag = nagCue || everyMatch != null
    val cleanBody = if (nag) {
        val withoutEvery = if (everyMatch != null) body.removeRange(everyMatch.range) else body
        LocalCommandParser.NAG.replace(LocalCommandParser.CRITICAL.replace(withoutEvery, " "), " ").replace(Regex("""\s{2,}"""), " ").trim()
    } else body
    var parsedRaw = dates.parse(cleanBody, today)
    // «Напомни позже позвонить» — без точного времени это через 2 часа.
    if (parsedRaw.spec.isEmpty && LocalCommandParser.LATER.containsMatchIn(cleanBody)) parsedRaw = dates.parse(LocalCommandParser.LATER.replace(cleanBody, " через 2 часа "), today)
    val rawText = parsedRaw.remainder.trim().trim(',', '.').trim()
    val isReference = Regex("""^(об этом|про это|это|о ней|о нем|о нём|про неё|про нее|про него)$""").matches(RuTokenizer.normalize(rawText))
    var text = if (isReference) "" else rawText
        .replace(Regex("""^(?:(?:о том|про то)(?:,?\s+(?:что|чтобы))?|что|чтобы|,)\s+""", RegexOption.IGNORE_CASE), "")
        // «напомни про встречу» → «Про встречу» (падеж сломался бы), «напомни про то, чтобы позвонить» уже снято выше.
        .replace(Regex("""^(?:про|о|об)\s+(?=\p{L}+(?:ть|ться|ти|чь)(?![\p{L}]))""", RegexOption.IGNORE_CASE), "")
        .replace(Regex("""^(?:(?:мне|нам)\s+)?(?:надо|нужно|необходимо|пора|следует|не забыть|не забудь)\s+""", RegexOption.IGNORE_CASE), "")
        .trim().trim(',', '.').trim()
        .let { if (it.isEmpty()) it else ActionTitle.clean(it) }
    if (wake && text.isEmpty()) text = "Подъём!"
    val parsed = if (wake) parsedRaw.copy(spec = parsedRaw.spec.copy(ambiguousHour = false)) else parsedRaw
    // «добавь задачу купить хлеб и напомни об этом завтра» — «об этом» = предыдущая команда
    if (text.isEmpty()) {
        text = when (prev) {
            is AssistantAction.CreateTask -> prev.title
            is AssistantAction.CreateNote -> prev.title
            is AssistantAction.CreateReminder -> prev.text
            else -> ""
        }
    }
    if (text.isEmpty()) return AssistantPlan("", listOf(AssistantAction.Clarify("О чём напомнить?")))
    text = text.replaceFirstChar { it.uppercase() }
    if (parsed.spec.isEmpty) {
        return AssistantPlan("", emptyList(), slot = SlotRequest.ReminderTime(text, "Когда напомнить ${RuFormat.quote(text)}? Например: ${LocalCommandParser.exampleTime(now, zone)}."))
    }
    // «напомни сегодня позвонить маме» — день есть, часа нет: спрашиваем «во сколько», а не переносим на завтра.
    if (todayWithoutTime(parsed.spec, now.atZone(zone).toLocalDate())) {
        return AssistantPlan("", emptyList(), slot = SlotRequest.ReminderTime(
            text,
            "Во сколько сегодня напомнить ${RuFormat.quote(text)}? Например: ${LocalCommandParser.exampleTime(now, zone)}.",
            parsedRaw.spec.recurrence,
        ))
    }
    val trigger = dates.resolveTrigger(parsed.spec, now, zone)
        ?: return AssistantPlan("", emptyList(), slot = SlotRequest.ReminderTime(text, "Не поняла время. Когда напомнить? Например: ${LocalCommandParser.exampleTime(now, zone)}."))
    if (!trigger.isAfter(now.minusSeconds(60))) {
        return AssistantPlan("", emptyList(), slot = SlotRequest.ReminderTime(text, "Это время уже прошло. Когда напомнить ${RuFormat.quote(text)}? Например: ${LocalCommandParser.exampleTime(now, zone)}."))
    }
    val recurrence = dates.effectiveRecurrence(parsed.spec)
    return AssistantPlan(
        "",
        listOf(AssistantAction.CreateReminder(
            text, trigger, recurrence,
            persistent = nag && recurrence == null,
            critical = critical && recurrence == null,
            persistentMinutes = everyMinutes ?: 10,
        )),
    )
}

/** День — сегодня, а часа, сдвига и повтора нет. */
fun LocalCommandParser.todayWithoutTime(spec: ai.nova.core.nlp.WhenSpec, today: LocalDate): Boolean =
    spec.date == today && spec.time == null && spec.offset == null && spec.recurrence == null

// --- Задачи -----------------------------------------------------------
