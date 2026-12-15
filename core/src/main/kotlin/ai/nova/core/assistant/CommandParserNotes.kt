/** Разбор заметок, идей, списков, поиска по записям и отправки в мессенджер. */

package ai.nova.core.assistant

import ai.nova.core.model.NoteKind
import ai.nova.core.model.RecordType
import ai.nova.core.model.ShoppingItem
import ai.nova.core.nlp.ExpenseCategories
import ai.nova.core.nlp.Money
import ai.nova.core.nlp.RuTokenizer
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

fun LocalCommandParser.parseList(original: String, n: String, today: LocalDate): List<AssistantAction>? {
    val m = Regex("""^(?:составь|создай|сделай|запиши|новый)?\s*(список\s+[а-я]+)[:,]?\s+(.+)$""").find(n) ?: return null
    val title = sub(original, m.groups[1]!!).replaceFirstChar { it.uppercase() }
    val rest = sub(original, m.groups[2]!!)
    // «список дел на сегодня» — это вопрос о задачах, а не новый список
    if (dates.parse(rest, today).remainder.isBlank() || Regex("""^(на|за)\s""").containsMatchIn(RuTokenizer.normalize(rest)) && !rest.contains(':') && !rest.contains(',')) return null
    val items = rest.split(Regex("""\s*,\s*|\s+и\s+|\s*;\s*""")).map { it.trim() }.filter { it.isNotEmpty() }
    if (items.isEmpty()) return null
    val normalized = RuTokenizer.normalize(title)
    if (normalized == "список дел" || normalized == "список задач") {
        return items.map { AssistantAction.CreateTask(ActionTitle.clean(it), "", null, null) }
    }
    // Покупки живут в разделе «Покупки», а не среди заметок.
    if (normalized == "список покупок" || normalized == "список продуктов") {
        return listOf(AssistantAction.AddToList(ShoppingItem.DEFAULT_LIST, items))
    }
    return listOf(AssistantAction.CreateNote(NoteKind.NOTE, title, items.joinToString("\n") { "• $it" }))
}

