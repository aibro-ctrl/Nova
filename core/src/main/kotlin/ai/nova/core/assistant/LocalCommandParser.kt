package ai.nova.core.assistant

import ai.nova.core.model.NoteKind
import ai.nova.core.model.RecordType
import ai.nova.core.nlp.Calculator
import ai.nova.core.nlp.Money
import ai.nova.core.nlp.RuDateTimeParser
import ai.nova.core.nlp.RuTokenizer
import ai.nova.core.nlp.SmallTalk
import ai.nova.core.nlp.Rx
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

/** Все шаблоны этого файла компилируются с Unicode-границами слов (см. [Rx]). */
internal fun Regex(pattern: String): kotlin.text.Regex = Rx.of(pattern)
internal fun Regex(pattern: String, option: RegexOption): kotlin.text.Regex = Rx.of(pattern, option == RegexOption.IGNORE_CASE)

/**
 * Локальное понимание речи — основной режим работы (без облачного AI и без интернета).
 *
 * Как устроено:
 *  1. Фраза очищается от вежливых слов и обращений («слушай», «пожалуйста», «можешь…»).
 *  2. Составная фраза делится на части по союзам перед новыми командами
 *     («запиши расход 500 на такси и напомни завтра позвонить маме»).
 *  3. Каждая часть проходит правила намерений в порядке приоритета — от вопросов и запросов к созданию записей;
 *     слоты (сумма, дата, время, категория, цель) извлекаются русскими парсерами чисел и дат.
 *  4. Если данных не хватает — возвращается [SlotRequest] (ассистент спросит и дозаполнит).
 *
 * Результат — те же структурированные действия, что возвращает облачный AI: они проходят общий исполнитель.
 */
class LocalCommandParser(internal val dates: RuDateTimeParser = RuDateTimeParser()) {

    fun parse(rawInput: String, now: Instant, zone: ZoneId): AssistantPlan? {
        // «семнадцать ноль ноль», «пол шестого», «без пятнадцати восемь» → цифры
        val input = ai.nova.core.nlp.SpokenTime.normalize(rawInput)
        parseCleaned(input, now, zone)?.let { return it }
        // В живом разговоре фразы часто начинаются с союза: «и добавь задачу…», «ещё запиши расход…».
        val bare = input.trim().replace(LEADING_CONJUNCTION, "")
        return if (bare != input.trim() && bare.isNotBlank()) parseCleaned(bare, now, zone) else null
    }

    internal fun parseCleaned(input: String, now: Instant, zone: ZoneId): AssistantPlan? {
        var text = cleanup(input)
        if (text.isEmpty()) return null
        val today = now.atZone(zone).toLocalDate()
        // «мне надо сходить на стрижку, запиши задачу» — команда в конце фразы
        // «завтра схожу в парикмахерскую, запиши» — голое «запиши» в конце: понятная команда внутри — её, иначе задача
        TRAILING_BARE.find(text)?.let { m ->
            val body = m.groupValues[1].trim()
            if (body.isNotEmpty() && !TRAILING_TASK.containsMatchIn(text)) {
                val inner = parseCleaned(body, now, zone)
                if (inner != null && inner.actions.isNotEmpty() && inner.actions.none { it is AssistantAction.Search || it is AssistantAction.Clarify }) return inner
                text = "добавь задачу $body"
            }
        }
        TRAILING_TASK.find(text)?.let { m ->
            val body = m.groupValues[1].replace(Regex("""^(?:(?:мне|нам)\s+)?(?:надо|нужно|необходимо|пора)\s+""", RegexOption.IGNORE_CASE), "").trim()
            if (body.isNotEmpty()) text = "добавь задачу $body"
        }

        // «Напомни в 7 утра и в 7 вечера пить таблетки» — два напоминания с одним текстом.
        TWO_TIMES.find(text)?.let { m ->
            val head = m.groupValues[1]
            val rest = m.groupValues[4]
            val first = parseCleaned("$head ${m.groupValues[2]} $rest", now, zone)
            val second = parseCleaned("$head ${m.groupValues[3]} $rest", now, zone)
            if (first != null && second != null && first.actions.size == 1 && second.actions.size == 1 &&
                first.actions.single() is AssistantAction.CreateReminder && second.actions.single() is AssistantAction.CreateReminder
            ) return AssistantPlan("", first.actions + second.actions)
        }

        wholePhrase(text, now, zone)?.let { return it }

        val clauses = smartClauses(text, now, zone, today)
        val actions = ArrayList<AssistantAction>()
        val rejected = ArrayList<String>()
        var slot: SlotRequest? = null
        var reply = ""
        var preface = ""
        var followUp = false
        var prev: AssistantAction? = null
        var prevDue: LocalDate? = null
        var prevClause = ""
        for (clause in clauses) {
            val plan = parseClause(clause, now, zone, today, prev)
            if (plan == null) {
                if (clauses.size == 1) return null
                rejected += "не поняла «${clause.take(60)}»"
                continue
            }
            // «Завтра купить продукты и забрать посылку» — вторая задача без даты получает дату первой.
            val carry = if (prevDue != null && dateLeads(prevClause, today) && dates.parse(clause, today).spec.isEmpty) prevDue else null
            val carried = plan.actions.map { a ->
                if (a is AssistantAction.CreateTask && a.dueDate == null && carry != null) a.copy(dueDate = carry) else a
            }
            val carriedSlot = plan.slot?.let { s ->
                if (s is SlotRequest.SaveAsTask && carry != null) {
                    s.copy(actions = s.actions.map { if (it.dueDate == null) it.copy(dueDate = carry) else it })
                } else s
            }
            prevClause = clause
            actions += carried
            // Несколько похожих на задачи фраз в одном предложении подтверждаем одним вопросом.
            slot = mergeSlots(slot, carriedSlot)
            if (reply.isEmpty()) reply = plan.reply
            if (preface.isEmpty()) preface = plan.preface
            followUp = followUp || plan.expectFollowUp
            prev = carried.lastOrNull() ?: prev
            prevDue = carried.lastOrNull()?.let { (it as? AssistantAction.CreateTask)?.dueDate }
                ?: (carriedSlot as? SlotRequest.SaveAsTask)?.actions?.lastOrNull()?.dueDate
                ?: prevDue
        }
        if (actions.isEmpty() && slot == null && reply.isEmpty()) return null
        return AssistantPlan(reply, actions, followUp, rejected = rejected, slot = slot, preface = preface)
    }

