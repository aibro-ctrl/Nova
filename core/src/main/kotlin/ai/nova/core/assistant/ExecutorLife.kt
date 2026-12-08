/** Деньги и люди: траты, подписки, дни рождения, долги, сроки, покупки. */

package ai.nova.core.assistant

import ai.nova.core.domain.ExpenseRepository
import ai.nova.core.domain.MemoryRepository
import ai.nova.core.domain.NoteRepository
import ai.nova.core.domain.ReminderRepository
import ai.nova.core.domain.TaskRepository
import ai.nova.core.finance.ExpenseAnalytics
import ai.nova.core.finance.PeriodPreset
import ai.nova.core.data.jsonOf
import ai.nova.core.data.instant
import ai.nova.core.data.long
import ai.nova.core.data.str
import ai.nova.core.data.strList
import ai.nova.core.model.NoteKind
import ai.nova.core.model.Recurrence
import ai.nova.core.model.userVisibleReminders
import ai.nova.core.model.RecordType
import ai.nova.core.model.TaskItem
import ai.nova.core.nlp.ExpenseCategories
import ai.nova.core.nlp.Money
import ai.nova.core.nlp.TextAnalysis
import ai.nova.core.search.SearchService
import ai.nova.core.util.TimeSource

internal suspend fun ActionExecutor.createExpense(
    action: AssistantAction.CreateExpense,
    ctx: ConversationContext,
): Step = run {
        val today = time.today()
    val e = expenses.create(action.amountMinor, action.currency, action.category, action.description, action.date)
    val whenText = if (e.occurredOn == today) "" else " (${RuFormat.date(e.occurredOn, today)})"
    val desc = if (e.description.isNotBlank() && !e.description.equals(e.category, true)) ", ${e.description}" else ""
    Step(
        listOf(Outcome(
            if (e.category == ExpenseCategories.INCOME) "Записала доход: +${Money.format(e.amountMinor, e.currency)}$desc$whenText."
            else "Записала расход: ${Money.format(e.amountMinor, e.currency)} — ${e.category}$desc$whenText.",
            Outcome.Kind.CHANGED,
        )),
        created = RecordRef(RecordType.EXPENSE, e.id, "${Money.format(e.amountMinor, e.currency)} — ${e.category}"),
    )
}

internal suspend fun ActionExecutor.queryExpenses(
    action: AssistantAction.QueryExpenses,
    ctx: ConversationContext,
): Step = run {
        val today = time.today()
    ctx.lastExpenseQuery = action
    val range = if (action.from != null) ExpenseAnalytics.customRange(action.from, action.to ?: today)
    else ExpenseAnalytics.range(action.preset ?: PeriodPreset.THIS_MONTH, today)
    val report = ExpenseAnalytics.report(expenses.between(range.from, range.to), range, action.category)
    query(ExpenseAnalytics.describe(report, action.mode))
}

internal suspend fun ActionExecutor.deleteExpenses(
    action: AssistantAction.DeleteExpenses,
    ctx: ConversationContext,
): Step = run {
        val today = time.today()
    val targets = if (action.ids.isNotEmpty()) action.ids.mapNotNull { expenses.get(it) } else {
        val range = if (action.from != null) ExpenseAnalytics.customRange(action.from, action.to ?: action.from)
        else ExpenseAnalytics.range(action.preset ?: PeriodPreset.TODAY, today)
        expenses.between(range.from, range.to).filter { action.category == null || ExpenseAnalytics.matchesCategory(it, action.category) }
    }
    if (targets.isEmpty()) return query("Подходящих расходов не нашла — удалять нечего.")
    val sum = targets.groupBy { it.currency }.entries.joinToString(" и ") { (c, l) -> Money.format(l.sumOf { it.amountMinor }, c) }
    Step(emptyList(), confirm = PendingConfirmation(
        "Удалить ${ExpenseAnalytics.plural(targets.size, "расход", "расхода", "расходов")} на сумму $sum?",
        targets.map { DestructiveOp(RecordType.EXPENSE, it.id, "${Money.format(it.amountMinor, it.currency)} ${it.category}") },
    ))
}

