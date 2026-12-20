/** Заметки, идеи, списки, поиск, память и отмена последнего действия. */

package ai.nova.core.assistant

import ai.nova.core.finance.ExpenseAnalytics
import ai.nova.core.data.jsonOf
import ai.nova.core.data.instant
import ai.nova.core.data.long
import ai.nova.core.data.str
import ai.nova.core.data.strList
import ai.nova.core.model.NoteKind
import ai.nova.core.model.Recurrence
import ai.nova.core.model.userVisibleReminders
import ai.nova.core.model.RecordType
import ai.nova.core.nlp.Money
import ai.nova.core.nlp.TextAnalysis

internal suspend fun ActionExecutor.createNote(
    action: AssistantAction.CreateNote,
    ctx: ConversationContext,
): Step = run {
    // Текст из распознавания речи приходит «одной строкой» — приводим его в читаемый вид.
    val content = ai.nova.core.nlp.DictationText.polishRaw(action.content)
    val note = notes.create(action.kind, action.title, content, action.tags)
    val ref = RecordRef(action.kind.recordType, note.id, note.title)
    ctx.lastWrite = LastWrite(if (action.kind == NoteKind.IDEA) WriteKind.IDEA else WriteKind.NOTE, at = time.now())
    changed(if (action.kind == NoteKind.IDEA) "Записала идею ${RuFormat.quote(note.title)}." else "Создала заметку ${RuFormat.quote(note.title)}.", ref)
}

internal suspend fun ActionExecutor.updateNote(
    action: AssistantAction.UpdateNote,
    ctx: ConversationContext,
): Step = run {
     when (val r = resolver.resolve(action.target, ctx.focus, ctx.recent)) {
    is Resolution.Found -> {
        val note = notes.get(r.ref.id) ?: return error("Запись не найдена.")
        journal.record(ActionJournal.Edited(RecordType.NOTE, note.id, note.title, noteSnapshot(note)))
        val updated = notes.update(note.copy(title = action.title ?: note.title, content = action.content ?: note.content))
        changed("Обновила ${RuFormat.quote(updated.title)}.", r.ref.copy(title = updated.title))
    }
    is Resolution.Ambiguous -> ambiguous(r.options, "изменить", action)
    Resolution.NotFound -> error("Не нашла запись, которую нужно изменить.")
    }
}

internal suspend fun ActionExecutor.deleteNote(
    action: AssistantAction.DeleteNote,
    ctx: ConversationContext,
): Step = run {
     when (val r = resolver.resolve(action.target, ctx.focus, ctx.recent)) {
    is Resolution.Found -> Step(emptyList(), confirm = PendingConfirmation(
        "Удалить ${accusative(r.ref.type)} ${RuFormat.quote(r.ref.title)}?", listOf(DestructiveOp(r.ref.type, r.ref.id, r.ref.title)),
    ))
    is Resolution.Ambiguous -> ambiguous(r.options, "удалить", action)
    Resolution.NotFound -> error("Не нашла такую запись.")
    }
}

internal suspend fun ActionExecutor.queryNotes(
    action: AssistantAction.QueryNotes,
    ctx: ConversationContext,
): Step = run {
    val kind = action.kind
    val list = (if (kind == null) notes.all() else notes.all(kind))
        .sortedByDescending { it.createdAt }
        .take(action.limit)
    if (list.isEmpty()) {
        query(
            when (kind) {
                NoteKind.IDEA -> "Идей пока нет. Скажите «запиши идею…», и я сохраню."
                NoteKind.NOTE -> "Заметок пока нет. Скажите «запиши заметку…», и я сохраню."
                null -> "Записей пока нет. Скажите «запиши заметку…» или «запиши идею…»."
            },
        )
    } else {
        val head = when (kind) {
            NoteKind.IDEA -> "Последние идеи"
            NoteKind.NOTE -> "Последние заметки"
            null -> "Последние записи"
        }
        list.firstOrNull()?.let { n -> ctx.touchRecord(RecordRef(n.kind.recordType, n.id, n.title)) }
        query("$head (${list.size}):\n" + list.joinToString("\n") { "• ${it.title}" })
    }
}

