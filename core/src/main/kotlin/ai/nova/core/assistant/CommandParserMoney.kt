/** Разбор фраз про деньги и людей: траты, доходы, долги, накопления, подписки, дни рождения и покупки. */

package ai.nova.core.assistant

import ai.nova.core.finance.PeriodPreset
import ai.nova.core.finance.ReportMode
import ai.nova.core.model.NoteKind
import ai.nova.core.model.RecordType
import ai.nova.core.model.Recurrence
import ai.nova.core.model.ShoppingItem
import ai.nova.core.nlp.ExpenseCategories
import ai.nova.core.nlp.Money
import ai.nova.core.nlp.RuTokenizer
import ai.nova.core.nlp.Tok
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

fun LocalCommandParser.followUpExpenseQuery(text: String, previous: AssistantAction.QueryExpenses, now: Instant, zone: ZoneId): AssistantAction.QueryExpenses? {
    val n = RuTokenizer.normalize(cleanupKeepA(text)).trimEnd('?', '.', '!')
    val m = Regex("""^(?:а|и)\s+(.+)$""").find(n) ?: return null
    val tail = m.groupValues[1].trim()
    if (tail.split(" ").size > 5) return null
    // «А сколько можно тратить сегодня?» — новый вопрос о бюджете, а не «а за сегодня?».
    if (Regex("""(?:можно|могу|осталось|остается|хватит|хватает|лимит|баланс|денег|зарплат)""").containsMatchIn(tail)) return null
    val today = now.atZone(zone).toLocalDate()
    monthRange(tail, today)?.let { (from, to) -> return previous.copy(preset = null, from = from, to = to) }
    val periodHit = Regex("""(сегодня|вчера|недел|месяц|год|вс[её] время)""").containsMatchIn(tail)
    if (periodHit) return previous.copy(preset = period(tail), from = null, to = null)
    val catWord = tail.removePrefix("на ").removePrefix("в ").removePrefix("за ").trim()
    if (catWord.isEmpty() || !Regex("""^(на|в|за)\s""").containsMatchIn(tail)) return null
    val category = ExpenseCategories.categorize(catWord).takeIf { it != ExpenseCategories.OTHER } ?: catWord
    return previous.copy(category = category)
}