    /** Дозаполнение недостающих данных ответом пользователя. null — ответ не подходит (это новая команда). */
    fun fillSlot(slot: SlotRequest, answer: String, now: Instant, zone: ZoneId): AssistantPlan? {
        val text = cleanup(ai.nova.core.nlp.SpokenTime.normalize(answer))
        val today = now.atZone(zone).toLocalDate()
        return when (slot) {
            is SlotRequest.ExpenseAmount -> {
                val tokens = RuTokenizer.tokenize(text)
                val idx = pickAmount(tokens) ?: return null
                val amount = tokens[idx].number?.takeIf { it > 0 } ?: return null
                if (tokens.size > 4 && triggerAt(text)) return null
                val currency = tokens.getOrNull(idx + 1)?.norm?.let { Money.currencyWords[it] } ?: "RUB"
                plan(AssistantAction.CreateExpense(Money.toMinor(amount), currency, slot.category, slot.description, slot.date))
            }
            is SlotRequest.ReminderTime -> {
                val parsed = dates.parse(text, today)
                if (parsed.spec.isEmpty) return null
                // «сегодня» или «на следующей неделе» без часа — уточняем время, а не ставим на 9 утра.
                if (parsed.spec.time == null && parsed.spec.offset == null) {
                    val day = if (todayWithoutTime(parsed.spec, today)) " сегодня" else ""
                    return AssistantPlan("", emptyList(), slot = slot.copy(question = "Во сколько$day? Например: ${exampleTime(now, zone)}."))
                }
                // «Напоминай раз в 10 дней» → период из первого вопроса сохраняется, из ответа берём час.
                val recurrence = slot.recurrence?.let { rule -> rule.copy(time = parsed.spec.time ?: rule.time) }
                    ?: dates.effectiveRecurrence(parsed.spec)
                val trigger = dates.resolveTrigger(parsed.spec.copy(recurrence = recurrence), now, zone) ?: return null
                if (!trigger.isAfter(now)) return AssistantPlan("", emptyList(), slot = slot.copy(question = "Это время уже прошло. Когда напомнить? Например: ${exampleTime(now, zone)}."))
                plan(AssistantAction.CreateReminder(slot.text, trigger, recurrence))
            }
            is SlotRequest.AlarmTime -> {
                val parsed = DevicePhrases.alarmTime(text) ?: return null
                plan(AssistantAction.Device(DeviceCommand.Alarm(parsed.first, "", parsed.second.ifEmpty { slot.days })))
            }
            is SlotRequest.SaveAsNote -> when {
                isYes(text) -> plan(noteFromText(slot.text))
                isNo(text) -> AssistantPlan("Хорошо, не сохраняю.", emptyList())
                else -> null
            }
            is SlotRequest.ListItems -> {
                // Ответ — это новая команда («поставь таймер»), а не пункты списка.
                if (startsWithCommand(text) && !Regex("""^(?:добавь|запиши|внеси)\b""").containsMatchIn(RuTokenizer.normalize(text))) return null
                val raw = text.replace(Regex("""^(?:добавь|запиши|внеси)\s+(?:туда\s+|в него\s+)?""", RegexOption.IGNORE_CASE), "")
                val items = SpecialCommands.splitItems(raw)
                if (items.isEmpty()) null else plan(AssistantAction.AddToList(slot.listName, items))
            }
            is SlotRequest.RememberFact -> when {
                isYes(text) -> plan(AssistantAction.Remember(slot.content, slot.category))
                isNo(text) -> AssistantPlan("Хорошо, не запоминаю.", emptyList())
                else -> null
            }
            is SlotRequest.SaveAsTask -> when {
                isYes(text) -> AssistantPlan("", slot.actions)
                isNo(text) -> AssistantPlan("Хорошо, не записываю.", emptyList())
                else -> null
            }
        }
    }

    // =====================================================================
    // Подготовка текста
    // =====================================================================

    internal fun cleanup(s: String): String {
        var t = s.trim().trimEnd('.', '!')
        repeat(3) {
            t = t.replace(
                Regex("""^(?:пожалуйста|слушай|послушай|ну|а|так|короче|значит|смотри|эй|окей|ок|будь добра|будь другом|можешь|могла бы ты|не могла бы ты|ты можешь|мне нужно чтобы ты|сделай так чтобы|сделай так, чтобы)[,\s]+""", RegexOption.IGNORE_CASE), "",
            ).trim()
        }
        // «Молодец, поставь таймер на 5 минут» — похвалу отрезаем, если за ней команда.
        t = t.replace(Regex("""^(?:ты\s+)?(?:спасибо|молодец|умница|отлично|супер|круто|класс)[,!\s]+(?!(?:ты|нова|моя|большое|огромное|тебе|вам|за|родная|дорогая|солнышко|спасибо|молодец|умница)(?:[\s,!]|$))(?=\S)""", RegexOption.IGNORE_CASE), "").trim()
        t = t.replace(Regex("""[,\s]+пожалуйста[.!?]?$""", RegexOption.IGNORE_CASE), "").trim()
        // «можешь добавить задачу…» → «добавь задачу…»
        val first = t.substringBefore(' ')
        INFINITIVES[RuTokenizer.normalize(first)]?.let { imp -> t = imp + t.substring(first.length) }
        // «добавь дело позвонить в банк», «запиши в дела…» — это задача.
        t = t.replace(Regex("""^(?:добавь|запиши|создай|внеси)\s+(?:в\s+)?(?:дело|дела|список дел)[:,]?\s+""", RegexOption.IGNORE_CASE), "добавь задачу ")
        return t
    }