internal suspend fun ActionExecutor.forgetMemory(
    action: AssistantAction.ForgetMemory,
    ctx: ConversationContext,
): Step = run {
     when (val r = resolver.resolve(action.target, ctx.focus, ctx.recent)) {
    is Resolution.Found -> Step(emptyList(), confirm = PendingConfirmation(
        "Забыть ${RuFormat.quote(r.ref.title)}?", listOf(DestructiveOp(RecordType.MEMORY, r.ref.id, r.ref.title)),
    ))
    is Resolution.Ambiguous -> ambiguous(r.options, "забыть", action)
    Resolution.NotFound -> error("Такого в памяти нет.")
    }
}

internal suspend fun ActionExecutor.showProfile(
    action: AssistantAction.ShowProfile,
    ctx: ConversationContext,
): Step = run {
     query(profileText())
}

internal suspend fun ActionExecutor.queryMemories(
    action: AssistantAction.QueryMemories,
    ctx: ConversationContext,
): Step = run {
    if (action.query.isNullOrBlank()) {
        // Вещи и долги — не «о вас»: про них спрашивают отдельно («где паспорт», «кто мне должен»).
        val items = memories.all().filter { it.category != ai.nova.core.personal.ThingsBook.CATEGORY && it.category != ai.nova.core.personal.DebtBook.CATEGORY }
            // Старые версии писали факты служебным JSON — вслух такое читать нельзя.
            .map { ai.nova.core.shopping.ShoppingFact.readable(it.content) }
            .filter { it.isNotBlank() }
            // Один и тот же факт мог сохраниться несколько раз: читаем его один раз.
            .distinct()
            .take(10)
        // Профиль (имя, город, день рождения) живёт в настройках, а не в памяти: показываем его первым.
        val profile = userFacts().filter { it.isNotBlank() }
        val shown = profile + items
        query(
            if (shown.isEmpty()) "Пока ничего не помню о вас. Скажите, например: «запомни, что я люблю зелёный чай»."
            else "Вот что я о вас знаю:\n" + shown.joinToString("\n") { "• $it" },
        )
    } else {
        val hits = search.search(action.query, setOf(RecordType.MEMORY), limit = 3, minScore = 0.3)
        query(
            when {
                hits.isEmpty() -> "Вы мне об этом не рассказывали. Скажите «запомни, что…», и я запомню."
                hits.size == 1 || hits[0].score - hits[1].score > 0.2 -> "Вы говорили: ${RuFormat.quote(hits[0].doc.title)}."
                else -> "Вот что я помню:\n" + hits.joinToString("\n") { "• ${it.doc.title}" }
            },
        )
    }
}

internal suspend fun ActionExecutor.search(
    action: AssistantAction.Search,
    ctx: ConversationContext,
): Step = run {
    val previous = ctx.lastSearch?.takeIf { action.more }
    val queryText = if (action.more) previous?.query ?: action.query else action.query
    val types = if (action.more) previous?.types else action.types
    val keywords = if (action.more) previous?.keywords.orEmpty() else action.keywords
    val shown = if (action.more) previous?.shown.orEmpty() else emptySet()
    // повторный поиск с другим результатом: исключаем всё, что уже показали; если строгий порог
    // больше ничего не даёт — чуть расширяем его, но всё равно не повторяем старые записи.
    var hits = search.search(queryText, types, keywords, limit = 8, minScore = 0.3, excludeIds = shown)
    if (hits.isEmpty() && action.more) {
        hits = search.search(queryText, types, keywords, limit = 8, minScore = 0.12, excludeIds = shown)
    }
    val allShown = shown + hits.map { it.doc.id }
    ctx.lastSearch = LastSearch(queryText, keywords, types, allShown, time.now())
    if (hits.isEmpty()) {
        query(
            if (action.more) "Больше ничего не нашла по запросу ${RuFormat.quote(queryText)} — показала всё, что было."
            else "Ничего не нашла по запросу ${RuFormat.quote(queryText)}.",
        )
    } else {
        hits.firstOrNull()?.let { ctx.touchRecord(RecordRef(it.doc.type, it.doc.id, it.doc.title)) }
        query(
            (if (action.more) "Нашла ещё " else "Нашла ") +
                ExpenseAnalytics.plural(hits.size, "запись", "записи", "записей") + ":\n" +
                hits.joinToString("\n") { h ->
                    val snippet = h.doc.body.lineSequence().firstOrNull { it.isNotBlank() }?.take(80)?.let { " — $it" } ?: ""
                    "• ${h.doc.type.titleRu}: ${RuFormat.quote(h.doc.title)}$snippet"
                },
        )
    }
}