internal suspend fun ActionExecutor.updateLastExpense(
    action: AssistantAction.UpdateLastExpense,
    ctx: ConversationContext,
): Step = run {
        val today = time.today()
    val lastId = ctx.lastCreated?.takeIf { it.type == RecordType.EXPENSE }?.id
    val e = (lastId?.let { expenses.get(it) } ?: expenses.all().maxByOrNull { it.createdAt })
        ?: return query("Расходов пока нет — нечего исправлять.")
    val updated = expenses.update(e.copy(amountMinor = action.amountMinor ?: e.amountMinor, category = action.category ?: e.category))
    changed("Исправила: ${Money.format(updated.amountMinor, updated.currency)} — ${updated.category} (${RuFormat.date(updated.occurredOn, today)}).")
}

internal suspend fun ActionExecutor.addSubscription(
    action: AssistantAction.AddSubscription,
    ctx: ConversationContext,
): Step = run {
        val zone = time.zone()
        val now = time.now()
    val name = action.name
    removeSubscription(name)
    val freq = if (action.yearly) ai.nova.core.model.Recurrence.Frequency.YEARLY else ai.nova.core.model.Recurrence.Frequency.MONTHLY
    val rule = ai.nova.core.model.Recurrence(freq, time = java.time.LocalTime.of(9, 0), dayOfMonth = action.day, month = if (action.yearly) action.month else null)
    val price = "${ai.nova.core.nlp.Calculator.format(action.amount)} ₽"
    val r = reminders.create("Подписка $name: сегодня спишется $price", rule.nextAfter(now, zone, now), rule, zone.id)
    scheduler.schedule(r)
    val when_ = if (action.yearly) "раз в год, ${action.day} ${MONTHS_GEN[action.month - 1]}" else "раз в месяц, ${action.day} числа"
    memories.create("Подписка $name: $price ${if (action.yearly) "в год" else "в месяц"} ($when_)", SUBSCRIPTIONS)
    changed("Запомнила: подписка $name — $price, $when_. Напомню утром в день списания.")
}

internal suspend fun ActionExecutor.querySubscriptions(
    action: AssistantAction.QuerySubscriptions,
    ctx: ConversationContext,
): Step = run {
    val list = subscriptions()
    if (list.isEmpty()) return query("Подписок пока нет. Скажите, например: «подписка на музыку 299 рублей раз в месяц 5 числа».")
    val month = list.sumOf { if (it.yearly) it.price / 12 else it.price }
    val year = list.sumOf { if (it.yearly) it.price else it.price * 12 }
    val sum = "На подписки уходит примерно ${ai.nova.core.nlp.Calculator.format(Math.round(month * 100) / 100.0)} ₽ в месяц, ${ai.nova.core.nlp.Calculator.format(Math.round(year * 100) / 100.0)} ₽ в год."
    query(
        if (action.total) sum
        else "Подписки:\n" + list.joinToString("\n") { "• ${it.name} — ${ai.nova.core.nlp.Calculator.format(it.price)} ₽ ${if (it.yearly) "в год" else "в месяц"}" } + "\n" + sum,
    )
}

internal suspend fun ActionExecutor.cancelSubscription(
    action: AssistantAction.CancelSubscription,
    ctx: ConversationContext,
): Step = run {
    val removed = removeSubscription(action.name)
    if (removed == 0) error("Не нашла подписку ${RuFormat.quote(action.name)}.")
    else changed("Убрала подписку ${action.name} и напоминания о ней. Саму подписку нужно отменить в сервисе.")
}

internal suspend fun ActionExecutor.addBirthday(
    action: AssistantAction.AddBirthday,
    ctx: ConversationContext,
): Step = run {
        val zone = time.zone()
        val now = time.now()
    val person = action.person.trim()
    val date = runCatching { java.time.LocalDate.of(2000, action.month, action.day) }.getOrNull() ?: return error("Такой даты нет.")
    val title = "День рождения $person"
    // Дубликаты не плодим: старые напоминания об этом дне рождения заменяются.
    reminders.all().filter { it.recurrence?.frequency == ai.nova.core.model.Recurrence.Frequency.YEARLY && it.text.lowercase().contains("день рождения ${person.lowercase()}") }
        .forEach { reminders.delete(it.id); scheduler.cancel(it.id) }
    val onDay = ai.nova.core.model.Recurrence(ai.nova.core.model.Recurrence.Frequency.YEARLY, time = java.time.LocalTime.of(9, 0), dayOfMonth = date.dayOfMonth, month = date.monthValue)
    val before = date.minusDays(1)
    val dayBefore = ai.nova.core.model.Recurrence(ai.nova.core.model.Recurrence.Frequency.YEARLY, time = java.time.LocalTime.of(19, 0), dayOfMonth = before.dayOfMonth, month = before.monthValue)
    val first = reminders.create("$title — сегодня! Поздравить?", onDay.nextAfter(now, zone, now), onDay, zone.id)
    val second = reminders.create("Завтра ${title.replaceFirstChar { it.lowercase() }}", dayBefore.nextAfter(now, zone, now), dayBefore, zone.id)
    scheduler.schedule(first); scheduler.schedule(second)
    memories.create("$title — ${date.dayOfMonth} ${MONTHS_GEN[date.monthValue - 1]}", "Даты")
    changed("Запомнила: $title — ${date.dayOfMonth} ${MONTHS_GEN[date.monthValue - 1]}. Напомню накануне вечером и в сам день.")
}