    /** Разделяет составную фразу на отдельные команды. */
    /** Дата в начале фразы («завтра купить…», «в субботу убраться…») относится ко всему перечислению после неё. */
    internal fun dateLeads(clause: String, today: LocalDate): Boolean {
        val words = cleanup(clause).substringAfterLast(", ").split(Regex("""\s+"""))
        return (1..minOf(3, words.size - 1)).any { k ->
            val head = words.take(k).joinToString(" ")
            val parsed = dates.parse(head, today)
            parsed.spec.date != null && parsed.remainder.isBlank()
        }
    }

    fun splitClauses(text: String): List<String> {
        val parts = text.split(Regex("""\s*;\s*|(?<=[.!?])\s+"""))
            .flatMap { splitByConjunction(it) }
            .map { it.trim().trim(',', '.', ';').trim() }
            .filter { it.isNotEmpty() }
        return parts.ifEmpty { listOf(text) }
    }

    /**
     * Умное деление длинной фразы: «Потратил 200 на кофе, нужно сходить в зал в понедельник, забрать дочь из садика»
     * → три команды. Перебираются все способы разрезать фразу по запятым и союзам (и, а, потом, затем…),
     * и выбирается тот, где больше всего частей понятны как отдельные команды, а непонятных кусков нет.
     * Так «купи молоко, яйца и хлеб» остаётся одним списком, а «расход 500 на кофе и круассан» — одним расходом.
     */
    fun smartClauses(text: String, now: Instant, zone: ZoneId, today: LocalDate): List<String> =
        text.split(Regex("""\s*;\s*|(?<=[.!?])\s+""")).map { it.trim() }.filter { it.isNotEmpty() }
            .flatMap { segment(it, now, zone, today) }
            .map { it.trim().trim(',', '.', ';').trim() }
            .filter { it.isNotEmpty() }
            .ifEmpty { listOf(text) }

    internal fun segment(part: String, now: Instant, zone: ZoneId, today: LocalDate): List<String> {
        // «напомни, что надо…», «запиши, чтобы…» — придаточное после запятой не отдельная команда.
        val seps = SEGMENT_SEP.findAll(part).filterNot { it.value.trim() == "," && SUBORDINATE.containsMatchIn(part.substring(it.range.last + 1)) }.toList()
        if (seps.isEmpty()) return listOf(part)
        if (seps.size > MAX_SEPARATORS) return splitByConjunction(part)
        val starts = listOf(0) + seps.map { it.range.last + 1 }
        val ends = seps.map { it.range.first } + part.length
        val pieces = starts.size
        val cache = HashMap<String, Double>()
        fun score(from: Int, to: Int): Double {
            val g = part.substring(starts[from], ends[to - 1]).trim().trim(',').trim()
            return cache.getOrPut(g) { groupScore(g, now, zone, today) }
        }
        val best = DoubleArray(pieces + 1) { Double.NEGATIVE_INFINITY }
        val back = IntArray(pieces + 1)
        best[0] = 0.0
        for (i in 1..pieces) {
            for (j in 0 until i) {
                if (best[j] == Double.NEGATIVE_INFINITY) continue
                val v = best[j] + score(j, i)
                if (v > best[i] + 1e-9) { best[i] = v; back[i] = j }
            }
        }
        val groups = ArrayList<String>()
        var i = pieces
        var allUnderstood = true
        while (i > 0) {
            val j = back[i]
            if (score(j, i) < 0) allUnderstood = false
            groups.add(0, part.substring(starts[j], ends[i - 1]))
            i = j
        }
        // Хоть один кусок непонятен — фразу целиком не режем (её может дописать мозговой штурм или AI).
        return if (allUnderstood) groups else splitByConjunction(part)
    }

    /** Насколько кусок фразы похож на самостоятельную команду: понятная команда — плюс, непонятный кусок — штраф. */
    internal fun groupScore(g: String, now: Instant, zone: ZoneId, today: LocalDate): Double {
        if (g.isBlank()) return -5.0
        val plan = parseClause(g, now, zone, today, null) ?: return -3.0
        if (plan.actions.isEmpty()) return if (plan.slot != null) 0.5 else -3.0
        return plan.actions.sumOf { a ->
            when (a) {
                is AssistantAction.Search -> 0.4
                else -> 1.0
            }
        }
    }

    internal fun splitByConjunction(text: String): List<String> {
        val result = ArrayList<String>()
        val sep = Regex(""",?\s+(?:и ещё|и еще|и также|а также|а ещё|а еще|а потом|и потом|после этого|потом|затем|ещё|еще|и)\s+|,\s+""")
        var start = 0
        for (m in sep.findAll(text)) {
            val rest = text.substring(m.range.last + 1)
            val nextWord = RuTokenizer.normalize(rest.trimStart().substringBefore(' '))
            val restTokens = RuTokenizer.tokenize(rest)
            val startsWithAmount = restTokens.firstOrNull()?.isNumber == true &&
                (Money.currencyWords.containsKey(restTokens.getOrNull(1)?.norm) || restTokens.getOrNull(1)?.norm == "на")
            if (nextWord in TRIGGERS || startsWithAmount) {
                result += text.substring(start, m.range.first)
                start = m.range.last + 1
            }
        }
        result += text.substring(start)
        return result
    }

    internal fun triggerAt(text: String): Boolean = RuTokenizer.normalize(text).split(" ").firstOrNull() in TRIGGERS

    /** Начинается ли фраза с команды (после вежливых слов) — тогда это не ответ на уточнение. */
    fun startsWithCommand(text: String): Boolean {
        val t = RuTokenizer.normalize(cleanup(text))
        val first = t.split(" ").firstOrNull().orEmpty()
        return first in TRIGGERS || first in setOf("надо", "нужно", "создай", "покажи", "найди", "что", "какие", "давай", "список")
    }