internal suspend fun ActionExecutor.clarify(
    action: AssistantAction.Clarify,
    ctx: ConversationContext,
): Step = run {
     Step(listOf(Outcome(action.question, Outcome.Kind.QUESTION)))
}

internal suspend fun ActionExecutor.deleteLast(
    action: AssistantAction.DeleteLast,
    ctx: ConversationContext,
): Step = run {
    // «Отмени последнее» после отметки «сделано» — это возврат статуса, а не удаление задачи.
    if (action.type == null && journal.last() is ActionJournal.Toggle) return undoLast(ctx)
    // Последним добавляли в список — убираем это (без подтверждения: пункт списка легко вернуть).
    if (action.type == null && ctx.lastListAdded.isNotEmpty() && shopping != null) {
        val items = shopping.all().filter { it.id in ctx.lastListAdded }
        items.forEach { shopping.delete(it.id) }
        ctx.lastListAdded = emptyList()
        if (items.isNotEmpty()) return changed("Убрала из списка: ${items.joinToString(", ") { it.text.lowercase() }}.")
    }
    val target = lastRecord(action.type, ctx) ?: return query("Не нашла, что удалить.")
    Step(emptyList(), confirm = PendingConfirmation(
        "Удалить ${accusative(target.type)} ${RuFormat.quote(target.title)}?",
        listOf(DestructiveOp(target.type, target.id, target.title, cancelOnly = false)),
    ))
}

internal suspend fun ActionExecutor.addToList(
    action: AssistantAction.AddToList,
    ctx: ConversationContext,
): Step = run {
    val repo = shopping ?: return error("Списки пока недоступны.")
    val listName = listNamed(action.listName)
    val added = repo.add(listName, action.items, action.source)
    if (added.isEmpty()) return error("Не поняла, что добавить в список.")
    ctx.lastListAdded = added.map { it.id }; ctx.lastCreated = null
    ctx.lastWrite = LastWrite(WriteKind.LIST, listName = listName, at = time.now())
    val where = if (listName == ai.nova.core.model.ShoppingItem.DEFAULT_LIST) "в покупки" else "в список ${RuFormat.quote(listName)}"
    // Один-два пункта называем (проверка, что услышала верно), длинный список — только числом:
    // перечитывать вслух девять ингредиентов незачем, они и так в списке.
    val tail = when {
        added.size <= 2 -> ": " + added.joinToString(", ") { it.text.lowercase() }
        else -> " — " + RuFormat.count(added.size, "пункт", "пункта", "пунктов")
    }
    changed("Добавила $where$tail.")
}

internal suspend fun ActionExecutor.queryList(
    action: AssistantAction.QueryList,
    ctx: ConversationContext,
): Step = run {
    val repo = shopping ?: return error("Списки пока недоступны.")
    val listName = listNamed(action.listName)
    val shop = listName == ai.nova.core.model.ShoppingItem.DEFAULT_LIST
    val items = repo.all().filter { it.listName.equals(listName, true) }
    val left = items.filter { !it.done }
    query(
        when {
            items.isEmpty() -> "Список ${RuFormat.quote(listName)} пуст."
            left.isEmpty() -> if (shop) "Всё из списка ${RuFormat.quote(listName)} уже куплено." else "В списке ${RuFormat.quote(listName)} всё отмечено."
            else -> "${if (shop) "Купить" else listName} (${left.size}):\n" +
                left.joinToString("\n") { "• ${it.text}" }
        },
    )
}

