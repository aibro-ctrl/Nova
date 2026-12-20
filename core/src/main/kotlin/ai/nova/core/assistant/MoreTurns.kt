package ai.nova.core.assistant

import ai.nova.core.model.NoteKind
import ai.nova.core.model.ShoppingItem
import ai.nova.core.nlp.RuTokenizer

/**
 * Общее «ещё» в живом диалоге:
 *  - «найди ещё» — следующий результат того же поиска, без повторов;
 *  - «расскажи ещё» — продолжение рассказа/сказки, новый факт, новая шутка (шутки — в JokeTurns);
 *  - «запиши ещё» — ещё одна заметка или событие того же типа, что записали в прошлый раз.
 *
 * Если контекста нет или он неоднозначный, Нова переспрашивает, а не угадывает.
 */

private val SEARCH_MORE_WITH_VERB = Regex(
    """^(?:нова[,\s]+)?(?:найди|поищи|ищи|покажи|посмотри|выдай|дай)\s+(?:мне\s+)?(?:ещ[её]|еще|другие|другой|другое|следующ(?:ий|ие|ее)|дальше)(?:\s+(?:раз|разок|результат\w*|вариант\w*|запис\w*|найденн\w*|пожалуйста))*$""",
    RegexOption.IGNORE_CASE,
)
private val SEARCH_MORE_BARE = Regex(
    """^(?:а\s+)?(?:(?:ещ[её]|еще)(?:\s+(?:раз|разок|результат\w*|вариант\w*|запис\w*))?|другие(?:\s+(?:результат\w*|вариант\w*|запис\w*))?|следующ(?:ий|ие|ее)(?:\s+результат\w*)?)$""",
    RegexOption.IGNORE_CASE,
)

private val WRITE_MORE = Regex(
    """^(?:нова[,\s]+)?(?:запиши|записать|занеси|сохрани)\s+(?:мне\s+|нам\s+)?(?:ещ[её]|еще)(?!\s+раз(?:\s|$|[,!?]))(?:\s+(.*))?$""",
    RegexOption.IGNORE_CASE,
)

private val STORY_MORE_FALLBACK = Regex(
    """^(?:(?:расскажи|рассказывай|скажи)\s+(?:ещ[её]|еще|дальше)(?:\s+(?:раз|пожалуйста|мне|нам))?|""" +
        """продолжи\s+(?:рассказ|историю|сказку)|ещ[её]|еще)$""",
    RegexOption.IGNORE_CASE,
)

private const val MORE_CONTEXT_TTL_MINUTES = 10L

private data class KindRest(val kind: WriteKind?, val rest: String)

/** Если тип уже известен, но фраза начинается с его названия («заметку купить хлеб»), снимаем это слово. */
private fun pendingKindContent(text: String, kind: WriteKind): String {
    val parsed = parseKindAndRest(text)
    return if (parsed.kind == kind) parsed.rest else text.trim()
}

private fun parseKindAndRest(raw: String): KindRest {
    val text = raw.trim().trimEnd('.', '!', '?').trim()
    if (text.isEmpty()) return KindRest(null, "")
    val patterns = listOf(
        WriteKind.NOTE to Regex("""^(?:ещ[её]\s+|еще\s+)?(?:(?:как|на|в)\s+)?(?:заметк\w*|заметочк\w*)\s*[:,]?\s*(.*)$""", RegexOption.IGNORE_CASE),
        WriteKind.IDEA to Regex("""^(?:ещ[её]\s+|еще\s+)?(?:(?:как|на|в)\s+)?(?:иде[яюией]|идейк\w*)\s*[:,]?\s*(.*)$""", RegexOption.IGNORE_CASE),
        WriteKind.TASK to Regex("""^(?:ещ[её]\s+|еще\s+)?(?:(?:как|на|в)\s+)?(?:задач\w*|дел[оа])\s*[:,]?\s*(.*)$""", RegexOption.IGNORE_CASE),
        WriteKind.REMINDER to Regex("""^(?:ещ[её]\s+|еще\s+)?(?:(?:как|на|в)\s+)?(?:напоминани\w*)\s*[:,]?\s*(.*)$""", RegexOption.IGNORE_CASE),
        WriteKind.EVENT to Regex("""^(?:ещ[её]\s+|еще\s+)?(?:(?:как|на|в)\s+)?(?:событи\w*|встреч\w*|календар\w*)\s*[:,]?\s*(.*)$""", RegexOption.IGNORE_CASE),
    )
    for ((kind, regex) in patterns) {
        val m = regex.find(text) ?: continue
        return KindRest(kind, m.groupValues[1].trim())
    }
    return KindRest(null, text)
}