fun LocalCommandParser.parseExpenseQuery(n: String, today: LocalDate): AssistantAction? {
    // «траты на кофе 300 рублей» — это запись расхода, а не вопрос
    val amountTokens = RuTokenizer.tokenize(n)
    val hasAmount = amountTokens.withIndex().any { (i, t) ->
        t.isNumber && amountTokens.getOrNull(i + 1)?.norm?.let { it.startsWith("дн") || it.startsWith("недел") || it.startsWith("месяц") } != true
    }
    if (hasAmount && !n.contains("сколько") && !Regex("""(самы|на что|куда|по категориям)""").containsMatchIn(n)) return null
    val mode = when {
        Regex("""в среднем|средн\w+ (расход|трат)""").containsMatchIn(n) -> ReportMode.AVERAGE
        Regex("""(самы[ей]|самый|самая)\s+(большие|крупные|дорогие|большой|крупный|дорогой|большая|крупная|дорогая)\s+(расход|трат|покупк)|(расход|трат|покупк)\w*\s+(?:был\w*\s+)?(самы\w+)\s+(больш|крупн|дорог)""").containsMatchIn(n) -> ReportMode.TOP
        Regex("""(на что|куда)\s+(я\s+)?(больше всего\s+)?(трач|потрат|уход|ушл|спуска)""").containsMatchIn(n) -> ReportMode.BY_CATEGORY
        Regex("""по категориям""").containsMatchIn(n) && Regex("""(расход|трат)""").containsMatchIn(n) -> ReportMode.BY_CATEGORY
        Regex("""^(покажи|выведи|список|перечисли|какие)\s+(мои\s+|все\s+|были\s+)?(расход|трат|покупк)""").containsMatchIn(n) -> ReportMode.LIST
        Regex("""сколько.*(потрат|трат|расход|ушл|израсход|спустил|заплатил|отдал|вышл)|^(?:что|как)\s+(?:там\s+)?(?:по|с)\s+(?:деньгам|тратам|расходам|бюджету)""").containsMatchIn(n) -> ReportMode.TOTAL
        Regex("""^(мои\s+)?(расходы|траты)\s+(за|в|на)\s""").containsMatchIn(n) -> ReportMode.LIST
        // «Мои расходы», «траты», «все расходы» — подсказка с главного экрана: итог за этот месяц.
        // «Открой расходы» — та же просьба: раньше Нова отвечала «ничего не нашла по запросу».
        Regex("""^(?:(?:открой|открывай|запусти)\s+)?(?:(?:мои|все|всё|общие)\s+)*(?:расходы|траты)$""").containsMatchIn(n) -> ReportMode.TOTAL
        Regex("""(итог|сумма|бюджет)\s+(расходов|трат)""").containsMatchIn(n) -> ReportMode.TOTAL
        else -> return null
    }
    val category = Regex("""(?:потратил\w*|трат\w*|трачу|расход\w*|ушл\w*|спустил\w*|заплатил\w*|отдал\w*)\s+(?:на|в)\s+([а-я]+(?:\s[а-я]+)?)""").find(n)?.groupValues?.get(1)
        ?.split(" ")?.firstOrNull { it !in LocalCommandParser.PERIOD_WORDS }
        ?.takeIf { it !in setOf("что", "все", "всё", "это", "день", "сутки", "неделю", "месяц", "год", "среднем") }
        ?.let { word -> ExpenseCategories.categorize(word).takeIf { it != ExpenseCategories.OTHER } ?: word }
    monthRange(n, today)?.let { (from, to) -> return AssistantAction.QueryExpenses(null, from, to, category, mode) }
    Regex("""за\s+(?:последние\s+)?(\d+)\s+(дн|недел)""").find(n)?.let { m ->
        val k = m.groupValues[1].toLong()
        val days = if (m.groupValues[2].startsWith("недел")) k * 7 else k
        return AssistantAction.QueryExpenses(null, today.minusDays(days - 1), today, category, mode)
    }
    return AssistantAction.QueryExpenses(period(n), null, null, category, mode)
}

fun LocalCommandParser.monthRange(n: String, today: LocalDate): Pair<LocalDate, LocalDate>? {
    val m = Regex("""(?:в|за)\s+(январ|феврал|март|апрел|ма[йея]|июн|июл|август|сентябр|октябр|ноябр|декабр)\w*""").find(n) ?: return null
    val month = LocalCommandParser.MONTH_STEMS.indexOfFirst { m.groupValues[1].startsWith(it) } + 1
    if (month <= 0) return null
    val year = if (month > today.monthValue) today.year - 1 else today.year
    val from = LocalDate.of(year, month, 1)
    val to = minOf(from.withDayOfMonth(from.lengthOfMonth()), today)
    return from to to
}

fun LocalCommandParser.period(n: String): PeriodPreset = when {
    Regex("""\bсегодня""").containsMatchIn(n) -> PeriodPreset.TODAY
    Regex("""\bвчера""").containsMatchIn(n) -> PeriodPreset.YESTERDAY
    Regex("""(на этой|за эту|на текущей)\s+недел""").containsMatchIn(n) -> PeriodPreset.THIS_WEEK
    Regex("""(последн\w+|прошл\w+)\s+недел|за недел|за 7 дней|за семь дней""").containsMatchIn(n) -> PeriodPreset.LAST_7_DAYS
    Regex("""(прошлом|прошлый)\s+месяц""").containsMatchIn(n) -> PeriodPreset.LAST_MONTH
    Regex("""30 дней|тридцать дней|последний месяц""").containsMatchIn(n) -> PeriodPreset.LAST_30_DAYS
    Regex("""(этом|этот|текущем)\s+год|за год""").containsMatchIn(n) -> PeriodPreset.THIS_YEAR
    Regex("""за вс[её] время|вообще|всего""").containsMatchIn(n) -> PeriodPreset.ALL
    else -> PeriodPreset.THIS_MONTH
}

// --- План на день -----------------------------------------------------
fun LocalCommandParser.amountIn(n: String): Double? =
    Regex("""(\d+(?:\.\d+)?)""").findAll(DevicePhrases.digitize(n)).map { it.groupValues[1].toDouble() }
        .filter { it > 0 }.maxOrNull()