internal suspend fun ActionExecutor.queryLists(
    action: AssistantAction.QueryLists,
    ctx: ConversationContext,
): Step = run {
    val repo = shopping ?: return error("Списки пока недоступны.")
    val groups = repo.all().groupBy { it.listName }
    query(
        if (groups.isEmpty()) "Списков пока нет. Скажите, например: «создай список фильмов» или «собери список в отпуск»."
        else "Ваши списки:\n" + groups.entries.joinToString("\n") { (name, items) ->
            val left = items.count { !it.done }
            "• $name — " + if (left == 0) "всё отмечено" else RuFormat.count(left, "пункт", "пункта", "пунктов")
        },
    )
}

internal suspend fun ActionExecutor.checkListItem(
    action: AssistantAction.CheckListItem,
    ctx: ConversationContext,
): Step = run {
    val repo = shopping ?: return error("Списки пока недоступны.")
    val stem = ai.nova.core.nlp.TextAnalysis.stems(action.item).toSet()
    val listName = listNamed(action.listName)
    val items = repo.all().filter { it.listName.equals(listName, true) && it.done != action.done }
    val hit = items.firstOrNull { it.text.equals(action.item, true) }
        ?: items.firstOrNull { i -> ai.nova.core.nlp.TextAnalysis.stems(i.text).any { it in stem } }
        ?: return error("В списке нет ${RuFormat.quote(action.item)}.")
    repo.setDone(hit.id, action.done)
    val left = repo.all().count { it.listName.equals(listName, true) && !it.done }
    val all = if (listName == ai.nova.core.model.ShoppingItem.DEFAULT_LIST) " Всё куплено!" else " Всё отмечено!"
    changed(if (action.done) "Вычеркнула ${RuFormat.quote(hit.text)}." + (if (left == 0) all else " Осталось: $left.") else "Вернула ${RuFormat.quote(hit.text)} в список.")
}

internal suspend fun ActionExecutor.clearList(
    action: AssistantAction.ClearList,
    ctx: ConversationContext,
): Step = run {
    val repo = shopping ?: return error("Списки пока недоступны.")
    val n = repo.clear(listNamed(action.listName), action.onlyDone)
    changed(if (n == 0) "Убирать нечего." else "Убрала из списка ${RuFormat.count(n, "пункт", "пункта", "пунктов")}.")
}

internal suspend fun ActionExecutor.createList(
    action: AssistantAction.CreateList,
    ctx: ConversationContext,
): Step = run {
    val repo = shopping ?: return error("Списки пока недоступны.")
    val name = listNamed(action.name)
    if (action.items.isEmpty()) {
        val q = "Завела список ${RuFormat.quote(name)}. Что в него добавить?"
        ctx.pendingSlot = SlotRequest.ListItems(name, q)
        return Step(listOf(Outcome(q, Outcome.Kind.QUESTION)))
    }
    val added = repo.add(name, action.items)
    ctx.lastListAdded = added.map { it.id }; ctx.lastCreated = null
    changed(
        "Собрала список ${RuFormat.quote(name)} — ${RuFormat.count(added.size, "пункт", "пункта", "пунктов")}: " +
            added.joinToString(", ") { it.text.lowercase() } + ". Что уже собрано, вычёркивайте: «вычеркни паспорт».",
    )
}

internal suspend fun ActionExecutor.createSecretNote(
    action: AssistantAction.CreateSecretNote,
    ctx: ConversationContext,
): Step = run {
    val store = secrets ?: return error("Секретные заметки пока недоступны.")
    store.save(action.title, action.content)
    changed("Сохранила секретную заметку. Она только на этом телефоне и открывается по отпечатку.")
}

    /** Снимок заметки для отмены правки или удаления. */
internal fun ActionExecutor.noteSnapshot(note: ai.nova.core.model.Note): kotlinx.serialization.json.JsonObject =
        jsonOf("kind" to note.kind.name, "title" to note.title, "content" to note.content, "tags" to note.tags)

    /** Содержимое записи перед удалением — чтобы отмена могла её воссоздать. */

    /** Содержимое записи перед удалением — чтобы отмена могла её воссоздать. */