private fun askContent(kind: WriteKind): AssistantReply = AssistantReply(
    when (kind) {
        WriteKind.NOTE -> "Что ещё записать в заметку? Скажите текст — сохраню ещё одну заметку."
        WriteKind.IDEA -> "Что ещё записать в идею? Скажите мысль — сохраню ещё одну идею."
        WriteKind.TASK -> "Какую ещё задачу добавить? Скажите, что сделать."
        WriteKind.REMINDER -> "О чём ещё напомнить и когда? Например: «завтра в 9 позвонить врачу»."
        WriteKind.EVENT -> "Что за событие добавить? Скажите название и время — например, «завтра в 15:00 встреча»."
        WriteKind.MEMORY -> "Что ещё запомнить?"
        WriteKind.LIST -> "Что ещё добавить в список?"
    },
    awaitingAnswer = true,
    expectFollowUp = true,
)

private fun clarifyWrite(content: String): AssistantReply = if (content.isBlank()) {
    AssistantReply(
        "Уточните, что ещё записать: заметку или событие? Можно сразу сказать «запиши ещё заметку …» или «запиши ещё событие …».",
        awaitingAnswer = true,
        expectFollowUp = true,
    )
} else {
    AssistantReply(
        "Уточните, что сделать с «${content.take(80)}»: сохранить ещё одну заметку или добавить событие/напоминание?",
        awaitingAnswer = true,
        expectFollowUp = true,
    )
}

internal fun AssistantEngine.freshLastSearch() =
    context.lastSearch?.takeIf { java.time.Duration.between(it.at, time.now()).toMinutes() <= MORE_CONTEXT_TTL_MINUTES }

internal fun AssistantEngine.freshLastWrite() =
    context.lastWrite?.takeIf { java.time.Duration.between(it.at, time.now()).toMinutes() <= MORE_CONTEXT_TTL_MINUTES }

internal suspend fun AssistantEngine.pendingMoreWriteTurn(text: String, cfg: AssistantSettings): AssistantReply? {
    val pending = context.pendingMoreWrite ?: return null
    if (java.time.Duration.between(pending.at, time.now()).toMinutes() > MORE_CONTEXT_TTL_MINUTES) {
        context.pendingMoreWrite = null
        return null
    }
    val n = RuTokenizer.normalize(text).trim().trimEnd('.', '!', '?')
    if (LocalCommandParser.isNo(n) || n in setOf("хватит", "отмена", "отмени", "не надо", "ничего")) {
        context.pendingMoreWrite = null
        return AssistantReply("Хорошо, не записываю.")
    }
    val parsed = parseKindAndRest(text)
    // Ждали только тип записи (например, после «запиши ещё» без контекста).
    if (pending.content.isBlank() && pending.kind == null) {
        if (parsed.kind != null) {
            val content = parsed.rest
            if (content.isBlank()) {
                context.pendingMoreWrite = PendingMoreWrite("", parsed.kind, time.now())
                return askContent(parsed.kind)
            }
            context.pendingMoreWrite = null
            return executeWrite(parsed.kind, content, cfg, listName = null)
        }
        // Ответ не про тип: считаем его текстом записи и спрашиваем, как её сохранить.
        context.pendingMoreWrite = PendingMoreWrite(text.trim(), null, time.now())
        return clarifyWrite(text.trim())
    }
    // Ждали текст записи выбранного типа (или человек сразу назвал другой тип).
    if (pending.content.isBlank() && pending.kind != null) {
        val kind = parsed.kind ?: pending.kind
        val content = if (parsed.kind != null) parsed.rest else pendingKindContent(text, pending.kind)
        if (content.isBlank()) return askContent(kind)
        context.pendingMoreWrite = null
        return executeWrite(kind, content, cfg, listName = null)
    }
    // Спрашивали тип для уже названного текста.
    if (parsed.kind != null) {
        val content = parsed.rest.ifBlank { pending.content }
        context.pendingMoreWrite = null
        return executeWrite(parsed.kind, content, cfg, listName = null)
    }
    // Ответ не про тип — снимаем ожидание и пусть фраза обработается как обычная команда.
    context.pendingMoreWrite = null
    return null
}

