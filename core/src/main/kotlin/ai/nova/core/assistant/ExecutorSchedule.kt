/** Задачи, напоминания и план дня. */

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

internal suspend fun ActionExecutor.createTask(
    action: AssistantAction.CreateTask,
    ctx: ConversationContext,
): Step = run {
        val today = time.today()
        val zone = time.zone()
        val now = time.now()
    val t = tasks.create(action.title, action.details, action.dueDate, action.dueTime)
    val due = t.dueDate?.let { d -> " на ${RuFormat.dateFull(d, today).removePrefix("в ")}" + (t.dueTime?.let { " в ${RuFormat.time(it)}" } ?: "") } ?: ""
    // Задача со временем — напоминание к сроку, чтобы она не прошла незамеченной.
    val alarm = TaskReminders.schedule(t, reminders, scheduler, time.zone(), time.now())
    calendarOffer(t.title, t.dueDate, t.dueTime, t.details)
    changed(
        "Добавила задачу ${RuFormat.quote(t.title)}$due." + (if (alarm != null) " Напомню в ${RuFormat.time(t.dueTime!!)}." else "") +
            if (t.dueDate != null) " Скажите «в календарь» — запишу это в календарь телефона." else "",
        RecordRef(RecordType.TASK, t.id, t.title),
    )
}

internal suspend fun ActionExecutor.completeTask(
    action: AssistantAction.CompleteTask,
    ctx: ConversationContext,
): Step = run {
        val zone = time.zone()
        val now = time.now()
     when (val r = resolver.resolve(action.target, ctx.focus, ctx.recent)) {
    is Resolution.Found -> {
        val t = tasks.setDone(r.ref.id, action.done) ?: return error("Задача не найдена.")
        if (action.done) TaskReminders.cancel(t.title, reminders, scheduler) else TaskReminders.schedule(t, reminders, scheduler, time.zone(), time.now())
        changed(if (action.done) "Отметила задачу ${RuFormat.quote(t.title)} выполненной." else "Вернула задачу ${RuFormat.quote(t.title)} в работу.", r.ref)
    }
    is Resolution.Ambiguous -> ambiguous(r.options, "отметить", action)
    Resolution.NotFound -> error("Не нашла такую задачу.")
    }
}

internal suspend fun ActionExecutor.queryTasks(
    action: AssistantAction.QueryTasks,
    ctx: ConversationContext,
): Step = run {
     query(describeTasks(tasks.all(), action.filter))
}

internal suspend fun ActionExecutor.deleteTask(
    action: AssistantAction.DeleteTask,
    ctx: ConversationContext,
): Step = run {
     when (val r = resolver.resolve(action.target, ctx.focus, ctx.recent)) {
    is Resolution.Found -> Step(emptyList(), confirm = PendingConfirmation(
        "Удалить задачу ${RuFormat.quote(r.ref.title)}?", listOf(DestructiveOp(RecordType.TASK, r.ref.id, r.ref.title)),
    ))
    is Resolution.Ambiguous -> ambiguous(r.options, "удалить", action)
    Resolution.NotFound -> error("Не нашла такую задачу.")
    }
}

internal suspend fun ActionExecutor.rescheduleTask(
    action: AssistantAction.RescheduleTask,
    ctx: ConversationContext,
): Step = run {
        val today = time.today()
        val zone = time.zone()
        val now = time.now()
     when (val r = resolver.resolve(action.target, ctx.focus, ctx.recent)) {
    is Resolution.Found -> {
        val cur = tasks.get(r.ref.id) ?: return error("Задача не найдена.")
        val updated = tasks.update(cur.copy(dueDate = action.dueDate ?: cur.dueDate, dueTime = action.dueTime ?: cur.dueTime))
        TaskReminders.schedule(updated, reminders, scheduler, time.zone(), time.now())
        val due = updated.dueDate?.let { d -> " на ${RuFormat.dateFull(d, today).removePrefix("в ")}" + (updated.dueTime?.let { " в ${RuFormat.time(it)}" } ?: "") } ?: ""
        changed("Перенесла задачу ${RuFormat.quote(updated.title)}$due.", r.ref)
    }
    is Resolution.Ambiguous -> ambiguous(r.options, "перенести", action)
    Resolution.NotFound -> error("Не нашла такую задачу.")
    }
}

internal suspend fun ActionExecutor.createReminder(
    action: AssistantAction.CreateReminder,
    ctx: ConversationContext,
): Step = run {
        val zone = time.zone()
        val now = time.now()
    val reminder = reminders.create(action.text, action.triggerAt, action.recurrence, zone.id)
    scheduler.schedule(reminder)
    if (action.persistent) onPersistentReminder(reminder.id)
    if (action.critical) onCriticalReminder(reminder.id)
    val whenText = RuFormat.dateTime(reminder.triggerAt, zone, now)
    val repeat = action.recurrence?.let { " Повтор: ${it.describeRu()}." } ?: ""
    val nag = when {
        action.critical -> " Это критичное напоминание: включу экран и буду звонить, пока не нажмёте «Готово»."
        action.persistent -> " Буду напоминать каждые 10 минут, пока не нажмёте «Готово»."
        else -> ""
    }
    if (action.recurrence == null) {
        runCatching { onPlanCreated(PlanCalendar(reminder.text, reminder.triggerAt, allDay = false)) }
    }
    changed("Напомню ${RuFormat.quote(reminder.text)} $whenText.$repeat$nag" + " Скажите «в календарь» — запишу это в календарь телефона.", RecordRef(RecordType.REMINDER, reminder.id, reminder.text))
}