internal suspend fun ActionExecutor.snapshotOf(op: DestructiveOp): kotlinx.serialization.json.JsonObject? = when (op.type) {
        RecordType.NOTE, RecordType.IDEA -> notes.get(op.id)?.let(::noteSnapshot)
        RecordType.TASK -> tasks.get(op.id)?.let {
            jsonOf(
                "title" to it.title, "details" to it.details,
                "dueDate" to it.dueDate?.toString(), "dueTime" to it.dueTime?.toString(),
            )
        }
        RecordType.EXPENSE -> expenses.get(op.id)?.let {
            jsonOf(
                "amountMinor" to it.amountMinor, "currency" to it.currency, "category" to it.category,
                "description" to it.description, "occurredOn" to it.occurredOn.toString(),
            )
        }
        RecordType.REMINDER -> reminders.get(op.id)?.let {
            jsonOf(
                "text" to it.text, "triggerAt" to it.triggerAt.toString(),
                "timeZone" to it.timeZone, "recurrence" to it.recurrence?.encode(),
            )
        }
        RecordType.MEMORY -> memories.get(op.id)?.let {
            jsonOf("content" to it.content, "category" to it.category)
        }
    }

internal fun ActionExecutor.rememberDeletion(op: DestructiveOp, snapshot: kotlinx.serialization.json.JsonObject?) {
        val data = snapshot ?: return
        // Запись удалена: её прежнее «создано» отменять уже бессмысленно.
        journal.forget(op.id)
        val entry: ActionJournal.Entry = if (op.cancelOnly && op.type == RecordType.REMINDER) {
            ActionJournal.Cancelled(op.type, op.id, op.title)
        } else {
            ActionJournal.Deleted(op.type, op.id, op.title, data)
        }
        journal.record(entry)
    }

    /** Восстанавливает удалённую запись из снимка. Новый id: важнее вернуть содержимое, чем прежний идентификатор. */

    /** Восстанавливает удалённую запись из снимка. Новый id: важнее вернуть содержимое, чем прежний идентификатор. */
internal suspend fun ActionExecutor.restore(entry: ActionJournal.Deleted): RecordRef? {
        val d = entry.data
        return when (entry.type) {
            RecordType.NOTE, RecordType.IDEA -> {
                val kind = runCatching { NoteKind.valueOf(d.str("kind").orEmpty()) }.getOrDefault(NoteKind.NOTE)
                val note = notes.create(kind, d.str("title").orEmpty(), d.str("content").orEmpty(), d.strList("tags"))
                RecordRef(RecordType.NOTE, note.id, note.title)
            }
            RecordType.TASK -> {
                val task = tasks.create(
                    d.str("title").orEmpty(), d.str("details").orEmpty(),
                    d.str("dueDate")?.let { runCatching { java.time.LocalDate.parse(it) }.getOrNull() },
                    d.str("dueTime")?.let { runCatching { java.time.LocalTime.parse(it) }.getOrNull() },
                )
                TaskReminders.schedule(task, reminders, scheduler, time.zone(), time.now())
                RecordRef(RecordType.TASK, task.id, task.title)
            }
            RecordType.EXPENSE -> {
                val expense = expenses.create(
                    d.long("amountMinor") ?: 0L, d.str("currency") ?: "RUB", d.str("category").orEmpty(),
                    d.str("description").orEmpty(),
                    d.str("occurredOn")?.let { runCatching { java.time.LocalDate.parse(it) }.getOrNull() } ?: time.today(),
                )
                RecordRef(RecordType.EXPENSE, expense.id, expense.description.ifBlank { expense.category })
            }
            RecordType.REMINDER -> {
                val at = d.instant("triggerAt") ?: return null
                val reminder = reminders.create(
                    d.str("text").orEmpty(), at,
                    d.str("recurrence")?.let { Recurrence.decode(it) },
                    d.str("timeZone") ?: time.zone().id,
                )
                scheduler.schedule(reminder)
                RecordRef(RecordType.REMINDER, reminder.id, reminder.text)
            }
            RecordType.MEMORY -> {
                val memory = memories.create(d.str("content").orEmpty(), d.str("category") ?: "Общее")
                RecordRef(RecordType.MEMORY, memory.id, memory.content)
            }
        }
    }

    /** «Отмени», «верни как было»: откат последнего изменения Новы. */

    /** «Отмени», «верни как было»: откат последнего изменения Новы. */