// --- Дополнение записей ------------------------------------------------------
fun LocalCommandParser.parseAppend(original: String, n: String, now: Instant, zone: ZoneId, today: LocalDate, prev: AssistantAction?): AssistantPlan? {
    // «добавь в список покупок хлеб и масло» — каждый продукт отдельным пунктом
    Regex("""^(?:добавь|допиши|внеси|запиши|занеси)\s+в\s+(?:мой\s+)?(список\s+[а-я]+)\s+(.+)$""").find(n)?.let { m ->
        val listName = sub(original, m.groups[1]!!)
        val items = sub(original, m.groups[2]!!).split(Regex("""\s*,\s*|\s+и\s+|\s*;\s*""")).map { it.trim() }.filter { it.isNotEmpty() }
        if (items.isNotEmpty()) {
            val normalized = RuTokenizer.normalize(listName)
            if (normalized == "список покупок" || normalized == "список продуктов") {
                return AssistantPlan("", listOf(AssistantAction.AddToList(ShoppingItem.DEFAULT_LIST, items)))
            }
            return AssistantPlan("", items.map {
                AssistantAction.AppendNote(TargetRef(null, listName, setOf(RecordType.NOTE, RecordType.IDEA)), it, titleIfNew = listName.replaceFirstChar { c -> c.uppercase() })
            })
        }
    }
    // «добавь к идее холодильника сканирование штрихкодов» — сначала запись, потом текст
    Regex("""^(?:добавь|допиши|дополни|внеси)\s+(?:к|в|ко)\s+(?:моей\s+|мою\s+|моим\s+|нашей\s+)?(идее|идею|заметке|заметку|идеям|заметкам|списку|список)\s+(?:про\s+|о\s+|с\s+|об\s+|для\s+)?(.+)$""").find(n)?.let { m ->
        val kindWord = m.groupValues[1]
        val types = when {
            kindWord.startsWith("иде") -> setOf(RecordType.IDEA)
            kindWord.startsWith("спис") -> setOf(RecordType.NOTE, RecordType.IDEA)
            else -> setOf(RecordType.NOTE)
        }
        val rest = sub(original, m.groups[2]!!)
        val kind = if (types == setOf(RecordType.IDEA)) NoteKind.IDEA else NoteKind.NOTE
        val prefix = if (kindWord.startsWith("спис")) "список " else ""
        val split = kotlin.text.Regex("""\s*(?::|—|-)\s+""").split(rest, limit = 2)
        return if (split.size == 2) plan(AssistantAction.AppendNote(TargetRef(null, prefix + split[0], types), split[1], kindIfNew = kind, titleIfNew = (prefix + split[0]).replaceFirstChar { it.uppercase() }))
        else plan(AssistantAction.AppendNote(TargetRef(null, null, types), (if (prefix.isNotEmpty()) "$prefix " else "") + rest, kindIfNew = kind, splitQueryFromContent = true))
    }
    // «добавь молоко в список покупок», «запиши штрихкоды в идею про склад» — сначала текст, потом запись
    Regex("""^(?:добавь|допиши|внеси|запиши|положи|занеси)\s+(.+?)\s+(?:в|к|ко)\s+(?:мою\s+|моей\s+|мой\s+|наш\w*\s+)?(заметк\w*|иде\w*|спис\w*)\s*(?:про\s+|о\s+|об\s+|для\s+|с\s+)?(.*)$""").find(n)?.let { m ->
        val content = sub(original, m.groups[1]!!)
        val kindWord = m.groupValues[2]
        val name = m.groups[3]?.let { if (it.value.isBlank()) "" else sub(original, it) }.orEmpty()
        val types = when {
            kindWord.startsWith("иде") -> setOf(RecordType.IDEA)
            kindWord.startsWith("заметк") -> setOf(RecordType.NOTE)
            else -> setOf(RecordType.NOTE, RecordType.IDEA)
        }
        val query = if (kindWord.startsWith("спис")) "список $name".trim() else name.ifBlank { null }
        if (query != null && RuTokenizer.normalize(query) in setOf("список покупок", "список продуктов")) {
            return plan(AssistantAction.AddToList(ShoppingItem.DEFAULT_LIST, SpecialCommands.splitItems(content)))
        }
        val kind = if (types == setOf(RecordType.IDEA)) NoteKind.IDEA else NoteKind.NOTE
        return plan(AssistantAction.AppendNote(TargetRef(null, query, types), content, titleIfNew = query?.replaceFirstChar { it.uppercase() }, kindIfNew = kind))
    }
    // Продолжение текущей темы: «там нужно учитывать остатки», «и ещё сканирование штрихкодов», «добавь туда…»
    Regex("""^(?:(?:добавь|допиши|запиши|внеси)\s+(?:туда|сюда|ещё|еще|к\s+ней|к\s+нему|в\s+неё|в\s+нее|в\s+него)|там|тут|туда|сюда|плюс|также|кроме того|а также|и\s+ещ[её]|и\s+там|ещ[её]\s+добавь|ещ[её])[,:]?\s+(?:ещ[её]\s+)?(.+)$""").find(n)?.let { m ->
        val rest = sub(original, m.groups[1]!!)
        // «ещё напомни…» — это новая команда, а не дополнение
        if (triggerAt(rest)) return parseClause(rest, now, zone, today, prev)
        val content = rest.replaceFirstChar { it.uppercase() }
        return plan(AssistantAction.AppendNote(TargetRef(null, null, setOf(RecordType.NOTE, RecordType.IDEA)), content))
    }
    return null
}

// --- Деньги и люди: доходы, долги, накопления, дни рождения, покупки -------------

/** Сумма из фразы: «80000», «80 тысяч», «пятьсот рублей» → в рублях. */
fun LocalCommandParser.parseShareNote(original: String, n: String): AssistantAction? {
    val verb = """(?:отправь|перешли|скинь|поделись|пошли|отправить|переслать)"""
    val kind = """(?:заметк\w*|запис\w*|иде\w*)"""
    val app = """(?:в|на|по)\s+(телеграм\w*|телега|телеге|ватсап\w*|вотсап\w*|whatsapp|telegram|вк|вконтакте|viber|вайбер|почт\w*|gmail)"""

    // «отправь заметку на почту», «скинь последнюю заметку в телеграм».
    Regex("""^$verb\s+(?:мне\s+)?(?:эту\s+|последнюю\s+|мою\s+)?($kind)(?:\s+$app)?${'$'}""").find(n)?.let { m ->
        val to = Regex("""\s$app${'$'}""").find(n)?.groupValues?.get(1)?.let(::shareApp)
        return AssistantAction.ShareNote(TargetRef(null, null, shareTypes(m.groupValues[1])), to, last = notePick(m.groupValues[1]))
    }

    // «отправь заметку про борщ в телеграм», «поделись идеей насчёт ремонта на почту».
    val m = Regex("""^$verb\s+(?:мне\s+)?($kind)\s+(?:про|о|об|насч[её]т|по\s+поводу)\s+(.+?)(?:\s+$app)?${'$'}""").find(n) ?: return null
    val query = sub(original, m.groups[2]!!).trim('«', '»', '"', ' ').ifEmpty { return null }
    val to = m.groups[3]?.value?.takeIf { it.isNotBlank() }?.let(::shareApp)
    return AssistantAction.ShareNote(TargetRef(null, query, shareTypes(m.groupValues[1])), to)
}