fun LocalCommandParser.rub(v: Double) = Money.format(Money.toMinor(v), "RUB")

fun LocalCommandParser.parseLife(original: String, n: String, now: Instant, zone: ZoneId, today: LocalDate): AssistantPlan? {
    // Вопросы о доходах: «сколько я заработал в этом месяце», «мои доходы».
    if (Regex("""^(?:сколько\s+(?:я\s+)?(?:заработал\w*|получил\w*)|(?:мои|какие|покажи)\s+доход\w*|доход\w*\s+за)""").containsMatchIn(n)) {
        val q = parseExpenseQuery("сколько я потратила " + n.replace(Regex("""^.*?(заработал\w*|получил\w*|доход\w*)\s*"""), ""), today)
            as? AssistantAction.QueryExpenses
        val base = q ?: AssistantAction.QueryExpenses(PeriodPreset.THIS_MONTH, null, null, null, ReportMode.TOTAL)
        return plan(base.copy(category = ExpenseCategories.INCOME, mode = ReportMode.TOTAL))
    }
    // «Что я сегодня придумал», «какие идеи я записал» — это список записей, а не поиск по словам.
    Regex("""^(?:что|чего)\s+я\s+(?:сегодня\s+|вчера\s+|за\s+день\s+)?(придумал\w*|напридумывал\w*|сочинил\w*|записал\w*|написал\w*)(?:\s+(?:сегодня|вчера|за\s+день))?$""").find(n)?.let { m ->
        val ideas = Regex("""придумал|сочинил""").containsMatchIn(m.groupValues[1])
        return plan(AssistantAction.QueryNotes(if (ideas) NoteKind.IDEA else null))
    }
    // Разделы самого приложения и список последних записей — голосом, без открытия экрана.
    Regex("""^(?:(?:открой|покажи|перечисли|найди|поищи|прочитай)(?:\s+и\s+(?:прочитай|покажи|перечисли))?\s+(?:(?:мне|мои|все|последние)\s+)*(заметки|идеи|записи)|(?:какие|что)\s+(?:у меня\s+)?(?:есть\s+)?(?:(?:мои|последние)\s+)?(заметки|идеи|записи)|мои\s+(заметки|идеи|записи)|(заметки|идеи|записи))(?:\s+(?:я\s+)?(?:записал\w*|придумал\w*|сохранил\w*|создал\w*|написал\w*)(?:\s+(?:сегодня|вчера|за\s+день|за\s+неделю))?)?$""").find(n)?.let { m ->
        val word = m.groupValues.drop(1).first { it.isNotEmpty() }
        val kind = when (word) {
            "идеи" -> NoteKind.IDEA
            "записи" -> null
            else -> NoteKind.NOTE
        }
        return plan(AssistantAction.QueryNotes(kind))
    }
    // Что в списке покупок — это список покупок, а не поиск по заметкам.
    if (Regex("""^(?:что\s+(?:у меня\s+)?(?:в|во)\s+|покажи\s+|открой\s+|какой\s+|мой\s+)?списо?к\w*\s+покупок$""").containsMatchIn(n)) {
        return plan(AssistantAction.QueryList(ShoppingItem.DEFAULT_LIST))
    }
    // Долги и накопления — вопросы.
    if (Regex("""^(?:кто\s+(?:мне\s+)?должен|кому\s+я\s+должен|мои\s+долги|покажи\s+долги|долги$)""").containsMatchIn(n)) {
        return plan(AssistantAction.Search("долги", listOf("долги", "должен"), setOf(RecordType.NOTE)))
    }
    if (Regex("""^(?:сколько\s+(?:я\s+)?(?:накопил\w*|отложил\w*)|мои\s+накопления)""").containsMatchIn(n)) {
        return plan(AssistantAction.Search("накопления", listOf("накопления"), setOf(RecordType.NOTE)))
    }

    val amount = amountIn(n)
    // Доход: «зарплата пришла 80000», «получил 5000 от Саши», «заработала 3000 на фрилансе».
    val incomeWords = Regex("""\b(?:зарплат\w*|зп|аванс|преми\w*|бонус\w*|стипенди\w*|пенси\w*|кэшб[эе]к|кешб[эе]к|дивиденд\w*|гонорар\w*)\b""")
    val incomeVerbs = Regex("""^(?:мне\s+)?(?:получил\w*|заработал\w*|пришл\w*|пришел|поступил\w*|начислил\w*|перевели мне|мне перевели|мне скинули|скинули мне|вернули|продал\w*)\b""")
    if (amount != null && (incomeWords.containsMatchIn(n) || incomeVerbs.containsMatchIn(n)) &&
        !Regex("""\b(?:должен|должна|долг)\b""").containsMatchIn(n)
    ) {
        val src = Regex("""\b((?:от|за)\s+.+)$""").find(n)?.let { sub(original, it.groups[1]!!).replaceFirstChar { c -> c.uppercase() } }
            ?: incomeWords.find(n)?.value?.replaceFirstChar { it.uppercase() } ?: "Доход"
        val date = dates.parse(original, today).spec.date?.takeIf { !it.isAfter(today) } ?: today
        return plan(AssistantAction.CreateExpense(Money.toMinor(amount), "RUB", ExpenseCategories.INCOME, src.trim(), date))
    }
    // Долги: «Саша должен мне 500», «мне должны 2000», «я должен Пете 300», «дал в долг Саше 1000», «занял у Пети 500».
    run {
        val debt: String? = Regex("""^(.+?)\s+(должен|должна|должны)\s+мне\b""").find(n)?.let { "${sub(original, it.groups[1]!!).replaceFirstChar { c -> c.uppercase() }} ${it.groupValues[2]} мне" }
            ?: Regex("""^мне\s+(?:должен|должна|должны)\s*([а-я]+)?""").find(n)?.let { m -> m.groups[1]?.takeIf { !it.value.first().isDigit() }?.let { "${sub(original, it).replaceFirstChar { c -> c.uppercase() }} должен мне" } ?: "Мне должны" }
            ?: Regex("""^я\s+(?:должен|должна)\s+([а-я]+(?:\s[а-я]+)?)""").find(n)?.let { "Я должен ${sub(original, it.groups[1]!!)}" }
            // Падеж имени не меняем — сохраняем фразу как сказана: «Дал в долг Саше», «Занял у Пети».
            ?: Regex("""^(?:дал\w*|одолжил\w*)\s+(?:в\s+долг\s+)?([а-я]+)""").find(n)?.takeIf { n.contains("долг") || n.startsWith("одолжил") }?.let { "Дал в долг ${sub(original, it.groups[1]!!)}" }
            ?: Regex("""^(?:занял\w*|взял\w*\s+в\s+долг)\s+у\s+([а-я]+)""").find(n)?.let { "Занял у ${sub(original, it.groups[1]!!)}" }
        if (debt != null) {
            val text = if (amount != null) "$debt ${rub(amount)} (${RuFormat.date(today, today)})" else debt
            return AssistantPlan("", listOf(AssistantAction.AppendNote(TargetRef(null, "Долги", setOf(RecordType.NOTE)), text, titleIfNew = "Долги")))
        }
        Regex("""^(.+?)\s+(?:вернул\w*|отдал\w*)\s+(?:мне\s+)?долг""").find(n)?.let {
            val who = sub(original, it.groups[1]!!).replaceFirstChar { c -> c.uppercase() }
            return AssistantPlan("", listOf(AssistantAction.AppendNote(TargetRef(null, "Долги", setOf(RecordType.NOTE)),
                "$who вернул долг${amount?.let { a -> " ${rub(a)}" } ?: ""} (${RuFormat.date(today, today)})", titleIfNew = "Долги")))
        }
    }
    // Накопления: «отложи 10000 на отпуск», «отложила 5000».
    Regex("""^(?:отложи\w*|откладываю|накопил\w*|положи\w*\s+в\s+копилку)\b(.*)$""").find(n)?.takeIf { amount != null }?.let { m ->
        val goal = Regex("""\bна\s+(.+)$""").find(m.groupValues[1])?.groupValues?.get(1)?.let { " — на $it" } ?: ""
        return AssistantPlan("", listOf(AssistantAction.AppendNote(TargetRef(null, "Накопления", setOf(RecordType.NOTE)),
            "${rub(amount!!)}$goal (${RuFormat.date(today, today)})", titleIfNew = "Накопления")))
    }
    // День рождения: «у Маши день рождения 12 октября», «день рождения мамы 5 мая» — каждый год + память.
    (Regex("""^(?:у\s+)?([а-я]+(?:\s[а-я]+)?)\s+(?:день рождения|др|днюха)\s+(.+)$""").find(n)
        ?.takeIf { it.groupValues[1] !in setOf("мой", "моя", "меня", "у меня", "наш") && !Regex("""^(?:напомни|запомни|запиши|добавь|поставь)""").containsMatchIn(it.groupValues[1]) }
        ?: Regex("""^(?:(?:напомни(?:\s+мне)?|запомни|запиши)\s+(?:про\s+|о\s+|об\s+|что\s+)?)?(?:день рождения|др)\s+(?:у\s+)?([а-я]+(?:\s[а-я]+)?)\s+(.+)$""").find(n))?.let { m ->
        // Имя остаётся в родительном падеже, как сказано: «у Маши» → «День рождения Маши».
        val who = sub(original, m.groups[1]!!)
        val spec = dates.parse(m.groupValues[2], today).spec
        val date = spec.date ?: return@let
        val trigger = java.time.ZonedDateTime.of(date, java.time.LocalTime.of(9, 0), zone).toInstant()
            .let { if (it.isAfter(now)) it else java.time.ZonedDateTime.of(date.plusYears(1), java.time.LocalTime.of(9, 0), zone).toInstant() }
        val title = "День рождения $who"
        return AssistantPlan("", listOf(
            AssistantAction.CreateReminder(title, trigger, Recurrence(Recurrence.Frequency.YEARLY, time = java.time.LocalTime.of(9, 0), month = date.monthValue, dayOfMonth = date.dayOfMonth)),
            AssistantAction.Remember("День рождения $who — ${date.dayOfMonth} ${LocalCommandParser.RU_MONTHS_GEN[date.monthValue - 1]}", "person"),
        ))
    }
    // Покупки: «купи молоко, яйца и хлеб», «надо купить молоко яйца и хлеб», «запиши купить хлеб»
    // → в «Покупки» отдельными пунктами. Это не заметка и не задача.
    Regex("""^(?:(запиши|запомни|добавь|внеси|сохрани|не\s+забудь)\s+)?(?:купи|купить|надо купить|нужно купить|не забыть купить|докупи|докупить|закажи)\s+(.+)$""").find(n)?.let { m ->
        val recorded = m.groups[1]?.value != null
        val rest = sub(original, m.groups[2]!!)
        if (!dates.parse(rest, today).spec.isEmpty || amount != null) return@let
        // «надо купить подарок маме, добавь задачу» — исходная команда важнее перечисления.
        if (Regex("""^(?:добавь|запиши|внеси|создай|поставь)\s+(?:это\s+)?(?:в\s+)?(?:задач|покупк|список|дела)""").containsMatchIn(n)) return@let
        val items = shoppingItems(rest)
        // Один пункт без глагола записи («купить корм коту») остаётся задачей: так человек
        // формулирует дело. «Запиши купить хлеб» — уже просьба внести покупку в список.
        if (items.isNotEmpty() && (recorded || items.size >= 2)) {
            return AssistantPlan("", listOf(AssistantAction.AddToList(ShoppingItem.DEFAULT_LIST, items)))
        }
    }
    return null
}