internal suspend fun ActionExecutor.undoLast(ctx: ConversationContext): Step {
        val entry = journal.pop() ?: return query("Пока нечего возвращать: я ничего не меняла.")
        val title = RuFormat.quote(entry.title)
        when (entry) {
            is ActionJournal.Edited -> {
                val restored = notes.get(entry.id) ?: return query("Запись уже удалена: вернуть прежний текст некуда.")
                val d = entry.data
                val back = notes.update(
                    restored.copy(
                        title = d.str("title") ?: restored.title,
                        content = d.str("content") ?: restored.content,
                        tags = d.strList("tags").ifEmpty { restored.tags },
                    ),
                )
                ctx.lastCreated = null
                return changed("Вернула как было: ${accusative(entry.type)} $title.", RecordRef(entry.type, back.id, back.title))
            }
            is ActionJournal.Deleted -> {
                val ref = restore(entry) ?: return query("Не смогла восстановить $title: в копии не хватило данных.")
                ctx.lastCreated = ref
                return changed("Вернула: ${accusative(ref.type)} $title.", ref)
            }
            is ActionJournal.Cancelled -> {
                val reminder = reminders.get(entry.id)
                    ?: return query("Напоминание уже удалено: вернуть его нельзя.")
                val back = reminders.update(reminder.copy(active = true))
                if (back.recurrence != null || back.triggerAt.isAfter(time.now())) {
                    scheduler.schedule(back)
                }
                ctx.lastCreated = RecordRef(RecordType.REMINDER, back.id, back.text)
                return changed("Вернула: напоминание $title снова действует.", RecordRef(RecordType.REMINDER, back.id, back.text))
            }
            else -> Unit
        }
        if (entry is ActionJournal.Toggle) {
            if (entry.type != RecordType.TASK) return query("Это изменение вернуть нельзя.")
            val task = tasks.setDone(entry.id, !entry.done)
                ?: return query("Задача уже не та: возможно, её изменили вручную.")
            if (!entry.done) TaskReminders.schedule(task, reminders, scheduler, time.zone(), time.now())
            ctx.lastCreated = null
            return changed(
                if (entry.done) "Вернула как было: задача $title снова в работе." else "Вернула как было: задача $title снова выполнена.",
                RecordRef(RecordType.TASK, task.id, task.title),
            )
        }
        val removed = when (entry.type) {
            RecordType.NOTE, RecordType.IDEA -> notes.delete(entry.id)
            RecordType.EXPENSE -> expenses.delete(entry.id)
            RecordType.TASK -> {
                tasks.get(entry.id)?.let { TaskReminders.cancel(it.title, reminders, scheduler) }
                tasks.delete(entry.id)
            }
            RecordType.REMINDER -> {
                scheduler.cancel(entry.id)
                onReminderCancelled(entry.id)
                reminders.delete(entry.id)
            }
            RecordType.MEMORY -> memories.delete(entry.id)
        }
        if (!removed) return query("Не нашла, что вернуть: запись уже удалена.")
        ctx.lastCreated = null
        ctx.lastListAdded = emptyList()
        return changed("Отменила: $title.")
    }

    /** «Мой профиль»: имя, город, места, что помню, сколько всего и траты за месяц — одной карточкой. */

    /** «Мой профиль»: имя, город, места, что помню, сколько всего и траты за месяц — одной карточкой. */