fun LocalCommandParser.notePick(word: String): NotePick = when {
    word.startsWith("иде") -> NotePick.IDEA
    word.startsWith("запис") -> NotePick.ANY
    else -> NotePick.NOTE
}

fun LocalCommandParser.shareTypes(word: String): Set<RecordType> = when (notePick(word)) {
    NotePick.IDEA -> setOf(RecordType.IDEA)
    NotePick.NOTE -> setOf(RecordType.NOTE)
    NotePick.ANY -> setOf(RecordType.NOTE, RecordType.IDEA)
}

/** Название приложения — как его понимает система «Поделиться». */
fun LocalCommandParser.shareApp(raw: String): String = when {
    raw.startsWith("телег") -> "телеграм"
    raw.startsWith("telegram") -> "telegram"
    raw.startsWith("ватсап") || raw.startsWith("вотсап") || raw.startsWith("whatsapp") -> "ватсап"
    raw.startsWith("вконтакт") -> "вконтакте"
    raw == "вк" -> "вк"
    raw.startsWith("вайбер") || raw.startsWith("viber") -> "вайбер"
    raw.startsWith("почт") || raw.startsWith("gmail") -> "почту"
    else -> raw
}

// --- Идеи ------------------------------------------------------------------
fun LocalCommandParser.parseIdea(original: String, n: String): AssistantAction? {
    val m = Regex("""^(?:у меня\s+)?(?:появилась\s+|есть\s+|новая\s+|возникла\s+|родилась\s+|пришла\s+)?(?:идея|мысль|задумка)[:,]?\s+(?:такая[:,]?\s+)?(.+)$""").find(n)
        ?: Regex("""^(?:запиши|сохрани|добавь|создай|зафиксируй)\s+(?:новую\s+)?(?:идею|мысль|задумку)[:,]?\s+(.+)$""").find(n)
        ?: Regex("""^(?:придумал\w*|я придумал\w*|мне пришло в голову|пришло в голову)[,:]?\s+(?:что\s+)?(.+)$""").find(n)
    if (m != null) {
        // «идею про приложение для рецептов» → «Приложение для рецептов»
        val text = sub(original, m.groups[1]!!).trim('«', '»', '"').replace(Regex("""^(?:про|о|об|насчёт|насчет)\s+""", RegexOption.IGNORE_CASE), "")
        if (text.isEmpty()) return null
        return AssistantAction.CreateNote(NoteKind.IDEA, text.replaceFirstChar { it.uppercase() }.take(120), if (text.length > 120) text else "")
    }
    Regex("""^(?:а\s+)?что если\s+(.+)$""").find(n)?.let {
        return AssistantAction.CreateNote(NoteKind.IDEA, ("Что если " + sub(original, it.groups[1]!!)).take(120), "")
    }
    return null
}

// --- Заметки ----------------------------------------------------------------
fun LocalCommandParser.parseNote(original: String, n: String): AssistantAction? {
    Regex("""^(?:создай|сделай|заведи|новая|открой|начни|напиши|запиши|сохрани)\s+(?:новую\s+)?заметк\w*[:,]?\s+(?:с названием\s+|под названием\s+)?(.+)$""").find(n)?.let { m ->
        val title = sub(original, m.groups[1]!!).trim('«', '»', '"', '“', '”')
        return AssistantAction.CreateNote(NoteKind.NOTE, title.replaceFirstChar { it.uppercase() }, "")
    }
    // Заметку создаём только по явной просьбе: «запиши, что…», «запиши в заметки…», «заметка…».
    // Голое «запиши …» больше не превращает в заметку всё подряд — такие фразы идут в задачи,
    // напоминания или память.
    Regex("""^(?:(?:запиши|сохрани|зафиксируй|законспектируй)\s*,?\s*(?:что|в\s+заметк\w*|в\s+записи|себе|рецепт\w*|стать\w*)\b|заметка|отметь\s+себе)\s*,?\s*(?:что\s+)?(.+)$""").find(n)?.let { m ->
        val text = sub(original, m.groups[1]!!)
        if (text.isEmpty()) return null
        return noteFromText(text)
    }
    return null
}

