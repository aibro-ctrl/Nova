package ai.nova.core.assistant

import ai.nova.core.domain.ExpenseRepository
import ai.nova.core.domain.MemoryRepository
import ai.nova.core.domain.NoteRepository
import ai.nova.core.domain.ReminderRepository
import ai.nova.core.domain.TaskRepository
import ai.nova.core.finance.ExpenseAnalytics
import ai.nova.core.model.userVisibleReminders
import ai.nova.core.model.RecordType
import ai.nova.core.search.SearchService
import ai.nova.core.util.TimeSource

/** Итог выполнения одного действия. */
data class Outcome(val text: String, val kind: Kind, val record: RecordRef? = null, val link: String? = null) {
    enum class Kind { CHANGED, QUERY, QUESTION, ERROR }
}

data class ExecutionResult(
    val outcomes: List<Outcome>,
    val pendingConfirmation: PendingConfirmation? = null,
    val pendingChoice: PendingChoice? = null,
) {
    val hasErrors: Boolean get() = outcomes.any { it.kind == Outcome.Kind.ERROR }
    val hasQueries: Boolean get() = outcomes.any { it.kind == Outcome.Kind.QUERY }
    val needsAnswer: Boolean get() = pendingConfirmation != null || pendingChoice != null || outcomes.any { it.kind == Outcome.Kind.QUESTION }
}

/**
 * Исполняет проверенные действия над локальным хранилищем. Не зависит от AI:
 * одни и те же действия приходят и из облачной модели, и из офлайн-парсера.
 */