internal suspend fun ActionExecutor.profileText(): String {
        val lines = ArrayList<String>()
        userFacts().forEach { if (it.isNotBlank()) lines += "• $it" }
        val facts = memories.all().map { ai.nova.core.shopping.ShoppingFact.readable(it.content) }.filter { it.isNotBlank() }
        if (facts.isNotEmpty()) {
            val categories = memories.all().map { it.category }.filter { it.isNotBlank() }.distinct().take(4)
            lines += "• Помню ${RuFormat.count(facts.size, "факт", "факта", "фактов")}" +
                (if (categories.isEmpty()) "" else " (${categories.joinToString(", ")})")
        }
        val open = tasks.all().count { !it.done }
        val parts = ArrayList<String>()
        if (notes.all().isNotEmpty()) parts += RuFormat.count(notes.all().size, "заметка", "заметки", "заметок")
        if (open > 0) parts += RuFormat.count(open, "задача", "задачи", "задач") + " в работе"
        if (reminders.active().isNotEmpty()) parts += RuFormat.count(reminders.active().size, "напоминание", "напоминания", "напоминаний")
        val routineCount = runCatching { routines?.all()?.size ?: 0 }.getOrDefault(0)
        if (routineCount > 0) parts += RuFormat.count(routineCount, "сценарий", "сценария", "сценариев")
        if (parts.isNotEmpty()) lines += "• Всего: " + parts.joinToString(", ")
        val today = time.today()
        val month = expenses.between(today.withDayOfMonth(1), today)
        if (month.isNotEmpty()) {
            lines += "• Трат в этом месяце: " + ai.nova.core.nlp.Money.format(month.sumOf { it.amountMinor }, month.first().currency)
        }
        if (lines.isEmpty()) return "Пока ничего о вас не знаю. Скажите «называй меня …», «я живу в …» или «запомни, что…»."
        return "Вот что я о вас знаю:\n" + lines.joinToString("\n")
    }

internal suspend fun ActionExecutor.appendNote(action: AssistantAction.AppendNote, ctx: ConversationContext): Step {
        var target = action.target
        var content = action.content
        if (action.splitQueryFromContent) {
            val (q, c) = splitQueryAndContent(action.content, target.types)
            target = target.copy(query = q)
            content = c
        }
        return when (val r = resolver.resolve(target, ctx.focus, ctx.recent)) {
            is Resolution.Found -> {
                notes.get(r.ref.id)?.let { journal.record(ActionJournal.Edited(RecordType.NOTE, it.id, it.title, noteSnapshot(it))) }
                val note = notes.append(r.ref.id, ai.nova.core.nlp.DictationText.polishRaw(content)) ?: return error("Запись не найдена.")
                ctx.lastWrite = LastWrite(if (r.ref.type == RecordType.IDEA) WriteKind.IDEA else WriteKind.NOTE, at = time.now())
                changed("Добавила в ${RuFormat.quote(note.title)}: $content", r.ref.copy(title = note.title))
            }
            is Resolution.Ambiguous -> ambiguous(r.options, "дополнить", action.copy(target = target, content = content, splitQueryFromContent = false))
            Resolution.NotFound -> {
                val title = action.titleIfNew ?: target.query?.replaceFirstChar { it.uppercase() } ?: content.take(60)
                val kind = if (target.types == setOf(RecordType.IDEA)) NoteKind.IDEA else action.kindIfNew
                val note = notes.create(kind, title, SqlBullet.item(content))
                changed("Не нашла подходящую запись — создала новую ${RuFormat.quote(note.title)} и добавила туда: $content", RecordRef(kind.recordType, note.id, note.title))
            }
        }
    }

    /**
     * Офлайн-режим: «добавь к идее холодильника сканирование штрихкодов» — какая часть фразы описывает запись,
     * а какая — новый текст? Перебираем точки разбиения и берём ту, где начало лучше всего совпадает с записью.
     */

    /**
     * Офлайн-режим: «добавь к идее холодильника сканирование штрихкодов» — какая часть фразы описывает запись,
     * а какая — новый текст? Перебираем точки разбиения и берём ту, где начало лучше всего совпадает с записью.
     */