    // =====================================================================
    // Фразы целиком: разговор, справка, время, калькулятор, мозговой штурм
    // =====================================================================

    /** До какого момента короткое «про <категорию>» считаем разговором о возможностях. */
    @Volatile
    internal var capabilityTopicUntil: Instant = Instant.EPOCH

    internal fun wholePhrase(text: String, now: Instant, zone: ZoneId): AssistantPlan? {
        val n = RuTokenizer.normalize(text).trimEnd('?', '!', '.')
        val z = now.atZone(zone)

        if (Regex("""^(доброе утро|с добрым утром)""").containsMatchIn(n)) {
            return AssistantPlan("", listOf(AssistantAction.Agenda(z.toLocalDate())), preface = "Доброе утро!")
        }
        if (Regex("""^(привет|приветик|здравствуй|здравствуйте|хай|добрый день|добрый вечер|доброй ночи)$""").containsMatchIn(n)) {
            return AssistantPlan(greeting(z.hour), emptyList())
        }
        // «Скажи привет Егор», «передай привет маме» — просьба поздороваться, а не вопрос модели.
        // Раньше ответом было просто имя: «Егор!».
        Regex("""^(?:скажи|передай)\s+(?:привет|здравствуй)\s+([\p{L}][\p{L}-]*)$""").find(n)?.let { m ->
            val who = m.groupValues[1].replaceFirstChar { it.uppercase() }
            return AssistantPlan("Привет, $who! Рада вас слышать.", emptyList())
        }
        // Только похвала целиком: «молодец, поставь таймер…» — команда, похвалу отрежет cleanup.
        // «Понял, спасибо», «ок, благодарю» — тоже благодарность, иначе фраза уходила модели.
        val praise = Regex("""^ты\s+(?:молодец|умница|лучшая|супер|классная)$|^(?:молодец|умница|умничка|отличная работа)$""")
        if (SmallTalk.isThanks(n) || praise.matches(n)) {
            return AssistantPlan(listOf("Всегда пожалуйста!", "Рада помочь!", "Обращайтесь!")[pick(now, 3)], emptyList())
        }
        // Короткое согласие без команды: «понял», «ок», «ясно» — отвечаем, а не ищем модель.
        if (SmallTalk.isAck(n)) return AssistantPlan("Хорошо.", emptyList())
        // «Стоп» и «отбой» — не «Хорошо», а команда заглушить сигнал: во время звонка будильника
        // это первое, что говорят. Если ничего не звенит, Нова так и скажет.
        if (Regex("""^(хватит|достаточно|не надо|ничего)$""").containsMatchIn(n)) {
            return AssistantPlan("Хорошо.", emptyList())
        }
        if (Regex("""^(пока|до свидания|спокойной ночи|до завтра)$""").containsMatchIn(n)) {
            return AssistantPlan(if (n.contains("ночи")) "Спокойной ночи!" else "До связи!", emptyList())
        }
        if (Regex("""^(как дела|как ты|как поживаешь|как настроение|ты тут|ты здесь|ты меня слышишь)""").containsMatchIn(n)) {
            return AssistantPlan("Всё отлично, я на связи и готова помочь.", emptyList())
        }
        if (Regex("""^(кто ты|ты кто|как тебя зовут|что ты такое|представься)""").containsMatchIn(n)) {
            return AssistantPlan("Я {name} — ваш личный ассистент. Запоминаю заметки, идеи, расходы, задачи и напоминания. Работаю даже без интернета.", emptyList())
        }
        // Создатель: маленькая офлайн-модель отвечает на это «Google» или «Alibaba», поэтому отвечаем сами.
        if (Regex(
                """^(?:а\s+)?(?:нова[,\s]+)?(?:(?:кто|что)\s+(?:тебя|вас)\s+(?:создал|сделал|разработал|придумал)\w*|кто\s+(?:твой|ваш|у\s+тебя|у\s+вас)\s+(?:создател\w*|разработчик\w*|автор\w*|хозяин\w*|владелец\w*|папа|папочка|мама)|кто\s+(?:создал|сделал|разработал|написал|придумал)\s+(?:тебя|нову|это\s+приложение|приложение)|чей\s+ты\s+(?:бот|ассистент)|кто\s+(?:за|стоит\s+за)\s+тобой|кто\s+твой\s+производител\w*)(?:\s|$|[,.!?])""",
            ).containsMatchIn(n)
        ) {
            return AssistantPlan("Меня создал Саня из Новосибирска — вместе с приложением «{name}».", emptyList())
        }
        // «Что ты умеешь», «о твоих возможностях с поиском», «а про деньги» — короткий ответ
        // по категории, а не весь список команд. Категорию можно менять в любой момент:
        // ответ не запоминается, но пару минут после меню понимаем короткие «про <категорию>»,
        // иначе «про погоду» звучало бы как рассказ о возможностях вместо прогноза.
        if (Capabilities.isMenuRequest(n)) {
            capabilityTopicUntil = now.plusSeconds(TOPIC_WINDOW_SECONDS)
            return AssistantPlan(Capabilities.menu, emptyList())
        }
        Capabilities.answer(text, allowBare = now.isBefore(capabilityTopicUntil))?.let {
            capabilityTopicUntil = now.plusSeconds(TOPIC_WINDOW_SECONDS)
            return AssistantPlan(it, emptyList())
        }
        // Бытовые вопросы без интернета: время в другом городе, сколько дней до даты, монетка, перевод единиц.
        DevicePhrases.answer(n, z.toLocalDate())?.let { return AssistantPlan(it, emptyList()) }
        empathy(n)?.let { return AssistantPlan(it, emptyList()) }
        // «сколько времени варить гречку» — не вопрос о часах.
        if (Regex("""^(?:а\s+)?(?:скажи\s+|подскажи\s+)?(?:который\s+(?:сейчас\s+)?час|сколько\s+(?:сейчас\s+)?(?:времени|время)|какое\s+сейчас\s+время|время\s+сейчас|время|сколько\s+на\s+часах)(?:\s+сейчас)?$""").containsMatchIn(n)) {
            return AssistantPlan("Сейчас ${RuFormat.time(z.toLocalTime())}.", emptyList())
        }
        if (Regex("""(какое сегодня число|какой сегодня день|какая сегодня дата|какое число|какой день недели|что сегодня за день)""").containsMatchIn(n)) {
            val day = z.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.forLanguageTag("ru"))
            return AssistantPlan("Сегодня $day, ${DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.forLanguageTag("ru")).format(z)}.", emptyList())
        }
        if (Regex("""^(расскажи|скажи)? ?(анекдот|шутку|что-нибудь смешное)|^пошути""").containsMatchIn(n)) {
            return AssistantPlan(JOKES[pick(now, JOKES.size)], emptyList())
        }
        Calculator.evaluate(n)?.let { v -> return AssistantPlan("Получается ${Calculator.format(v)}.", emptyList()) }