fun LocalCommandParser.noteFromText(text: String): AssistantAction.CreateNote {
    val clean = text.trim().replaceFirstChar { it.uppercase() }
    // «рецепт блинов: мука, молоко, яйца» — заголовок до двоеточия, пункты после
    val colon = clean.indexOf(':')
    if (colon in 2..80) {
        val head = clean.substring(0, colon).trim()
        val items = clean.substring(colon + 1).split(Regex("""\s*,\s*|\s*;\s*""")).map { it.trim() }.filter { it.isNotEmpty() }
        if (items.isNotEmpty()) return AssistantAction.CreateNote(NoteKind.NOTE, head, if (items.size > 1) items.joinToString("\n") { "• $it" } else items.single())
    }
    val title = clean.split(Regex("\\s+")).take(7).joinToString(" ").trimEnd(',', '.', ':')
    return AssistantAction.CreateNote(NoteKind.NOTE, title, if (title == clean) "" else clean)
}

// --- Расходы: запись ------------------------------------------------------------
fun LocalCommandParser.parseSearch(original: String, n: String): AssistantAction? {
    val m = Regex("""^(?:найди|поищи|покажи|найти|где|открой|вспомни|посмотри)\s+(?:мне\s+)?(?:вс[её],?\s+что\s+(?:я\s+)?\w+\s+|вс[её]\s+)?(?:мо[юиея]\s+|мой\s+|наш\w*\s+)?(?:(заметк\w*|иде\w*|задач\w*|напоминани\w*)\s+)?(?:про\s+|о\s+|об\s+|по\s+|на тему\s+|с\s+)?(.+)$""").find(n)
        ?: Regex("""^что я (?:записывал\w*|писал\w*|сохранял\w*|говорил\w*)\s+(?:про|о|об)\s+(.+)$""").find(n)
    if (m != null) {
        var typeWord = if (m.groups.size > 2) m.groups[1]?.value else null
        val g = m.groups[m.groups.size - 1]!!
        var query = sub(original, g).trim('«', '»', '"', '?')
        if (query.isEmpty()) return null
        val typeGroup = m.groups.takeIf { it.size > 2 }?.get(1)
        if (typeGroup != null && !Regex("""^(про|о|об|по|на тему|с)\s""").containsMatchIn(n.substring(typeGroup.range.last + 1).trimStart())) {
            query = sub(original, MatchGroup(typeGroup.value, typeGroup.range.first..g.range.last)).trim('?')
            typeWord = null
        }
        val types = when {
            typeWord == null -> null
            typeWord.startsWith("заметк") -> setOf(RecordType.NOTE)
            typeWord.startsWith("иде") -> setOf(RecordType.IDEA)
            typeWord.startsWith("задач") -> setOf(RecordType.TASK)
            else -> setOf(RecordType.REMINDER)
        }
        return AssistantAction.Search(query, emptyList(), types)
    }
    // Вопросы по своим записям: «что я хотела подарить маме?», «где рецепт борща».
    // Общие вопросы («как работает искусственный интеллект?», «а что будет дальше?») сюда не
    // попадают: иначе любая фраза с вопросительным словом уходила в поиск по записям и не доходила
    // до модели, а человек получал «ничего не нашла по запросу».
    val question = original.trim().endsWith("?")
    val ownQuestion = Regex("""^(?:что\s+я|что\s+у\s+меня|что\s+мы|где\s+(?:мо[йяеюи]|у\s+меня|лежит|находится|записано)|когда\s+я|кто\s+(?:из\s+моих|мне)|какой\s+у\s+меня|какая\s+у\s+меня|какие\s+у\s+меня|есть\s+ли\s+у\s+меня|помнишь\s+ли|напомни\s+мне\s+что)\b""").containsMatchIn(n)
    val bareWhere = Regex("""^где\s+""").containsMatchIn(n) && !question
    val asksAboutMyRecords = Regex("""(?:^|\s)(?:у\s+меня|мо[йяеюи]|мне|меня|наш(?:а|и|е|его|ей|их)?|запис(?:ал|ала|ывал|ывала)|сохранил|говорил|писал)(?:\s|$)""").containsMatchIn(n)
    if (ownQuestion || bareWhere || (question && asksAboutMyRecords && Regex("""^(что|где|когда|кто|какой|какая|какие|какое|как|есть\s+ли|помнишь\s+ли|напомни\s+мне\s+что)\s""").containsMatchIn(n))) {
        val q = n.replace(Regex("""^(что|где|когда|кто|какой|какая|какие|какое|как|есть ли|помнишь ли|напомни мне что)\s+"""), "")
        if (q.split(" ").size >= 1 && q.isNotBlank()) return AssistantAction.Search(q, emptyList(), null)
    }
    return null
}