internal suspend fun ActionExecutor.splitQueryAndContent(text: String, types: Set<RecordType>): Pair<String?, String> {
        val words = text.trim().split(Regex("\\s+"))
        if (words.size < 2) return null to text
        val docs = search.documents(types)
        if (docs.isEmpty()) return null to text
        var bestK = 0
        var bestScore = 0.0
        for (k in 1 until words.size) {
            val q = words.take(k).joinToString(" ")
            if (TextAnalysis.stems(q).isEmpty()) continue
            val score = docs.maxOf { search.lexicalScore(q, emptyList(), it) }
            if (score > bestScore + 0.01) { bestScore = score; bestK = k }
        }
        if (bestK == 0 || bestScore < TargetResolver.MIN_SCORE) return null to text
        return words.take(bestK).joinToString(" ") to words.drop(bestK).joinToString(" ")
    }

    /** Последняя заметка (или идея) для «отправь последнюю заметку…». */

    /** Последняя заметка (или идея) для «отправь последнюю заметку…». */
internal suspend fun ActionExecutor.lastNote(pick: NotePick, ctx: ConversationContext): RecordRef? {
        val types = when (pick) {
            NotePick.NOTE -> setOf(RecordType.NOTE)
            NotePick.IDEA -> setOf(RecordType.IDEA)
            NotePick.ANY -> setOf(RecordType.NOTE, RecordType.IDEA)
        }
        ctx.lastCreated?.takeIf { it.type in types && exists(it) }?.let { return it }
        val kind = when (pick) {
            NotePick.NOTE -> NoteKind.NOTE
            NotePick.IDEA -> NoteKind.IDEA
            NotePick.ANY -> null
        }
        val note = (if (kind == null) notes.all() else notes.all(kind)).maxByOrNull { it.createdAt } ?: return null
        return RecordRef(note.kind.recordType, note.id, note.title)
    }

internal suspend fun ActionExecutor.lastRecord(type: RecordType?, ctx: ConversationContext): RecordRef? {
        if (type == null) return ctx.lastCreated?.let { ref -> ref.takeIf { exists(it) } }
        ctx.lastCreated?.takeIf { it.type == type && exists(it) }?.let { return it }
        return when (type) {
            RecordType.EXPENSE -> expenses.all().maxByOrNull { it.createdAt }?.let { RecordRef(type, it.id, "${Money.format(it.amountMinor, it.currency)} — ${it.category}") }
            RecordType.TASK -> tasks.all().maxByOrNull { it.createdAt }?.let { RecordRef(type, it.id, it.title) }
            RecordType.NOTE, RecordType.IDEA -> notes.all(if (type == RecordType.IDEA) NoteKind.IDEA else NoteKind.NOTE).maxByOrNull { it.createdAt }?.let { RecordRef(type, it.id, it.title) }
            RecordType.REMINDER -> reminders.all().filter { it.active }.userVisibleReminders().maxByOrNull { it.createdAt }?.let { RecordRef(type, it.id, it.text) }
            RecordType.MEMORY -> memories.all().maxByOrNull { it.createdAt }?.let { RecordRef(type, it.id, it.content) }
        }
    }

internal suspend fun ActionExecutor.exists(ref: RecordRef): Boolean = when (ref.type) {
        RecordType.EXPENSE -> expenses.get(ref.id) != null
        RecordType.TASK -> tasks.get(ref.id) != null
        RecordType.NOTE, RecordType.IDEA -> notes.get(ref.id) != null
        RecordType.REMINDER -> reminders.get(ref.id) != null
        RecordType.MEMORY -> memories.get(ref.id) != null
    }

    /** Сводка дня: задачи (и просроченные — для сегодня), напоминания, расходы. */

    /** Список с похожим названием уже есть («Фильмы» и «фильмов») — пишем в него, а не заводим второй. */
internal suspend fun ActionExecutor.listNamed(name: String): String {
        val existing = shopping?.all()?.map { it.listName }?.distinct().orEmpty()
        return existing.firstOrNull { it.equals(name, true) } ?: existing.firstOrNull { ai.nova.core.personal.sameName(it, name) } ?: name
    }