/** «молоко, яйца и хлеб» / «молоко яйца и хлеб» (без запятых, как пишет распознавание речи) → пункты. */
fun LocalCommandParser.shoppingItems(text: String): List<String> {
    // Без запятых по пробелам делим только перечисление с «и» в конце («молоко яйца и хлеб»),
    // иначе «корм коту» развалился бы на «корм» и «коту».
    val spaceSplit = !text.contains(',') && Regex("""\s+и\s+""").containsMatchIn(text)
    return text.split(Regex("""\s*,\s*|\s+и\s+|\s*;\s*""")).map { it.trim() }.filter { it.isNotEmpty() }.flatMap { chunk ->
        val words = chunk.split(Regex("""\s+"""))
        // «зелёный чай» — одна позиция (прилагательное + существительное); «молоко яйца» — две.
        val hasAdjective = words.any { Regex("""(?:ый|ий|ой|ая|яя|ое|ее|ые|ие)$""").containsMatchIn(RuTokenizer.normalize(it)) }
        val hasPreposition = words.any { RuTokenizer.normalize(it) in setOf("для", "на", "в", "с", "из", "без", "по") }
        if (spaceSplit && words.size in 2..6 && !hasAdjective && !hasPreposition && words.none { it.any(Char::isDigit) }) words else listOf(chunk)
    }.map { it.replaceFirstChar { c -> c.uppercase() } }
}