        // Мозговой штурм: «давай придумаем приложение для склада», «давай подумаем над моей идеей про холодильник»
        Regex("""^давай(?:те)?\s+(?:вместе\s+)?(придумаем|подумаем|обсудим|пофантазируем|накидаем|запишем идеи|разовьём|разовьем)\s+(?:над\s+|о\s+|об\s+|про\s+|для\s+|идеи\s+для\s+)?(.+)$""").find(n)?.let { m ->
            val g = m.groups[2]!!
            val subject = text.substring(g.range.first, g.range.last + 1).trim()
            val existing = Regex("""^(?:мо\w+|нашей|нашу)\s+(?:идее|идеей|идею|заметкой|заметке)\s+(?:про\s+|о\s+|об\s+|с\s+|для\s+)?(.+)$""").find(RuTokenizer.normalize(subject))
            if (existing != null) {
                val q = subject.substring(existing.groups[1]!!.range.first)
                return AssistantPlan(
                    "Давайте! Рассказывайте — всё, что скажете, добавлю в эту идею. Скажите «хватит», когда закончим.",
                    listOf(AssistantAction.Search(q, emptyList(), setOf(RecordType.IDEA, RecordType.NOTE))),
                    expectFollowUp = true, preface = "Давайте подумаем!",
                )
            }
            val title = subject.replaceFirstChar { it.uppercase() }.take(120)
            return AssistantPlan(
                "Давайте! Записала идею «$title». Рассказывайте — всё, что скажете, добавлю в неё. Скажите «хватит», когда закончим.",
                listOf(AssistantAction.CreateNote(NoteKind.IDEA, title, "")),
                expectFollowUp = true,
            )
        }
        return null
    }

    /** Сочувствие вместо непонимания: «я устал», «мне грустно», «сегодня был тяжёлый день». */
    internal fun empathy(n: String): String? = when {
        Regex("""^(?:я\s+)?(?:так\s+|очень\s+|сильно\s+)?(?:устал|устала|вымотал\w*|задолбал\w*)(?:\s|$)|(?:тяжел\w*|тяж[её]лый|трудный|сложный|ужасный)\s+день""").containsMatchIn(n) ->
            "Вы молодец, что держитесь. Отдохните немного — а дела я запомню за вас."
        Regex("""^(?:мне\s+)?(?:так\s+|очень\s+)?(?:грустно|плохо|одиноко|тоскливо|страшно|тревожно|скучно)$|^(?:я\s+)?(?:грущу|скучаю|переживаю|волнуюсь)$""").containsMatchIn(n) ->
            "Мне жаль, что так. Я рядом: можно выговориться — запишу, если захотите, или просто послушаю."
        Regex("""^(?:мне\s+)?(?:хорошо|весело|отлично|здорово)$|^(?:я\s+)?(?:рад|рада|счастлив\w*)$""").containsMatchIn(n) ->
            "Как здорово! Рада за вас."
        Regex("""^(?:я тебя люблю|люблю тебя|ты лучшая|ты классная)""").containsMatchIn(n) -> "Спасибо! Мне очень приятно."
        else -> null
    }

    internal fun greeting(hour: Int) = when (hour) {
        in 5..11 -> "Доброе утро! Я на связи."
        in 12..17 -> "Добрый день! Чем помочь?"
        in 18..22 -> "Добрый вечер! Слушаю."
        else -> "Привет! Не спится? Я здесь."
    }

    internal fun pick(now: Instant, size: Int) = ((now.epochSecond / 7) % size).toInt()

    // =====================================================================
    // Разбор одной команды
    // =====================================================================

    internal fun parseClause(clause: String, now: Instant, zone: ZoneId, today: LocalDate, prev: AssistantAction?): AssistantPlan? {
        val original = cleanup(clause)
        if (original.isEmpty()) return null
        val n = RuTokenizer.normalize(original).trimEnd('?', '!', '.')

        // Команды телефону: таймер, будильник, фонарик, звонок, приложения, музыка, громкость…
        DevicePhrases.parse(n, now, zone)?.let { return plan(AssistantAction.Device(recase(it.command, original))) }
        // «Будильник на воскресенье» — дня мало, спрашиваем время и помним выбранные дни.
        DevicePhrases.alarmWithoutTime(n)?.let { days ->
            return AssistantPlan(
                "", emptyList(),
                slot = SlotRequest.AlarmTime(days, "Во сколько поставить будильник ${DevicePhrases.daysText(days)}? Например: «в 7 утра»."),
            )
        }
        // Доходы, долги, накопления, дни рождения, списки покупок.
        parseReschedule(original, n, now, zone, today)?.let { return plan(it) }
        parseLife(original, n, now, zone, today)?.let { return it }
        parseShareNote(original, n)?.let { return plan(it) }
        // «Напиши заметку: список дел на выходные» — это новая заметка, а не вопрос о задачах.
        if (Regex("""^(?:напиши|запиши|создай|сделай|сохрани|заведи)\s+(?:новую\s+)?заметк""").containsMatchIn(n)) {
            parseNote(original, n)?.let { return plan(it) }
        }
        parseExpenseQuery(n, today)?.let { return plan(it) }
        if (Regex("""(какие|покажи|мои|список|перечисли|что за)\s.*напоминани|^напоминания$""").containsMatchIn(n) &&
            !Regex("""^(добавь|создай|поставь|удали|отмени)""").containsMatchIn(n)
        ) return plan(AssistantAction.QueryReminders)
        parseAgenda(original, n, today)?.let { return plan(it) }
        parseReminder(original, n, now, zone, prev)?.let { return it }
        parseTaskCreateExplicit(original, n, today)?.let { return plan(it) }
        parseList(original, n, today)?.let { return AssistantPlan("", it) }
        parseTaskQuery(n)?.let { return plan(it) }
        parseCompleteTask(original, n)?.let { return plan(it) }
        parseUndoAndEdit(n)?.let { return plan(it) }
        parseDelete(original, n)?.let { return plan(it) }
        parseMemoryQuestion(original, n)?.let { return plan(it) }
        parseMemory(original, n)?.let { return plan(it) }
        parseAppend(original, n, now, zone, today, prev)?.let { return it }
        parseIdea(original, n)?.let { return plan(it) }
        if (Regex("""^(?:мне\s+)?(?:надо|нужно|необходимо|не забыть|не забудь|я должна|я должен)\s""").containsMatchIn(n)) {
            suggestTask(parseTaskImplicit(original, n, now, zone, today))?.let { return it }
        }
        parseExpense(original, n, today, prev)?.let { return it }
        parseNote(original, n)?.let { return plan(it) }
        suggestTask(parseTaskImplicit(original, n, now, zone, today))?.let { return it }
        suggestTask(parseScheduledStatement(original, n, now, zone, today))?.let { return it }
        parseSearch(original, n)?.let { return plan(it) }
        // Вопрос — не задача: «Купить билеты?» должно остаться вопросом, а не списком дел.
        if (!original.trimEnd().endsWith("?")) {
            suggestTask(parseBareInfinitiveTask(original, n, today))?.let { return it }
        }
        return null
    }

    /**
     * Задача создаётся только по явной просьбе. Всё, что лишь похоже на задачу
     * (голый инфинитив, «надо/нужно», утверждение с датой), превращаем в предложение
     * с подтверждением: «да» — записываем, «нет» — нет.
     */
    internal fun suggestTask(a: AssistantAction?): AssistantPlan? = when (a) {
        null -> null
        is AssistantAction.CreateTask -> AssistantPlan(
            "",
            emptyList(),
            slot = SlotRequest.SaveAsTask(listOf(a), saveTaskQuestion(listOf(a))),
        )
        else -> plan(a)
    }

    private fun saveTaskQuestion(tasks: List<AssistantAction.CreateTask>): String =
        if (tasks.size == 1) "Записать задачу «${tasks.single().title}»?"
        else "Записать задачи: " + tasks.joinToString(", ") { "«${it.title}»" } + "?"

    private fun mergeSlots(first: SlotRequest?, second: SlotRequest?): SlotRequest? = when {
        second == null -> first
        first == null -> second
        first is SlotRequest.SaveAsTask && second is SlotRequest.SaveAsTask -> {
            val all = first.actions + second.actions
            SlotRequest.SaveAsTask(all, saveTaskQuestion(all))
        }
        else -> first
    }

    internal fun plan(a: AssistantAction) = AssistantPlan("", listOf(a))

    /** Команды телефону разбираются по нормализованному тексту; имена и тексты возвращаем в том виде, как сказаны. */
    internal fun recase(c: DeviceCommand, original: String): DeviceCommand {
        fun r(fragment: String): String {
            if (fragment.isBlank()) return fragment
            val at = original.lowercase().replace('ё', 'е').indexOf(fragment.lowercase().replace('ё', 'е'))
            return if (at >= 0) original.substring(at, at + fragment.length) else fragment
        }
        return when (c) {
            is DeviceCommand.Message -> c.copy(who = r(c.who), text = r(c.text))
            is DeviceCommand.Call -> c.copy(who = r(c.who))
            is DeviceCommand.Share -> c.copy(text = r(c.text))
            is DeviceCommand.Navigate -> c.copy(destination = r(c.destination))
            is DeviceCommand.WebSearch -> c.copy(query = r(c.query))
            is DeviceCommand.Play -> c.copy(query = r(c.query))
            is DeviceCommand.CalendarEvent -> c.copy(title = r(c.title).replaceFirstChar { it.uppercase() })
            is DeviceCommand.AddContact -> c.copy(name = r(c.name).replaceFirstChar { it.uppercase() })
            else -> c
        }
    }

    internal fun sub(original: String, g: MatchGroup): String = original.substring(g.range.first, minOf(g.range.last + 1, original.length)).trim()

    /**
     * Уточнение к предыдущему вопросу о расходах: «а на транспорт?», «а вчера?», «а в августе?».
     */

    internal fun cleanupKeepA(s: String): String = s.trim().trimEnd('.', '!')

    // --- Расходы: вопросы -------------------------------------------------






























    companion object {
        /** Сколько держится «разговор о возможностях»: короткое «про деньги» после меню. */
        internal const val TOPIC_WINDOW_SECONDS = 120L

        /** Пример времени для подсказки: днём — сегодняшний час через 2 часа, поздно вечером — завтра утром. */
        fun exampleTime(now: Instant, zone: ZoneId): String {
            val z = now.atZone(zone)
            return if (z.hour < 21) "«в ${z.plusHours(2).hour}:00» или «через час»" else "«завтра в 9» или «через 30 минут»"
        }

        /** Слова, с которых начинается новая команда (для разбиения составных фраз). */
        val TRIGGERS = setOf(
            "напомни", "напоминай", "добавь", "запиши", "запомни", "создай", "отметь", "удали", "найди", "покажи",
            "потратила", "потратил", "заплатила", "заплатил", "поставь", "допиши", "внеси", "сохрани", "отмени",
            "купила", "купил", "сколько", "разбуди", "забудь", "вычеркни", "заведи", "составь",
        )
        internal val NOT_INFINITIVES = setOf(
            "дочь", "ночь", "речь", "мощь", "помощь", "есть", "быть", "мать", "путь", "часть", "власть", "память",
            "новость", "радость", "сеть", "кровать", "тетрадь", "площадь", "сети", "пути", "дети", "гости", "новости", "части",
        )
        internal val TRANSFER_VERBS = listOf("перевел", "перевела", "перевёл", "скинул", "закинул", "отправил", "отправила")
        internal val VERB_DESCRIPTIONS = mapOf("заправ" to "бензин", "залил" to "бензин", "проездил" to "проезд")
        internal val RU_MONTHS_GEN = listOf("января", "февраля", "марта", "апреля", "мая", "июня", "июля", "августа", "сентября", "октября", "ноября", "декабря")

        internal val SPEND_PREFIXES = listOf(
            "заправ", "залил", "закупил", "докупил", "прикупил", "приобрел", "приобрёл", "расплатил", "проездил", "потратил",
            "потрат", "потрач", "заплат", "оплат", "купил", "отдал", "закинул", "спустил", "обошл", "обошел", "вышло", "вышел", "вышла", "ушло",
            "стоил", "израсход", "взял", "перевел", "перевёл", "задонатил", "скинул", "заказал", "трата", "траты",
        )
        internal val INFINITIVES = mapOf(
            "добавить" to "добавь", "записать" to "запиши", "создать" to "создай", "напомнить" to "напомни",
            "найти" to "найди", "показать" to "покажи", "удалить" to "удали", "отметить" to "отметь",
            "запомнить" to "запомни", "поставить" to "поставь", "сохранить" to "сохрани", "внести" to "внеси",
            "дописать" to "допиши", "отменить" to "отмени", "посчитать" to "посчитай", "рассказать" to "расскажи",
        )
        internal val TIME_WORDS = setOf("утра", "вечера", "дня", "ночи", "часов", "часа", "час", "минут", "минуты", "минуту")
        internal val DATE_WORDS = setOf("сегодня", "вчера", "позавчера", "завтра")
        internal val PREPOSITIONS = setOf("на", "за", "в", "во", "с", "со", "у", "к", "по", "для", "из")
        internal val FILLER = setOf("я", "мне", "уже", "вот", "и", "ещё", "еще", "там", "тут", "это", "всего", "примерно", "около", "где-то")
        internal val PERIOD_WORDS = setOf(
            "этой", "прошлой", "этот", "прошлый", "этом", "прошлом", "неделе", "неделю", "месяц", "месяце", "сегодня", "вчера", "год",
            "последнюю", "последний", "последние", "прошлую", "эту", "текущий", "текущую", "январе", "феврале", "марте", "апреле", "мае",
            "июне", "июле", "августе", "сентябре", "октябре", "ноябре", "декабре",
        )
        internal val MONTH_STEMS = listOf("январ", "феврал", "март", "апрел", "ма", "июн", "июл", "август", "сентябр", "октябр", "ноябр", "декабр")
        internal val MONTHS_GEN = setOf("января", "февраля", "марта", "апреля", "мая", "июня", "июля", "августа", "сентября", "октября", "ноября", "декабря")

        internal val JOKES = listOf(
            "Программист ставит на тумбочку два стакана: один с водой — если захочет пить, другой пустой — если не захочет.",
            "— Нова, запомни: я никогда не опаздываю. — Запомнила. Напоминание «не опаздывать» уже стоит на завтра, 8:00.",
            "Мой бюджет — как Wi-Fi в метро: вроде есть, а пользоваться невозможно.",
            "Я не забываю задачи. Я их просто очень надолго откладываю — это называется «долгосрочное планирование».",
            "Холодильник — единственный, кто по-настоящему знает, сколько раз за ночь я «просто посмотреть».",
        )

        internal val YES_WORDS = setOf(
            "да", "ага", "угу", "конечно", "подтверждаю", "верно", "ок", "окей", "yes", "согласна", "согласен", "точно",
            "разумеется", "именно", "давай", "удаляй", "отменяй", "сохраняй", "записывай", "естественно", "подтверди",
        )
        internal val YES_FILLER = setOf("да", "конечно", "удаляй", "давай", "подтверждаю", "пожалуйста", "так", "ок", "это", "все", "всё", "его", "её", "ее", "их", "точно", "сохраняй")
        internal val NO_START = Regex("""^(нет|неа|отмена|отмени|стоп|no|не надо|не нужно|не удаляй|не сохраняй|не стоит|не надо удалять|передумал\w*|да нет|не)(\s|$|[,.!])""")

        internal fun words(text: String) = RuTokenizer.normalize(text).trim().trim('.', '!', ',', '?')
            .split(Regex("""[\s,]+""")).filter { it.isNotEmpty() }

        /**
         * Короткий ответ «да» на запрос подтверждения. Только сама фраза согласия (до 4 слов) —
         * новая команда («удали заметку про борщ») подтверждением не считается.
         */
        fun isYes(text: String): Boolean {
            val w = words(text)
            if (w.isEmpty() || w.size > 4) return false
            if (w.size == 1 && w[0] in setOf("удали", "отмени", "сохрани", "запиши")) return true
            if (w.first() !in YES_WORDS) return false
            if (w.joinToString(" ").startsWith("да нет")) return false
            return w.drop(1).all { it in YES_FILLER || it.startsWith("удал") || it.startsWith("сохран") }
        }

        /** Короткий отказ. «Не забудь купить хлеб» — не отказ, а новая команда. */
        fun isNo(text: String): Boolean {
            val w = words(text)
            if (w.isEmpty()) return false
            val joined = w.joinToString(" ")
            if (!NO_START.containsMatchIn(joined)) return false
            if (w.first() == "не" && w.size > 1 && joined !in setOf("не надо", "не нужно", "не стоит", "не удаляй", "не сохраняй", "не надо удалять")) {
                return joined.startsWith("не надо") || joined.startsWith("не нужно") || joined.startsWith("не удаляй") || joined.startsWith("не сохраняй")
            }
            return w.size <= 5 || w.first() == "нет"
        }

        /** Выход из диалогового режима. */
        /** Места, где фразу можно разрезать: запятые и союзы «и», «а», «но», «потом», «затем», «после этого». */
        internal val SEGMENT_SEP = Regex("""(?:(?<!\d),|,(?!\d))\s*(?:(?:а|и|но)\s+)?(?:(?:ещё|еще|потом|затем|также|кроме того|после этого|после)\s+)?|\s+(?:и|а|но)\s+(?:(?:ещё|еще|потом|затем|также)\s+)?|\s+(?:а потом|потом|затем|после этого|а ещё|а еще|кроме того)\s+""", RegexOption.IGNORE_CASE)
        internal const val TIME_AT = """(?:в|к|на)\s+\d{1,2}(?::\d{2})?(?:\s+(?:утра|дня|вечера|ночи))?"""
        internal val TWO_TIMES = Regex("""^(напомни(?:те)?(?:\s+мне)?)\s+($TIME_AT)\s+и\s+($TIME_AT)\s+(.+)$""", RegexOption.IGNORE_CASE)
        internal val NAG = Regex("""[,\s]*(?:(?:каждые\s+\d+\s+минут\w*\s+)?(?:пока|до тех пор,?\s+пока)\s+(?:я\s+)?не\s+(?:отмечу|отвечу|подтвержу|нажму|скажу|сделаю|выключу)|настойчиво|не\s+отстан\w+(?:\s+от\s+меня)?)""", RegexOption.IGNORE_CASE)
        /** «каждые 5 минут», «каждые полчаса», «каждые три с четвертью минуты» — интервал настойчивого напоминания. */
        internal val EVERY_NAG = Regex("""\bкаждые\s+((?:полчаса|полминуты|(?:\d+(?:[.,]\d+)?|[а-яё]+)(?:\s+с\s+(?:половиной|четвертью))?\s*(?:минут[а-яё]*|мин|секунд[а-яё]*|сек)))(?![а-яё])""", RegexOption.IGNORE_CASE)
        internal val CRITICAL = Regex("""[,\s]*(?:критичн\w*|очень\s+важн\w*|срочно\s+и\s+важно|важно\s+и\s+срочно)""", RegexOption.IGNORE_CASE)
        internal val LATER = Regex("""(?:^|\s)(?:попозже|позже)(?=\s|$)""", RegexOption.IGNORE_CASE)
        internal val SUBORDINATE = Regex("""^\s*(?:что|чтобы|о том|об этом|будто|который|которая|которое|которые)(?=[\s,]|$)""", RegexOption.IGNORE_CASE)
        internal val TRAILING_BARE = Regex("""^(.+?)[,.]\s*(?:запиши|добавь|запомни|сохрани)(?:\s+это)?$""", RegexOption.IGNORE_CASE)
        internal val TRAILING_TASK = Regex("""^(.+?)[,.]?\s+(?:запиши|добавь|поставь|заведи|создай|сделай)\s+(?:это\s+)?(?:как\s+|в\s+)?(?:задачу|задачи|задачку|дела)$""", RegexOption.IGNORE_CASE)
        internal const val MAX_SEPARATORS = 12

        internal val LEADING_CONJUNCTION = Regex("""^(?:(?:и|а|ещё|еще|теперь|также|кстати|потом)[,\s]+)+""", RegexOption.IGNORE_CASE)

        /**
         * Явная просьба записать задачу: «добавь/создай/запиши/поставь/заведи/внеси задачу…»,
         * «… в задачи / в список дел / в планы», «новая задача …», «запланируй …».
         * Всё остальное («надо позвонить», «завтра встреча», голый инфинитив, разговор) — не задача.
         */
        fun hasExplicitTaskRequest(text: String): Boolean {
            val n = RuTokenizer.normalize(text)
            return Regex(
                """(?:^|\s)(?:добавь|добавить|создай|создать|запиши|записать|поставь|поставить|заведи|завести|внеси|внести|запиши)\s+(?:мне\s+)?(?:(?:новую|новое)\s+)?(?:задачу|задачку|задача|задачи|дел[оа]|список\s+дел|планы|план|туду)\b|""" +
                    """(?:^|\s)(?:в|во)\s+(?:мои\s+|мою\s+)?(?:задачи|задачу|дела|планы|список\s+дел|туду)(?:\s|$)|""" +
                    """(?:^|\s)новая\s+задача(?:\s|$)|(?:^|\s)запланируй(?:\s|$)""",
            ).containsMatchIn(n)
        }

        fun isDialogEnd(text: String): Boolean {
            val n = RuTokenizer.normalize(text).trim().trim('.', '!', ',')
            return Regex("""^(хватит|стоп|все,? спасибо|всё,? спасибо|закончим|заканчиваем|пока|на этом вс[её]|достаточно|спасибо,? вс[её]|вс[её]|это вс[её])$""").containsMatchIn(n)
        }

        /** Выбор варианта по номеру: «первую», «2», «вторая», «последнюю». */
        fun ordinal(text: String, size: Int): Int? {
            val n = RuTokenizer.normalize(text)
            val map = listOf("перв" to 0, "втор" to 1, "трет" to 2, "четверт" to 3)
            map.firstOrNull { (p, _) -> Regex("""\b$p""").containsMatchIn(n) }?.let { return it.second.takeIf { i -> i < size } }
            if (Regex("""\bпоследн""").containsMatchIn(n)) return size - 1
            Regex("""\b(\d)\b""").find(n)?.groupValues?.get(1)?.toInt()?.let { return (it - 1).takeIf { i -> i in 0 until size } }
            return null
        }
    }
}