fun LocalCommandParser.parseDelete(original: String, n: String): AssistantAction? {
    // «Удали все напоминания», «очисти все задачи» — одним вопросом с подтверждением.
    Regex("""^(?:удали|удалить|очисти|сотри|убери|отмени)\s+(?:все|всё|мои|все мои)\s+(напоминания|задачи)$""").find(n)?.let { m ->
        return AssistantAction.DeleteAll(if (m.groupValues[1] == "задачи") RecordType.TASK else RecordType.REMINDER)
    }
    val m = Regex("""^(?:удали|удалить|сотри|убери)\s+(заметку|идею|задачу|напоминание|из памяти)\s+(?:про\s+|о\s+|об\s+|что\s+)?(.+)$""").find(n)
        ?: Regex("""^(?:отмени|отменить)\s+(напоминание)\s+(?:про\s+|о\s+)?(.+)$""").find(n)
        ?: Regex("""^(забудь)[,]?\s+(?:что\s+|про\s+|о\s+)?(.+)$""").find(n)
        ?: return null
    val query = sub(original, m.groups[2]!!).trim('«', '»', '"', ' ')
    return when (m.groupValues[1]) {
        "заметку" -> AssistantAction.DeleteNote(TargetRef(null, query, setOf(RecordType.NOTE)))
        "идею" -> AssistantAction.DeleteNote(TargetRef(null, query, setOf(RecordType.IDEA)))
        "задачу" -> AssistantAction.DeleteTask(TargetRef(null, query, setOf(RecordType.TASK)))
        "из памяти", "забудь" -> AssistantAction.ForgetMemory(TargetRef(null, query, setOf(RecordType.MEMORY)))
        else -> AssistantAction.CancelReminder(TargetRef(null, query, setOf(RecordType.REMINDER)))
    }
}

// --- Память о пользователе -------------------------------------------------
fun LocalCommandParser.parseUndoAndEdit(n: String): AssistantAction? {
    // «Верни / откати» — отмена последнего изменения Новы (без удаления выбранной записи).
    if (Regex("""^(верни|верни обратно|верни назад|восстанови|откати|отмени изменение|отмени последнее изменение)$""").containsMatchIn(n)) {
        return AssistantAction.UndoLast
    }
    if (Regex("""^(отмени|удали|убери|сотри)\s+(последнее|это|предыдущее|то что (я )?(только что )?(сказала|сказал|добавила|добавил))(\s+действие|\s+запись)?$|^(отмени|отмена последнего)$""").containsMatchIn(n)) {
        return AssistantAction.DeleteLast(null)
    }
    Regex("""^(?:удали|сотри|убери|отмени)\s+(?:последн\w+|предыдущ\w+)\s+(расход|трату|покупку|задачу|заметку|идею|напоминание|запись)""").find(n)?.let { m ->
        return AssistantAction.DeleteLast(
            when (m.groupValues[1]) {
                "расход", "трату", "покупку" -> RecordType.EXPENSE
                "задачу" -> RecordType.TASK
                "заметку" -> RecordType.NOTE
                "идею" -> RecordType.IDEA
                "напоминание" -> RecordType.REMINDER
                else -> null
            },
        )
    }
    Regex("""^(?:исправь|измени|поменяй|поправь)\s+(?:последн\w+\s+)?(?:расход|трату|сумму|покупку)\s+(?:на\s+)?(.+)$""").find(n)?.let { m ->
        val tokens = RuTokenizer.tokenize(m.groupValues[1])
        val amount = tokens.firstOrNull { it.isNumber }?.number?.takeIf { it > 0 }
        if (amount != null) return AssistantAction.UpdateLastExpense(Money.toMinor(amount), null)
    }
    Regex("""^не\s+(.+?),?\s+а\s+(.+)$""").find(n)?.let { m ->
        val first = RuTokenizer.tokenize(m.groupValues[1]).firstOrNull { it.isNumber }
        val second = RuTokenizer.tokenize(m.groupValues[2]).firstOrNull { it.isNumber }?.number
        if (first != null && second != null && second > 0) return AssistantAction.UpdateLastExpense(Money.toMinor(second), null)
    }
    Regex("""(?:поменяй|измени|смени|исправь)\s+категорию(?:\s+(?:последнего\s+)?расхода)?\s+на\s+(.+)$""").find(n)?.let { m ->
        return AssistantAction.UpdateLastExpense(null, ExpenseCategories.normalize(m.groupValues[1]))
    }
    return null
}

// --- Удаление по описанию -------------------------------------------------