internal suspend fun ActionExecutor.cancelReminder(
    action: AssistantAction.CancelReminder,
    ctx: ConversationContext,
): Step = run {
     when (val r = resolver.resolve(action.target, ctx.focus, ctx.recent)) {
    is Resolution.Found -> Step(emptyList(), confirm = PendingConfirmation(
        "Отменить напоминание ${RuFormat.quote(r.ref.title)}?", listOf(DestructiveOp(RecordType.REMINDER, r.ref.id, r.ref.title, cancelOnly = true)),
    ))
    is Resolution.Ambiguous -> ambiguous(r.options, "отменить", action)
    Resolution.NotFound -> error("Не нашла такое напоминание.")
    }
}

internal suspend fun ActionExecutor.deleteAll(
    action: AssistantAction.DeleteAll,
    ctx: ConversationContext,
): Step = run {
    val (ops, name) = when (action.type) {
        RecordType.REMINDER -> reminders.active().userVisibleReminders().map { DestructiveOp(RecordType.REMINDER, it.id, it.text, cancelOnly = true) } to
            Triple("активное напоминание", "активных напоминания", "активных напоминаний")
        RecordType.TASK -> tasks.all().filter { !it.done }.map { DestructiveOp(RecordType.TASK, it.id, it.title) } to
            Triple("задачу в работе", "задачи в работе", "задач в работе")
        else -> return error("Так удалять сразу всё не умею.")
    }
    if (ops.isEmpty()) return query(if (action.type == RecordType.TASK) "Активных задач нет — удалять нечего." else "Активных напоминаний нет — удалять нечего.")
    Step(emptyList(), confirm = PendingConfirmation("Удалить ${ExpenseAnalytics.plural(ops.size, name.first, name.second, name.third)}?", ops))
}

internal suspend fun ActionExecutor.rescheduleReminder(
    action: AssistantAction.RescheduleReminder,
    ctx: ConversationContext,
): Step = run {
        val today = time.today()
        val zone = time.zone()
        val now = time.now()
     when (val r = resolver.resolve(action.target, ctx.focus, ctx.recent)) {
    is Resolution.Found -> {
        if (r.ref.type == RecordType.TASK) {
            // «Перенеси купить молоко на завтра» без слова «задачу» — нашлась задача.
            val t = tasks.get(r.ref.id) ?: return error("Задача не найдена.")
            val d = action.date ?: action.triggerAt?.atZone(zone)?.toLocalDate()
            val tm = action.time ?: action.triggerAt?.atZone(zone)?.toLocalTime()
            if (d == null && tm == null) return error("Задачу можно перенести на день или время, например: «на завтра».")
            val upd = tasks.update(t.copy(dueDate = d ?: t.dueDate ?: today, dueTime = tm ?: t.dueTime))
            TaskReminders.schedule(upd, reminders, scheduler, zone, time.now())
            val due = upd.dueDate?.let { dd -> " на ${RuFormat.dateFull(dd, today).removePrefix("в ")}" + (upd.dueTime?.let { " в ${RuFormat.time(it)}" } ?: "") } ?: ""
            return changed("Перенесла задачу ${RuFormat.quote(upd.title)}$due.", r.ref)
        }
        val cur = reminders.get(r.ref.id) ?: return error("Напоминание не найдено.")
        // Сдвиг считается от срока, если он ещё впереди, иначе (уже сработало) — от «сейчас»: «отложи на 10 минут».
        val at = when {
            action.triggerAt != null -> action.triggerAt
            action.shiftSeconds != null -> (if (cur.active && cur.triggerAt.isAfter(now)) cur.triggerAt else now).plusSeconds(action.shiftSeconds)
            else -> {
                val base = cur.triggerAt.atZone(zone)
                var z = java.time.ZonedDateTime.of(action.date ?: base.toLocalDate(), action.time ?: base.toLocalTime(), zone)
                if (action.date == null && !z.toInstant().isAfter(now)) z = z.plusDays(1)
                z.toInstant()
            }
        }
        if (!at.isAfter(now)) return error("Это время уже прошло. Скажите, например: «перенеси на завтра в 10».")
        val updated = reminders.update(cur.copy(triggerAt = at, active = true))
        scheduler.schedule(updated)
        changed("Перенесла напоминание ${RuFormat.quote(updated.text)} на ${RuFormat.dateTime(at, zone, now)}.", r.ref)
    }
    is Resolution.Ambiguous -> ambiguous(r.options, "перенести", action)
    Resolution.NotFound -> error("Не нашла, что переносить: такого напоминания или задачи нет.")
    }
}