/** «Найди ещё»: следующий результат того же поиска, уже показанные записи исключаются. */
internal suspend fun AssistantEngine.searchMoreTurn(text: String, cfg: AssistantSettings): AssistantReply? {
    val n = RuTokenizer.normalize(text).trim().trimEnd('?', '!', '.')
    val withVerb = SEARCH_MORE_WITH_VERB.matches(n)
    val bare = SEARCH_MORE_BARE.matches(n)
    if (!withVerb && !bare) return null
    val last = freshLastSearch()
    if (last != null && (withVerb || dialog.lastWasSearch)) {
        return turns.execute(
            AssistantPlan("", listOf(AssistantAction.Search(last.query, last.keywords, last.types, more = true))),
            usedAI = false, offline = false, name = cfg.assistantName,
        )
    }
    if (withVerb) {
        return AssistantReply(
            "Уточните, что ещё найти: назовите тему или запрос — поищу и покажу другое.",
            awaitingAnswer = true,
            expectFollowUp = true,
        )
    }
    return null
}

/** «Запиши ещё …»: дополнительная заметка или событие в контексте последней записи. */
internal suspend fun AssistantEngine.writeMoreTurn(text: String, cfg: AssistantSettings): AssistantReply? {
    val raw = text.trim()
    val m = WRITE_MORE.find(raw) ?: return null
    val rest = m.groupValues.getOrNull(1).orEmpty().trim()
    val parsed = parseKindAndRest(rest)
    val last = freshLastWrite()
    val kind = parsed.kind ?: last?.kind
    val explicitKind = parsed.kind != null
    val content = if (explicitKind) parsed.rest else rest
    if (content.isBlank()) {
        val known = kind
        if (known == null) {
            context.pendingMoreWrite = PendingMoreWrite("", null, time.now())
            return clarifyWrite("")
        }
        context.pendingMoreWrite = PendingMoreWrite("", known, time.now())
        return askContent(known)
    }
    if (kind == null) {
        context.pendingMoreWrite = PendingMoreWrite(content, null, time.now())
        return clarifyWrite(content)
    }
    return executeWrite(kind, content, cfg, listName = last?.listName)
}

private suspend fun AssistantEngine.executeWrite(
    kind: WriteKind,
    rawContent: String,
    cfg: AssistantSettings,
    listName: String?,
): AssistantReply {
    val content = rawContent.trim().trim(',', '.', '!').ifBlank { return askContent(kind) }
    val now = time.now()
    val zone = time.zone()
    val plan = when (kind) {
        WriteKind.NOTE -> {
            val action = localParser.noteFromText(content.removePrefix("что ").trim().ifBlank { content })
            AssistantPlan("", listOf(action))
        }
        WriteKind.IDEA -> {
            val action = localParser.noteFromText(content.removePrefix("что ").trim().ifBlank { content }).copy(kind = NoteKind.IDEA)
            AssistantPlan("", listOf(action))
        }
        WriteKind.TASK -> {
            localParser.parse("добавь задачу $content", now, zone)
                ?: AssistantPlan("", listOf(AssistantAction.CreateTask(ActionTitle.clean(content), "", null, null)))
        }
        WriteKind.REMINDER -> localParser.parse("напомни $content", now, zone)
        WriteKind.EVENT -> localParser.parse("добавь в календарь $content", now, zone)
        WriteKind.MEMORY -> localParser.parse("запомни, $content", now, zone)
            ?: AssistantPlan("", listOf(AssistantAction.Remember(content.replaceFirstChar { it.uppercase() }, "Общее")))
        WriteKind.LIST -> {
            val items = SpecialCommands.splitItems(content)
            AssistantPlan("", listOf(AssistantAction.AddToList(listName ?: ShoppingItem.DEFAULT_LIST, items)))
        }
    } ?: return AssistantReply(
        "Не поняла, что ещё записать. Скажите полнее — например, «запиши ещё заметку купить хлеб».",
        awaitingAnswer = true,
        expectFollowUp = true,
    )
    return turns.execute(plan, usedAI = false, offline = false, name = cfg.assistantName)
}

/** «Расскажи ещё» без понятного продолжения — уточняем, а не отвечаем «не умею». */
internal fun storyMoreClarify(text: String): AssistantReply? {
    val n = RuTokenizer.normalize(text).trim().trimEnd('.', '!', '?')
    if (!STORY_MORE_FALLBACK.matches(n)) return null
    return AssistantReply(
        "Уточните, что продолжить: рассказать ещё анекдот, сказку или факт?",
        awaitingAnswer = true,
        expectFollowUp = true,
    )
}