// --- Отправка заметки в мессенджер или на почту -----------------------------

/**
 * «Отправь последнюю заметку на почту», «поделись заметкой про борщ в телеграм».
 * Отправляет саму запись, а не свободный текст — для свободного текста есть «отправь в телеграм …».
 */
fun LocalCommandParser.parseExpense(original: String, n: String, today: LocalDate, prev: AssistantAction?): AssistantPlan? {
    // «Поставь лимит на продукты 20000» — это не трата (лимитов в Нова нет), выдумывать расход нельзя.
    if (Regex("""(?:^|\s)(?:лимит|бюджет)\w*""").containsMatchIn(n)) return null
    val tokens = RuTokenizer.tokenize(original)
    val hasVerb = tokens.any { t -> LocalCommandParser.SPEND_PREFIXES.any { t.norm.startsWith(it) } }
    val explicit = Regex("""^(?:запиши|добавь|внеси)?\s*(?:расход|трату|покупку|траты)\b""").containsMatchIn(n)
    // Длинный чужой текст (перевод статьи, OCR, цитата) — не команда записать трату, даже если
    // в нём есть числа, «на» и слова вроде «здоровье» или «мероприятие». Раньше из перевода
    // новости появлялись расходы «23 ₽ — Здоровье» и «10 ₽ — Питомцы».
    val commandStart = Regex(
        """^(?:нова[,\s]+)?(?:я\s+)?(?:запиши|записать|добавь|добавить|внеси|внести|сохрани|отметь|потратил|потратила|потратили|заплатил|заплатила|заплатили|купил|купила|купили|отдал|отдала|отдали|оплатил|оплатила|оплатили|потратила|потратил|скинул|скинула|перевел|перевела|перевёл|потрачено|расход|траты|трата)\b""",
    ).containsMatchIn(n)
    if (tokens.size > 10 && !explicit && !commandStart) return null
    val amountIdx = pickAmount(tokens)
    val continuesExpense = prev is AssistantAction.CreateExpense
    if (amountIdx == null) {
        // «потратила на продукты» — сумма не названа: спросим
        // «Оплатить кредит», «заплатить за интернет» — намерение (задача), а не рассказ о трате: суммы не спрашиваем.
        val onlyInfinitive = hasVerb && !explicit && tokens.filter { t -> LocalCommandParser.SPEND_PREFIXES.any { t.norm.startsWith(it) } }.all { it.norm.endsWith("ть") || it.norm.endsWith("ться") }
        if (onlyInfinitive) return null
        if ((hasVerb || explicit) && !n.contains("сколько")) {
            val desc = descriptionFrom(tokens, null)
            if (desc.isNotEmpty() || explicit) {
                val date = dates.parse(original, today).spec.date?.takeIf { !it.isAfter(today) } ?: today
                val cat = ExpenseCategories.categorize(desc.ifEmpty { original })
                return AssistantPlan("", emptyList(), slot = SlotRequest.ExpenseAmount(cat, desc, date, "Сколько потратили${if (desc.isNotEmpty()) " на «$desc»" else ""}?"))
            }
        }
        return null
    }
    val amount = tokens[amountIdx].number?.takeIf { it > 0 && it <= Money.MAX_AMOUNT } ?: return null
    val currencyNext = Money.currencyWords.containsKey(tokens.getOrNull(amountIdx + 1)?.norm)
    // «Какая игра стала игрой года в 2026 году» — год, а не сумма: без валюты и глагола траты
    // такое число деньгами не считаем, иначе вопрос превращается в расход.
    if (!currencyNext && !hasVerb && !explicit && amount >= 1900 && amount <= 2100 &&
        Regex("""(?:^|\s)(?:год|году|года|годов|годам|годами|годах)(?:\s|$)""").containsMatchIn(n)
    ) return null
    // Вопрос — не рассказ о трате.
    if (original.trim().endsWith("?")) return null
    val desc = descriptionFrom(tokens, amountIdx)
    val categoryHit = ExpenseCategories.categorize(desc.ifEmpty { original }) != ExpenseCategories.OTHER
    val hasPrep = tokens.any { it.norm == "на" || it.norm == "за" }
    val shortPhrase = tokens.size <= 7
    // Без глагола траты, слова «расход» и валюты принимаем только короткую фразу вроде
    // «такси 380», «в аптеке 650». Продолжение предыдущей траты — тоже только короткое.
    val accept = hasVerb || explicit || currencyNext ||
        (categoryHit && shortPhrase && (hasPrep || tokens.size <= 7)) ||
        (continuesExpense && shortPhrase)
    if (!accept) return null
    val currency = if (currencyNext) Money.currencyWords.getValue(tokens[amountIdx + 1].norm) else "RUB"
    val date = dates.parse(original, today).spec.date?.takeIf { !it.isAfter(today) } ?: (prev as? AssistantAction.CreateExpense)?.date ?: today
    // «Заправился на 2500» — описание берём из глагола.
    val finalDesc = desc.ifEmpty { LocalCommandParser.VERB_DESCRIPTIONS.entries.firstOrNull { (k, _) -> tokens.any { it.norm.startsWith(k) } }?.value.orEmpty() }
    val byDesc = ExpenseCategories.categorize(finalDesc.ifEmpty { original })
    // «Перевёл маме 5000», «скинула Оле 300» — это перевод, даже если описание — просто имя.
    val category = if (byDesc == ExpenseCategories.OTHER && tokens.any { t -> LocalCommandParser.TRANSFER_VERBS.any { t.norm.startsWith(it) } }) "Переводы" else byDesc
    return plan(AssistantAction.CreateExpense(Money.toMinor(amount), currency, category, finalDesc, date))
}