internal suspend fun ActionExecutor.queryBirthdays(
    action: AssistantAction.QueryBirthdays,
    ctx: ConversationContext,
): Step = run {
        val today = time.today()
    val all = reminders.all().filter { it.recurrence?.frequency == ai.nova.core.model.Recurrence.Frequency.YEARLY && it.text.startsWith("День рождения") }
    val entries = all.mapNotNull { r ->
        val rule = r.recurrence ?: return@mapNotNull null
        val name = r.text.removePrefix("День рождения").substringBefore(" — ").trim()
        Triple(name, rule.month ?: return@mapNotNull null, rule.dayOfMonth ?: return@mapNotNull null)
    }.let { own ->
        val contacts = try { contactBirthdays() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { emptyList() }
        own + contacts.map { (n, md) -> Triple(n, md.monthValue, md.dayOfMonth) }
    }.distinctBy { it.first.lowercase() }
    if (action.soon) {
        fun next(e: Triple<String, Int, Int>): java.time.LocalDate = runCatching {
            val d = java.time.MonthDay.of(e.second, e.third).atYear(today.year)
            if (d.isBefore(today)) java.time.MonthDay.of(e.second, e.third).atYear(today.year + 1) else d
        }.getOrDefault(today.plusYears(1))
        val soon = entries.map { it to next(it) }.filter { !it.second.isAfter(today.plusDays(30)) }.sortedBy { it.second }
        return query(
            if (soon.isEmpty()) {
                if (entries.isEmpty()) "Дней рождения пока не знаю. Скажите «день рождения мамы 5 мая» или разрешите доступ к контактам."
                else "В ближайший месяц дней рождения нет."
            } else "Скоро дни рождения:\n" + soon.joinToString("\n") { (e, d) ->
                val days = java.time.temporal.ChronoUnit.DAYS.between(today, d)
                "• ${e.first} — ${e.third} ${MONTHS_GEN[e.second - 1]}" + when (days) { 0L -> " (сегодня!)"; 1L -> " (завтра)"; else -> " (через ${RuFormat.count(days.toInt(), "день", "дня", "дней")})" }
            },
        )
    }
    val filtered = when {
        action.person != null -> {
            val stems = ai.nova.core.nlp.TextAnalysis.stems(action.person).toSet()
            entries.filter { e -> ai.nova.core.nlp.TextAnalysis.stems(e.first).any { it in stems } }
        }
        action.thisMonth -> entries.filter { it.second == today.monthValue }
        else -> entries
    }.sortedWith(compareBy({ it.second }, { it.third }))
    query(
        when {
            filtered.isEmpty() && action.person != null -> "Не знаю, когда день рождения ${action.person}. Скажите, например: «день рождения ${action.person} 5 мая»."
            filtered.isEmpty() -> if (action.thisMonth) "В этом месяце дней рождения нет." else "Дней рождения пока не записано."
            filtered.size == 1 -> "День рождения ${filtered[0].first} — ${filtered[0].third} ${MONTHS_GEN[filtered[0].second - 1]}."
            else -> "Дни рождения:\n" + filtered.joinToString("\n") { "• ${it.first} — ${it.third} ${MONTHS_GEN[it.second - 1]}" }
        },
    )
}

internal suspend fun ActionExecutor.addDeadline(
    action: AssistantAction.AddDeadline,
    ctx: ConversationContext,
): Step = run {
        val today = time.today()
        val zone = time.zone()
        val now = time.now()
    val left = java.time.temporal.ChronoUnit.DAYS.between(today, action.date)
    if (left < 0) return error("Эта дата уже прошла: ${longDate(action.date)}.")
    deadlines.put(action.title, action.date)
    val mark = ai.nova.core.personal.DeadlineBook.REMINDER_MARK + action.title
    reminders.all().filter { it.text.startsWith(mark) }.forEach { reminders.delete(it.id); scheduler.cancel(it.id) }
    // Заранее — тем раньше, чем дальше срок; в сам день — утром.
    val before = when { left >= 45 -> 30L; left >= 8 -> 7L; left >= 2 -> 1L; else -> 0L }
    val at = java.time.LocalTime.of(10, 0)
    val planned = listOfNotNull(
        if (before > 0) action.date.minusDays(before) to "$mark — истекает ${longDate(action.date)}" else null,
        action.date to "$mark — истекает сегодня",
    ).mapNotNull { (d, text) ->
        val instant = d.atTime(at).atZone(zone).toInstant()
        if (!instant.isAfter(now)) null else reminders.create(text, instant, null, zone.id).also { scheduler.schedule(it) }
    }
    val whenText = when (before) { 30L -> "за месяц и в сам день"; 7L -> "за неделю и в сам день"; 1L -> "накануне и в сам день"; else -> "в сам день" }
    changed("Запомнила: ${action.title.replaceFirstChar { it.lowercase() }} — до ${longDate(action.date)}." + if (planned.isNotEmpty()) " Напомню $whenText." else "")
}

internal suspend fun ActionExecutor.queryDeadlines(
    action: AssistantAction.QueryDeadlines,
    ctx: ConversationContext,
): Step = run {
        val today = time.today()
    val list = if (action.query != null) deadlines.find(action.query) else deadlines.all()
    val shown = if (action.soon) list.filter { !it.date.isAfter(today.plusDays(60)) } else list
    query(
        when {
            list.isEmpty() && action.query != null -> "Про ${RuFormat.quote(action.query)} сроков не записано. Скажите, например: «гарантия на телевизор до мая 2027»."
            list.isEmpty() -> "Сроков пока нет. Скажите, например: «гарантия на телевизор до мая 2027» или «молоко до пятницы»."
            shown.isEmpty() -> "В ближайшие два месяца ничего не истекает. Ближайшее: ${list.first().title} — ${longDate(list.first().date)}."
            shown.size == 1 -> "${shown[0].title} — до ${longDate(shown[0].date)} (${daysLeft(shown[0].date)})."
            else -> (if (action.soon) "Скоро истекает:\n" else "Сроки:\n") + shown.joinToString("\n") { "• ${it.title} — до ${longDate(it.date)} (${daysLeft(it.date)})" }
        },
    )
}

internal suspend fun ActionExecutor.removeDeadline(
    action: AssistantAction.RemoveDeadline,
    ctx: ConversationContext,
): Step = run {
    val removed = deadlines.remove(action.query)
    if (removed.isEmpty()) return error("Не нашла срок ${RuFormat.quote(action.query)}.")
    removed.forEach { d ->
        val mark = ai.nova.core.personal.DeadlineBook.REMINDER_MARK + d.title
        reminders.all().filter { it.text.startsWith(mark) }.forEach { reminders.delete(it.id); scheduler.cancel(it.id) }
    }
    changed("Убрала: ${removed.joinToString(", ") { it.title }} и напоминания о сроке.")
}

internal suspend fun ActionExecutor.putThing(
    action: AssistantAction.PutThing,
    ctx: ConversationContext,
): Step = run {
    val content = things.put(action.item, action.place)
    changed("Запомнила: $content. Спросите «где ${ai.nova.core.personal.nominative(action.item).lowercase()}?» — подскажу.")
}

internal suspend fun ActionExecutor.addDebt(
    action: AssistantAction.AddDebt,
    ctx: ConversationContext,
): Step = run {
        val today = time.today()
        val zone = time.zone()
        val now = time.now()
    val total = debts.add(action.person, if (action.theyOwe) action.amount else -action.amount)
    val sum = ai.nova.core.personal.DebtBook.money(action.amount)
    val head = if (action.theyOwe) "Записала долг: ${action.person}, $sum — вам должны." else "Записала долг: ${action.person}, $sum — должны вы."
    val tail = when {
        total == null -> " Теперь вы в расчёте."
        Math.abs(total.amount) - action.amount > 0.005 || total.amount > 0 != action.theyOwe ->
            " Всего по ${total.person}: " + ai.nova.core.personal.DebtBook.money(total.amount) + (if (total.amount > 0) " должны вам." else " должны вы.")
        else -> ""
    }
    var remind = ""
    action.remindText?.let { raw ->
        val parser = ai.nova.core.nlp.RuDateTimeParser()
        val at = parser.parse(raw, today).spec.takeUnless { it.isEmpty }?.let { parser.resolveTrigger(it, now, zone) }
        remind = if (at != null && at.isAfter(now)) {
            val text = if (action.theyOwe) "Напомнить ${action.person} про долг $sum" else "Вернуть долг ${action.person}: $sum"
            val r = reminders.create(text, at, null, zone.id)
            scheduler.schedule(r)
            " Напомню ${RuFormat.dateTime(at, zone, now)}."
        } else " Когда напомнить, не поняла — скажите, например: «напомни через неделю про долг»."
    }
    changed(head + tail + remind)
}

internal suspend fun ActionExecutor.settleDebt(
    action: AssistantAction.SettleDebt,
    ctx: ConversationContext,
): Step = run {
    val r = debts.settle(action.person, action.amount, action.theyPaid)
        ?: return error(
            if (debts.find(action.person) == null) "Долгов с ${action.person} у меня не записано." else "Такого долга у ${action.person} нет — проверьте: «сколько мне должен ${action.person}».",
        )
    val (paid, left) = r
    changed(
        "Отметила возврат: ${ai.nova.core.personal.DebtBook.money(paid)}." +
            if (left == null) " Долг закрыт — вы в расчёте." else " Осталось: ${ai.nova.core.personal.DebtBook.money(left.amount)}" + (if (left.amount > 0) " должны вам." else " должны вы."),
    )
}

internal suspend fun ActionExecutor.queryDebts(
    action: AssistantAction.QueryDebts,
    ctx: ConversationContext,
): Step = run {
    if (action.person != null) {
        val d = debts.find(action.person) ?: return query("По ${action.person} долгов нет — вы в расчёте.")
        return query("${d.person}: " + ai.nova.core.personal.DebtBook.money(d.amount) + if (d.amount > 0) " — должны вам." else " — должны вы.")
    }
    val all = debts.all()
    if (all.isEmpty()) return query("Долгов нет. Скажите, например: «Саша должен мне 500» или «я должна Маше 200».")
    val mine = all.filter { it.amount > 0 }
    val theirs = all.filter { it.amount < 0 }
    query(
        buildString {
            if (mine.isNotEmpty()) append("Вам должны:\n" + mine.joinToString("\n") { "• ${it.person} — ${ai.nova.core.personal.DebtBook.money(it.amount)}" })
            if (theirs.isNotEmpty()) {
                if (isNotEmpty()) append("\n")
                append("Вы должны:\n" + theirs.joinToString("\n") { "• ${it.person} — ${ai.nova.core.personal.DebtBook.money(it.amount)}" })
            }
        },
    )
}

internal suspend fun ActionExecutor.subscriptions(): List<Sub> = memories.all().filter { it.category == SUBSCRIPTIONS }.mapNotNull { m ->
        val r = Regex("""^Подписка (.+?): (\d+(?:,\d+)?) ₽ (в месяц|в год)""").find(m.content) ?: return@mapNotNull null
        Sub(r.groupValues[1], r.groupValues[2].replace(',', '.').toDouble(), r.groupValues[3] == "в год")
    }

internal fun ActionExecutor.sameSub(a: String, b: String): Boolean {
        val x = a.lowercase().replace('ё', 'е'); val y = b.lowercase().replace('ё', 'е')
        return x == y || (x.length >= 4 && y.length >= 4 && x.take(4) == y.take(4))
    }

    /** Удаляет запись в памяти и напоминания о подписке; возвращает, сколько записей убрано. */

    /** Удаляет запись в памяти и напоминания о подписке; возвращает, сколько записей убрано. */
internal suspend fun ActionExecutor.removeSubscription(name: String): Int {
        var n = 0
        memories.all().filter { it.category == SUBSCRIPTIONS }.forEach { m ->
            val title = Regex("""^Подписка (.+?):""").find(m.content)?.groupValues?.get(1) ?: return@forEach
            if (sameSub(title, name)) { memories.delete(m.id); n++ }
        }
        reminders.all().forEach { r ->
            val title = Regex("""^Подписка (.+?): сегодня спишется""").find(r.text)?.groupValues?.get(1) ?: return@forEach
            if (sameSub(title, name)) { reminders.delete(r.id); scheduler.cancel(r.id); n++ }
        }
        return n
    }

internal class Sub(val name: String, val price: Double, val yearly: Boolean)