internal suspend fun ActionExecutor.queryReminders(
    action: AssistantAction.QueryReminders,
    ctx: ConversationContext,
): Step = run {
        val zone = time.zone()
        val now = time.now()
    val active = reminders.active().userVisibleReminders()
    query(
        if (active.isEmpty()) "Активных напоминаний нет."
        else "Напоминания:\n" + active.take(15).joinToString("\n") { r ->
            "• ${r.text} — ${RuFormat.dateTime(r.triggerAt, zone, now)}" + (r.recurrence?.let { " (${it.describeRu()})" } ?: "")
        },
    )
}

    /** Сводка дня: задачи (и просроченные — для сегодня), напоминания, расходы. */
internal suspend fun ActionExecutor.agenda(date: java.time.LocalDate): String {
        val today = time.today()
        val zone = time.zone()
        val now = time.now()
        val nowTime = time.zonedNow().toLocalTime()
        val all = tasks.all()
        val dayTasks = all.filter { !it.done && it.dueDate == date }
        val overdue = if (date == today) all.filter { it.isOverdue(today, nowTime) && it.dueDate != today } else emptyList()
        // Расписания сценариев в плане дня не показываем: сценарий — это не «дело на сегодня».
        val dayReminders = reminders.active().userVisibleReminders().filter { it.triggerAt.atZone(zone).toLocalDate() == date }
        val spent = if (!date.isAfter(today)) expenses.between(date, date) else emptyList()
        val dayName = RuFormat.date(date, today).removePrefix("в ")
        val extras = try { agendaExtras(date) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { ai.nova.core.skills.AgendaExtras() }
        val weather = (extras.weather?.let { "$it\n" } ?: "") +
            (if (extras.birthdays.isNotEmpty()) "${if (date == today) "Сегодня" else "В этот день"} день рождения: ${extras.birthdays.joinToString(", ")} — можно сказать «поздравь ${extras.birthdays.first().substringBefore(' ')}».\n" else "")
        if (dayTasks.isEmpty() && overdue.isEmpty() && dayReminders.isEmpty() && spent.isEmpty() && extras.events.isEmpty()) {
            val undated = all.count { !it.done && it.dueDate == null }
            return weather + "На $dayName ничего не запланировано." + if (undated > 0) " Задач без срока: $undated." else ""
        }
        val sb = StringBuilder(weather + "План на $dayName:")
        if (extras.events.isNotEmpty()) sb.append("\nКалендарь:\n" + extras.events.joinToString("\n") { "• $it" })
        if (dayTasks.isNotEmpty()) sb.append("\nЗадачи:\n" + dayTasks.joinToString("\n") { t -> "• ${t.title}" + (t.dueTime?.let { " в ${RuFormat.time(it)}" } ?: "") })
        if (overdue.isNotEmpty()) sb.append("\nПросрочено:\n" + overdue.joinToString("\n") { "! ${it.title}" })
        if (dayReminders.isNotEmpty()) sb.append("\nНапоминания:\n" + dayReminders.joinToString("\n") { "• ${it.text} — ${RuFormat.time(it.triggerAt.atZone(zone).toLocalTime())}" })
        if (spent.isNotEmpty()) {
            val sum = spent.groupBy { it.currency }.entries.joinToString(", ") { (c, l) -> Money.format(l.sumOf { it.amountMinor }, c) }
            sb.append("\nПотрачено: $sum")
        }
        return sb.toString()
    }

internal fun ActionExecutor.describeTasks(all: List<TaskItem>, filter: TaskFilter): String {
        val today = time.today()
        val nowTime = time.zonedNow().toLocalTime()
        val (title, list) = when (filter) {
            TaskFilter.TODAY -> "Задачи на сегодня" to all.filter { !it.done && (it.dueDate == today || it.isOverdue(today, nowTime)) }
            TaskFilter.TOMORROW -> "Задачи на завтра" to all.filter { !it.done && it.dueDate == today.plusDays(1) }
            TaskFilter.WEEK -> "Задачи на неделю" to all.filter { t -> !t.done && t.dueDate?.let { d -> !d.isAfter(today.plusDays(7)) } == true }
            TaskFilter.OVERDUE -> "Просроченные задачи" to all.filter { it.isOverdue(today, nowTime) }
            TaskFilter.ACTIVE -> "Активные задачи" to all.filter { !it.done }
            TaskFilter.COMPLETED -> "Выполненные задачи" to all.filter { it.done }
            TaskFilter.ALL -> "Все задачи" to all
        }
        if (list.isEmpty()) return when (filter) {
            TaskFilter.OVERDUE -> "Просроченных задач нет."
            TaskFilter.TODAY -> "На сегодня задач нет."
            TaskFilter.COMPLETED -> "Выполненных задач пока нет."
            else -> "Задач нет."
        }
        return "$title (${list.size}):\n" + list.take(20).joinToString("\n") { t ->
            val due = t.dueDate?.let { d -> " — " + RuFormat.date(d, today) + (t.dueTime?.let { " ${RuFormat.time(it)}" } ?: "") } ?: ""
            val mark = if (t.done) "✓" else if (t.isOverdue(today, nowTime)) "!" else "•"
            "$mark ${t.title}$due"
        }
    }