class ActionExecutor(
    internal val notes: NoteRepository,
    internal val expenses: ExpenseRepository,
    internal val tasks: TaskRepository,
    internal val reminders: ReminderRepository,
    internal val memories: MemoryRepository,
    internal val search: SearchService,
    internal val resolver: TargetResolver,
    internal val scheduler: ReminderScheduler,
    internal val time: TimeSource,
    internal val device: DeviceController = UnsupportedDevice,
    /**
     * Правила для заблокированного экрана или null, если телефон разблокирован.
     * Что разрешено — решает пользователь в настройках; по умолчанию личные данные скрыты.
     */
    internal val lockPolicy: () -> LockPolicy? = { null },
    internal val shopping: ai.nova.core.data.SqlShoppingRepository? = null,
    internal val routines: ai.nova.core.data.SqlRoutineRepository? = null,
    internal val secrets: ai.nova.core.data.SecretNoteStore? = null,
    /** Погода и события календаря телефона для плана на день. */
    internal val agendaExtras: suspend (java.time.LocalDate) -> ai.nova.core.skills.AgendaExtras = { ai.nova.core.skills.AgendaExtras() },
    /** Дни рождения из контактов телефона — вместе с записанными в Нова. */
    internal val contactBirthdays: suspend () -> List<Pair<String, java.time.MonthDay>> = { emptyList() },
    /** Напоминание «настойчиво, пока не отмечу» создано: приложение запоминает его id и интервал повтора (минут). */
    internal val onPersistentReminder: (String, Int) -> Unit = { _, _ -> },
    /** Критичное напоминание: сработает будильником с полным экраном до «Готово». */
    internal val onCriticalReminder: (String) -> Unit = {},
    /** Напоминание отменили — перестаём его повторять и звонить по нему. */
    internal val onReminderCancelled: (String) -> Unit = {},
    /** Создан план с датой: ассистент предложит добавить его в календарь. */
    internal val onPlanCreated: (PlanCalendar) -> Unit = {},
    /** Где искать видео: человек уже выбрал YouTube, VK Видео или Rutube (null — ещё не выбрал). */
    internal val videoPlatform: () -> VideoPlatform? = { null },
    /** Выбор платформы запомнен: приложение сохраняет его в настройках. */
    internal val onVideoPlatform: (VideoPlatform) -> Unit = {},
    /** Что Нова сделала последним: для «отмени» и «верни как было». */
    internal val journal: ActionJournal = ActionJournal(),
    /** Имя, город и сохранённые места: в executor их нет, их даёт приложение из настроек. */
    internal val userFacts: () -> List<String> = { emptyList() },
) {
    /** Видео и маршруты: своё состояние ожидания, свой файл — см. [RouteFlows]. */
    internal val routes = RouteFlows(device, onVideoPlatform)

    /** Ждём ответ про платформу видео — этот вопрос важнее остальных уточнений. */
    fun awaitingVideo(): Boolean = routes.awaitingVideo()

    /** Ответ на «YouTube, VK Видео или Rutube?»; null — человек говорит о другом, вопрос снимаем. */
    suspend fun answerVideo(text: String): ExecutionResult? = routes.answerVideo(text)

    /** Ждём уточнения по маршруту: «посидеть или перекусить?» или ответа «ещё» вместо прошлого места. */
    fun awaitingPlace(): Boolean = routes.awaitingPlace()

    /** Ответ по маршруту: вид еды или «ещё» / «другое» / «не то»; null — ожидание снимаем. */
    suspend fun answerPlace(text: String): ExecutionResult? = routes.answerPlace(text)

    /**
     * Сценарий по расписанию выполняется сам, когда телефон обычно заблокирован. Его создал владелец на разблокированном
     * телефоне (создание сценариев на блокировке запрещено), поэтому на время запуска правила блокировки не действуют.
     */
    @Volatile var trusted: Boolean = false

    internal val things = ai.nova.core.personal.ThingsBook(memories)
    internal val debts = ai.nova.core.personal.DebtBook(memories)
    internal val deadlines = ai.nova.core.personal.DeadlineBook(memories)

    /** Задача с датой — запоминаем её, чтобы следующая фраза «в календарь» добавила событие. */
    internal fun calendarOffer(title: String, date: java.time.LocalDate?, time: java.time.LocalTime?, details: String? = null) {
        if (date == null) return
        val zone = this.time.zone()
        val at = if (time != null) date.atTime(time).atZone(zone).toInstant() else date.atStartOfDay(zone).toInstant()
        val name = listOfNotNull(title, details?.takeIf { it.isNotBlank() }).joinToString(": ")
        runCatching { onPlanCreated(PlanCalendar(name, at, allDay = time == null)) }
    }

    internal fun longDate(d: java.time.LocalDate): String = "${d.dayOfMonth} ${MONTHS_GEN[d.monthValue - 1]}" + if (d.year != time.today().year) " ${d.year}" else ""

    internal fun daysLeft(d: java.time.LocalDate): String = when (val n = java.time.temporal.ChronoUnit.DAYS.between(time.today(), d)) {
        0L -> "сегодня"
        1L -> "завтра"
        in 2L..60L -> "через ${RuFormat.count(n.toInt(), "день", "дня", "дней")}"
        in Long.MIN_VALUE..-1L -> "истёк"
        else -> "через ${RuFormat.count((n / 30).toInt(), "месяц", "месяца", "месяцев")}"
    }

    suspend fun execute(actions: List<AssistantAction>, context: ConversationContext): ExecutionResult {
        // Человек сказал что-то другое — «где искать видео», «посидеть или перекусить?» и «ещё» больше не ждут ответа.
        routes.reset()
        val outcomes = ArrayList<Outcome>()
        val confirmOps = ArrayList<DestructiveOp>()
        val confirmQuestions = ArrayList<String>()
        for ((index, action) in actions.withIndex()) {
            val step = runAction(action, context)
            outcomes += step.outcomes
            step.record?.let { context.touchRecord(it) }
            if (action is AssistantAction.CreateNote || action is AssistantAction.CreateExpense || action is AssistantAction.CreateTask ||
                action is AssistantAction.CreateReminder || action is AssistantAction.Remember
            ) {
                step.created?.let { context.lastCreated = it; context.lastListAdded = emptyList() } ?: step.record?.let { context.lastCreated = it }
            }
            remember(action, step)
            step.confirm?.let { confirmOps += it.operations; confirmQuestions += it.question }
            if (step.choice != null) {
                // Остальные действия подождут ответа пользователя — выполнять их вслепую нельзя.
                val skipped = actions.size - index - 1
                if (skipped > 0) outcomes += Outcome("Остальную часть команды выполню после уточнения.", Outcome.Kind.QUESTION)
                return ExecutionResult(
                    outcomes,
                    confirmOps.takeIf { it.isNotEmpty() }?.let { PendingConfirmation(confirmQuestions.joinToString(" "), it) },
                    step.choice.copy(remaining = actions.drop(index + 1)),
                )
            }
        }
        val confirmation = if (confirmOps.isEmpty()) null else PendingConfirmation(
            (if (confirmQuestions.size == 1) confirmQuestions.first() else "Подтвердите: " + confirmQuestions.joinToString(" ")) +
                " Скажите «да» или «нет».",
            confirmOps,
        )
        return ExecutionResult(outcomes, confirmation, null)
    }

    /** Выполняет подтверждённые пользователем разрушительные операции. */
    suspend fun applyConfirmed(pending: PendingConfirmation, context: ConversationContext): ExecutionResult {
        var done = 0
        for (op in pending.operations) {
            // Снимаем копию до удаления: «верни» должно восстанавливать запись, а не сообщать, что её нет.
            val snapshot = snapshotOf(op)
            val ok = when (op.type) {
                RecordType.NOTE, RecordType.IDEA -> notes.delete(op.id)
                RecordType.EXPENSE -> expenses.delete(op.id)
                RecordType.TASK -> tasks.delete(op.id).also { if (it) TaskReminders.cancel(op.title, reminders, scheduler) }
                RecordType.REMINDER -> {
                    scheduler.cancel(op.id)
                    // Отменённое напоминание не должно больше «доставать»: снимаем настойчивость и критичный сигнал.
                    onReminderCancelled(op.id)
                    if (op.cancelOnly) reminders.cancel(op.id) != null else reminders.delete(op.id)
                }
                RecordType.MEMORY -> memories.delete(op.id)
            }
            if (ok) {
                done++
                context.forgetRecord(op.id)
                rememberDeletion(op, snapshot)
            }
        }
        val text = when {
            done == 0 -> "Ничего не изменилось: записи уже удалены."
            pending.operations.size == 1 -> {
                val op = pending.operations.first()
                if (op.type == RecordType.REMINDER) "Готово, напоминание ${RuFormat.quote(op.title)} отменено." else "Готово, удалила ${RuFormat.quote(op.title)}."
            }
            else -> "Готово, удалила ${ExpenseAnalytics.plural(done, "запись", "записи", "записей")}."
        }
        return ExecutionResult(listOf(Outcome(text, Outcome.Kind.CHANGED)))
    }

    /** «Удалить заметку», а не «Удалить заметка». */
    internal fun accusative(t: RecordType): String = when (t) {
        RecordType.NOTE -> "заметку"
        RecordType.IDEA -> "идею"
        RecordType.TASK -> "задачу"
        RecordType.REMINDER -> "напоминание"
        RecordType.EXPENSE -> "расход"
        RecordType.MEMORY -> "запись в памяти"
    }

    private suspend fun performDevice(command: DeviceCommand): Step {
        val r = device.perform(command)
        return if (r.ok) query(r.text, r.link) else error(r.text)
    }

    internal fun changed(text: String, record: RecordRef? = null) = Step(listOf(Outcome(text, Outcome.Kind.CHANGED, record)), record)
    internal fun query(text: String, link: String? = null) = Step(listOf(Outcome(text, Outcome.Kind.QUERY, link = link)))
    internal fun question(text: String) = Step(listOf(Outcome(text, Outcome.Kind.QUESTION)))
    internal fun error(text: String) = Step(listOf(Outcome(text, Outcome.Kind.ERROR)))

    /**
     * Запоминаем обратимое изменение: созданную запись или отметку «сделано».
     * Всё остальное (правки, дописывание, удаления) в журнал не идёт — их откат
     * требует хранения прошлой версии и отдельного подтверждения.
     */
    internal fun remember(action: AssistantAction, step: Step) {
        val ref = step.record ?: step.created ?: return
        when {
            action is AssistantAction.CompleteTask -> journal.record(ActionJournal.Toggle(ref.type, ref.id, ref.title, action.done))
            action is AssistantAction.CreateNote || action is AssistantAction.CreateExpense || action is AssistantAction.CreateTask ||
                action is AssistantAction.CreateReminder || action is AssistantAction.Remember ->
                journal.record(ActionJournal.Created(ref.type, ref.id, ref.title))
        }
    }

    internal fun ambiguous(options: List<RecordRef>, verb: String, action: AssistantAction): Step {
        val list = options.mapIndexed { i, o -> "${i + 1}) ${o.type.titleRu.lowercase()} ${RuFormat.quote(o.title)}" }.joinToString(", ")
        val question = "Нашла несколько подходящих записей: $list. Какую $verb?"
        return Step(listOf(Outcome(question, Outcome.Kind.QUESTION)), choice = PendingChoice(question, options, action))
    }

    private suspend fun runAction(action: AssistantAction, ctx: ConversationContext): Step {
        (if (trusted) null else lockPolicy())?.let { policy ->
            if (!policy.allows(action)) {
                return error("Разблокируйте — ${lockedReason(action)} без разблокировки не разрешено (это меняется в настройках Нова).")
            }
        }
        val now = time.now()
        val zone = time.zone()
        val today = time.today()
        return when (action) {
            is AssistantAction.CreateNote -> createNote(action, ctx)

            is AssistantAction.AppendNote -> appendNote(action, ctx)

            is AssistantAction.UpdateNote -> updateNote(action, ctx)

            is AssistantAction.DeleteNote -> deleteNote(action, ctx)

            is AssistantAction.QueryNotes -> queryNotes(action, ctx)

            is AssistantAction.CreateExpense -> createExpense(action, ctx)

            is AssistantAction.QueryExpenses -> queryExpenses(action, ctx)

            is AssistantAction.DeleteExpenses -> deleteExpenses(action, ctx)

            is AssistantAction.CreateTask -> createTask(action, ctx)

            is AssistantAction.CompleteTask -> completeTask(action, ctx)

            is AssistantAction.QueryTasks -> queryTasks(action, ctx)

            is AssistantAction.DeleteTask -> deleteTask(action, ctx)

            is AssistantAction.CreateReminder -> createReminder(action, ctx)

            is AssistantAction.CancelReminder -> cancelReminder(action, ctx)

            is AssistantAction.DeleteAll -> deleteAll(action, ctx)

            is AssistantAction.RescheduleReminder -> rescheduleReminder(action, ctx)

            is AssistantAction.RescheduleTask -> rescheduleTask(action, ctx)

            is AssistantAction.QueryReminders -> queryReminders(action, ctx)

            is AssistantAction.Remember -> {
                val m = memories.create(action.content, action.category)
                ctx.lastWrite = LastWrite(WriteKind.MEMORY, at = time.now())
                changed("Запомнила: ${m.content}", RecordRef(RecordType.MEMORY, m.id, m.content))
            }

            is AssistantAction.ForgetMemory -> forgetMemory(action, ctx)

            is AssistantAction.ShowProfile -> showProfile(action, ctx)

            is AssistantAction.QueryMemories -> queryMemories(action, ctx)

            is AssistantAction.Search -> search(action, ctx)

            is AssistantAction.Clarify -> clarify(action, ctx)

            is AssistantAction.Agenda -> query(agenda(action.date))

            is AssistantAction.DeleteLast -> deleteLast(action, ctx)

            is AssistantAction.UndoLast -> undoLast(ctx)

            is AssistantAction.Device -> {
                val command = action.command
                // Маршрут — не поиск адреса: сначала находим место рядом и строим путь до точки.
                if (command is DeviceCommand.Navigate) return routes.navigate(command)
                // Видео: платформу спрашиваем один раз и запоминаем; явное «на ютубе» в фразе главнее.
                val step = if (command is DeviceCommand.Play && command.youtube && command.platform == null) {
                    val chosen = videoPlatform()
                    if (chosen == null) {
                        routes.expectVideo(command.query)
                        return query(VideoChoice.question(command.query))
                    }
                    performDevice(command.copy(platform = chosen))
                } else performDevice(command)
                if (command is DeviceCommand.CalendarEvent && step.outcomes.none { it.kind == Outcome.Kind.ERROR }) {
                    ctx.lastWrite = LastWrite(WriteKind.EVENT, at = time.now())
                }
                step
            }

            is AssistantAction.AddToList -> addToList(action, ctx)

            is AssistantAction.QueryList -> queryList(action, ctx)

            is AssistantAction.CheckListItem -> checkListItem(action, ctx)

            is AssistantAction.ClearList -> clearList(action, ctx)

            is AssistantAction.CreateRoutine -> {
                val repo = routines ?: return error("Сценарии пока недоступны.")
                if (action.commands.isEmpty()) return error("Не поняла, что делать по этой фразе.")
                val r = repo.save(action.trigger, action.commands)
                val rule = action.schedule
                val text = ai.nova.core.model.Routine.SCHEDULE_PREFIX + r.trigger
                val key = ai.nova.core.model.Routine.normalize(r.trigger)
                // Старое расписание того же сценария снимаем всегда: человек мог убрать повтор.
                reminders.all().filter {
                    it.text.startsWith(ai.nova.core.model.Routine.SCHEDULE_PREFIX) &&
                        ai.nova.core.model.Routine.normalize(it.text.removePrefix(ai.nova.core.model.Routine.SCHEDULE_PREFIX)) == key
                }.forEach { reminders.delete(it.id); scheduler.cancel(it.id) }
                if (rule != null) {
                    val rem = reminders.create(text, rule.nextAfter(now, zone, now), rule, zone.id)
                    scheduler.schedule(rem)
                    return changed(
                        "Готово! ${r.trigger} выполню сама: ${r.commands.joinToString("; ")}. " +
                            "Сводку скажу вслух и оставлю целиком в истории общения — перечитать можно в любой момент.",
                    )
                }
                changed("Готово! Когда скажете ${RuFormat.quote(r.trigger)}, я выполню: ${r.commands.joinToString("; ")}.")
            }

            AssistantAction.QueryRoutines -> {
                val list = routines?.all().orEmpty()
                query(
                    if (list.isEmpty()) "Сценариев пока нет. Скажите, например: «когда я говорю спокойной ночи — поставь будильник на 7 и включи не беспокоить»."
                    else {
                        // По расписанию — те, у кого есть напоминание «Сценарий: …».
                        val timed = reminders.active().map { it.text }.filter { it.startsWith(ai.nova.core.model.Routine.SCHEDULE_PREFIX) }
                            .map { ai.nova.core.model.Routine.normalize(it.removePrefix(ai.nova.core.model.Routine.SCHEDULE_PREFIX)) }.toSet()
                        "Сценарии:\n" + list.joinToString("\n") { r ->
                            if (ai.nova.core.model.Routine.normalize(r.trigger) in timed) "• ${r.trigger} (сам) → ${r.commands.joinToString("; ")}"
                            else "• «${r.trigger}» → ${r.commands.joinToString("; ")}"
                        }
                    },
                )
            }

            is AssistantAction.DeleteRoutine -> {
                val repo = routines ?: return error("Сценарии пока недоступны.")
                val key = ai.nova.core.model.Routine.normalize(action.trigger)
                val all = repo.all()
                val partial = all.filter { key in ai.nova.core.model.Routine.normalize(it.trigger) }
                val r = all.firstOrNull { ai.nova.core.model.Routine.normalize(it.trigger) == key }
                    ?: partial.singleOrNull()
                    // Под часть названия подходят несколько сценариев — не удаляем первый попавшийся.
                    ?: if (partial.size > 1) return error("Таких сценариев несколько: ${partial.joinToString(", ") { RuFormat.quote(it.trigger) }}. Назовите точнее.")
                    else return error("Не нашла сценарий ${RuFormat.quote(action.trigger)}.")
                repo.delete(r.id)
                val scheduledKey = ai.nova.core.model.Routine.normalize(r.trigger)
                reminders.all().filter {
                    it.text.startsWith(ai.nova.core.model.Routine.SCHEDULE_PREFIX) &&
                        ai.nova.core.model.Routine.normalize(it.text.removePrefix(ai.nova.core.model.Routine.SCHEDULE_PREFIX)) == scheduledKey
                }.forEach { reminders.delete(it.id); scheduler.cancel(it.id) }
                changed("Удалила сценарий ${RuFormat.quote(r.trigger)}.")
            }

            is AssistantAction.AddSubscription -> addSubscription(action, ctx)

            is AssistantAction.QuerySubscriptions -> querySubscriptions(action, ctx)

            is AssistantAction.CancelSubscription -> cancelSubscription(action, ctx)

            is AssistantAction.AddBirthday -> addBirthday(action, ctx)

            is AssistantAction.QueryBirthdays -> queryBirthdays(action, ctx)

            is AssistantAction.CreateList -> createList(action, ctx)

            is AssistantAction.QueryLists -> queryLists(action, ctx)

            is AssistantAction.AddDeadline -> addDeadline(action, ctx)

            is AssistantAction.QueryDeadlines -> queryDeadlines(action, ctx)

            is AssistantAction.RemoveDeadline -> removeDeadline(action, ctx)

            is AssistantAction.Export -> {
                val zone = time.zone()
                val format = action.format
                // Что именно выгружаем и в каком виде: таблица, текст для чтения, календарь или всё сразу.
                val (content, count, what) = when (format) {
                    ai.nova.core.export.ExportFormat.MARKDOWN -> when (action.kind) {
                        "tasks" -> tasks.all().let { Triple(ai.nova.core.export.MarkdownExport.tasks(it, today), it.size, "задач") }
                        else -> notes.all().let { Triple(ai.nova.core.export.MarkdownExport.notes(it, zone), it.size, "заметок и идей") }
                    }
                    ai.nova.core.export.ExportFormat.ICS -> {
                        val list = reminders.all().userVisibleReminders()
                        Triple(ai.nova.core.export.IcsExport.calendar(list, tasks.all(), now, zone), list.size + tasks.all().count { !it.done && it.dueDate != null }, "событий")
                    }
                    ai.nova.core.export.ExportFormat.JSON -> {
                        val n = notes.all(); val t = tasks.all(); val e = expenses.all(); val r = reminders.all().userVisibleReminders(); val m = memories.all()
                        Triple(
                            ai.nova.core.export.JsonExport.all(n, t, e, r, m, now),
                            n.size + t.size + e.size + r.size + m.size,
                            "записей",
                        )
                    }
                    ai.nova.core.export.ExportFormat.CSV -> when (action.kind) {
                        "tasks" -> tasks.all().let { Triple(ai.nova.core.export.CsvExport.tasks(it, zone), it.size, "задач") }
                        "debts" -> debts.all().let { l -> Triple(ai.nova.core.export.CsvExport.debts(l.map { it.person to it.amount }), l.size, "долгов") }
                        "notes" -> notes.all().let { l -> Triple(ai.nova.core.export.CsvExport.notes(l, zone), l.size, "заметок и идей") }
                        else -> (if (action.from != null && action.to != null) expenses.between(action.from, action.to) else expenses.all())
                            .let { Triple(ai.nova.core.export.CsvExport.expenses(it), it.size, "расходов") }
                    }
                }
                if (count == 0) return query("Выгружать нечего: $what ${if (action.from != null) "за этот период " else ""}нет.")
                val name = ai.nova.core.export.ExportFiles.name(action.kind, format, today, action.from, action.to)
                val r = device.perform(DeviceCommand.ShareFile(name, format.mime, content))
                val done = when (format) {
                    ai.nova.core.export.ExportFormat.MARKDOWN -> "Готов файл Markdown"
                    ai.nova.core.export.ExportFormat.ICS -> "Готов календарь"
                    ai.nova.core.export.ExportFormat.JSON -> "Готова выгрузка JSON"
                    ai.nova.core.export.ExportFormat.CSV -> "Готова таблица"
                }
                if (r.ok) query("$done: ${RuFormat.count(count, "строка", "строки", "строк")}. ${r.text}") else error(r.text)
            }

            is AssistantAction.SendList -> {
                val repo = shopping ?: return error("Списки пока недоступны.")
                val listName = listNamed(action.listName)
                val left = repo.all().filter { it.listName.equals(listName, true) && !it.done }
                if (left.isEmpty()) return error("Список ${RuFormat.quote(listName)} пуст — отправлять нечего.")
                val head = if (listName == ai.nova.core.model.ShoppingItem.DEFAULT_LIST) "Купить" else listName
                val text = "$head: " + left.joinToString(", ") { it.text.lowercase() }
                val cmd = when {
                    action.who != null -> DeviceCommand.Message(action.who, text)
                    else -> DeviceCommand.Share(action.app.orEmpty(), text)
                }
                val r = device.perform(cmd)
                if (r.ok) query(r.text) else error(r.text)
            }

            is AssistantAction.ShareNote -> {
                val ref = action.last?.let { pick -> lastNote(pick, ctx) }
                if (action.last != null && ref == null) {
                    return error(
                        when (action.last) {
                            NotePick.IDEA -> "Идей пока нет — отправлять нечего."
                            NotePick.NOTE -> "У вас пока нет заметок — отправлять нечего."
                            NotePick.ANY -> "Записей пока нет — отправлять нечего."
                        },
                    )
                }
                val resolved = if (ref != null) Resolution.Found(ref) else resolver.resolve(action.target, ctx.focus, ctx.recent)
                when (resolved) {
                    is Resolution.Found -> {
                        val note = notes.get(resolved.ref.id) ?: return error("Запись не найдена.")
                        val body = if (note.content.isBlank() || note.content.equals(note.title, true)) note.title
                        else "${note.title}\n\n${note.content}"
                        val r = device.perform(DeviceCommand.Share(action.app.orEmpty(), body))
                        if (r.ok) query(r.text) else error(r.text)
                    }
                    is Resolution.Ambiguous -> ambiguous(resolved.options, "отправить", action)
                    Resolution.NotFound -> error("Не нашла такую запись — уточните, какую отправить.")
                }
            }

            is AssistantAction.PutThing -> putThing(action, ctx)

            is AssistantAction.AddDebt -> addDebt(action, ctx)

            is AssistantAction.SettleDebt -> settleDebt(action, ctx)

            is AssistantAction.QueryDebts -> queryDebts(action, ctx)

            is AssistantAction.CreateSecretNote -> createSecretNote(action, ctx)

            is AssistantAction.UpdateLastExpense -> updateLastExpense(action, ctx)
        }
    }

    internal fun lockedReason(action: AssistantAction): String = when (action) {
        is AssistantAction.Device -> when (action.command) {
            is DeviceCommand.Call, is DeviceCommand.Message -> "звонить и писать"
            is DeviceCommand.OpenApp -> "открывать приложения"
            else -> "это действие"
        }
        is AssistantAction.CreateNote, is AssistantAction.CreateExpense, is AssistantAction.CreateTask,
        is AssistantAction.CreateReminder, is AssistantAction.Remember, is AssistantAction.AppendNote -> "добавлять записи"
        is AssistantAction.QueryExpenses, is AssistantAction.QueryTasks, AssistantAction.QueryReminders,
        is AssistantAction.QueryMemories, is AssistantAction.Search, is AssistantAction.Agenda -> "смотреть записи"
        is AssistantAction.ShareNote, is AssistantAction.SendList, is AssistantAction.Export -> "отправлять записи"
        else -> "изменять и удалять записи"
    }

}

/** Формат пункта при добавлении в заметку (общий для репозитория и исполнителя). */
internal object SqlBullet {
    fun item(text: String) = ai.nova.core.data.SqlNoteRepository.appendLine("", text)
}

internal const val SUBSCRIPTIONS = "Подписки"
internal val MONTHS_GEN = listOf("января", "февраля", "марта", "апреля", "мая", "июня", "июля", "августа", "сентября", "октября", "ноября", "декабря")