/** Описание покупки: после «на»/«за», иначе значимые слова фразы. */
fun LocalCommandParser.descriptionFrom(tokens: List<Tok>, amountIdx: Int?): String {
    fun skip(t: Tok, i: Int) = i == amountIdx || t.isNumber || t.isTime || Money.currencyWords.containsKey(t.norm) ||
        LocalCommandParser.SPEND_PREFIXES.any { t.norm.startsWith(it) } || t.norm in LocalCommandParser.FILLER || t.norm in LocalCommandParser.DATE_WORDS ||
        t.norm in setOf("расход", "трату", "покупку", "траты", "запиши", "добавь", "внеси")
    val na = tokens.indices.firstOrNull { i -> (tokens[i].norm == "на" || tokens[i].norm == "за") && tokens.drop(i + 1).any { !skip(it, -1) } }
    val source = if (na != null) tokens.drop(na + 1).mapIndexed { i, t -> Pair(na + 1 + i, t) } else tokens.mapIndexed { i, t -> Pair(i, t) }
    return source.filter { (i, t) -> !skip(t, i) && t.norm !in LocalCommandParser.PREPOSITIONS }
        .joinToString(" ") { it.second.text }.trim()
}

fun LocalCommandParser.pickAmount(tokens: List<Tok>): Int? {
    tokens.forEachIndexed { i, t -> if (t.isNumber && Money.currencyWords.containsKey(tokens.getOrNull(i + 1)?.norm)) return i }
    tokens.forEachIndexed { i, t ->
        val next = tokens.getOrNull(i + 1)?.norm
        val prev = tokens.getOrNull(i - 1)?.norm
        val beforePrev = tokens.getOrNull(i - 2)?.norm.orEmpty()
        val vAfterSpend = (prev == "в" || prev == "во") && LocalCommandParser.SPEND_PREFIXES.any { beforePrev.startsWith(it) }
        val dayOfMonth = next == "числа" || next == "число" || next == "го" || next == "-го"
        if (t.isNumber && next !in LocalCommandParser.TIME_WORDS && !dayOfMonth && (vAfterSpend || (prev != "в" && prev != "во")) && next !in LocalCommandParser.MONTHS_GEN && !t.isTime) return i
    }
    return null
}

// --- События с датой/временем: «у меня завтра встреча в 15:00», «в пятницу сдать отчёт» -----
