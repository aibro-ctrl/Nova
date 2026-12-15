package ai.nova.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import java.time.DayOfWeek
import java.time.LocalTime
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ai.nova.app.AppContainer
import ai.nova.app.ui.components.Group
import ai.nova.app.ui.components.GroupDivider
import ai.nova.app.ui.components.Hint
import ai.nova.app.ui.components.NovaField
import ai.nova.app.ui.components.NovaScreen
import ai.nova.app.ui.components.RowItem
import ai.nova.app.ui.components.SectionLabel
import ai.nova.app.ui.components.SwitchItem
import kotlinx.coroutines.launch
import ai.nova.app.ui.components.captionStyle

/**
 * «Сценарии»: фраза, за которой идёт несколько команд, и всё про то, как Нова разговаривает —
 * диалоговый режим, сводки, быстрый ввод. Раньше это лежало в «Голосе и речи», хотя к голосу
 * не относится: человек искал сценарии в «Ещё» и не находил.
 */
@Composable
internal fun RoutinesPage(c: AppContainer, onBack: () -> Unit) {
    val s by c.settings.settings.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    NovaScreen(title = "Сценарии", onBack = onBack) {
        item(key = "routines") {
            Hint(
                "Сценарий — одна фраза, за которой идёт несколько команд. Скажите «спокойной ночи» — " +
                    "Нова поставит будильник и включит «не беспокоить». С временем запуска сценарий работает " +
                    "как сводка: в выбранный час Нова сама выполнит всё отмеченное и расскажет голосом.",
                Modifier.padding(bottom = 4.dp),
            )
            RoutinesSection(c)
        }
        item(key = "review") {
            SectionLabel("Итоги недели")
            Hint(
                "Что рассказывать в итогах — по просьбе «итоги недели» и в вечерней сводке. " +
                    "Снимайте галочки с того, что слушать не нужно: короткое пожелание остаётся всегда.",
                Modifier.padding(bottom = 4.dp),
            )
            val picked = ai.nova.core.review.ReviewSection.parse(s.reviewSections)
            Group {
                ai.nova.core.review.ReviewSection.entries.forEachIndexed { i, section ->
                    if (i > 0) GroupDivider()
                    SwitchItem(
                        section.title,
                        section.hint,
                        section in picked,
                    ) { on ->
                        val next = if (on) picked + section else picked - section
                        // Пустой набор читался бы как «всё»: последний раздел выключить нельзя.
                        if (next.isNotEmpty()) scope.launch { c.settings.setReviewSections(ai.nova.core.review.ReviewSection.encode(next)) }
                    }
                }
            }
        }
        item(key = "dialog") {
            SectionLabel("Разговор")
            Group {
                SwitchItem(
                    "Диалоговый режим",
                    "После ответа продолжаю слушать без повторного имени, пока вы не скажете «хватит» или не замолчите",
                    s.dialogModeEnabled,
                ) { v -> scope.launch { c.settings.setDialogMode(v) } }
                GroupDivider()
                // Время сводок раньше было жёстким: человек может вставать и ложиться в разное время.
                var morningAt by remember { mutableStateOf(ai.nova.app.reminders.BriefTimes.morning(context)) }
                var eveningAt by remember { mutableStateOf(ai.nova.app.reminders.BriefTimes.evening(context)) }
                var weeklyAt by remember { mutableStateOf(ai.nova.app.reminders.BriefTimes.weekly(context)) }
                var editing by remember { mutableStateOf<Brief?>(null) }
                SwitchItem(
                    "Утренняя сводка",
                    "В ${ai.nova.app.reminders.BriefTimes.label(morningAt)} — погода, задачи и напоминания на день",
                    s.morningBrief,
                ) { v ->
                    scope.launch { c.settings.setMorningBrief(v); ai.nova.app.reminders.MorningBrief.schedule(context, v, replace = true) }
                }
                if (s.morningBrief) {
                    GroupDivider(inset = 66.dp)
                    RowItem(
                        title = "Время утренней сводки", subtitle = ai.nova.app.reminders.BriefTimes.label(morningAt),
                        trailing = { TextButton(onClick = { editing = Brief.MORNING }) { Text("Изменить") } },
                    )
                }
                GroupDivider()
                SwitchItem(
                    "Вечерняя сводка",
                    "В ${ai.nova.app.reminders.BriefTimes.label(eveningAt)} — итоги дня: настроение, задачи, траты, вода и привычки",
                    s.eveningBrief,
                ) { v ->
                    scope.launch { c.settings.setEveningBrief(v); ai.nova.app.reminders.EveningBrief.schedule(context, v, replace = true) }
                }
                if (s.eveningBrief) {
                    GroupDivider(inset = 66.dp)
                    RowItem(
                        title = "Время вечерней сводки", subtitle = ai.nova.app.reminders.BriefTimes.label(eveningAt),
                        trailing = { TextButton(onClick = { editing = Brief.EVENING }) { Text("Изменить") } },
                    )
                }
                GroupDivider()
                SwitchItem(
                    "Итоги недели",
                    "По воскресеньям в ${ai.nova.app.reminders.BriefTimes.label(weeklyAt)} — траты, задачи, настроение и привычки за неделю",
                    s.weeklyReview,
                ) { v ->
                    scope.launch { c.settings.setWeeklyReview(v); ai.nova.app.reminders.WeeklyReview.schedule(context, v, replace = true) }
                }
                if (s.weeklyReview) {
                    GroupDivider(inset = 66.dp)
                    RowItem(
                        title = "Время итогов недели", subtitle = ai.nova.app.reminders.BriefTimes.label(weeklyAt),
                        trailing = { TextButton(onClick = { editing = Brief.WEEKLY }) { Text("Изменить") } },
                    )
                }
                if (s.morningBrief || s.eveningBrief) {
                    GroupDivider()
                    // Выключенный блок не озвучивается — ни в утренней сводке, ни в итогах дня.
                    ai.nova.core.health.BriefBlocks.ALL.forEachIndexed { i, block ->
                        if (i > 0) GroupDivider(inset = 66.dp)
                        SwitchItem(
                            ai.nova.core.health.BriefBlocks.label(block),
                            when (block) {
                                ai.nova.core.health.BriefBlocks.WEATHER -> "Погода на день в утренней сводке"
                                ai.nova.core.health.BriefBlocks.TASKS -> "Задачи на сегодня и просроченные"
                                ai.nova.core.health.BriefBlocks.REMINDERS -> "Напоминания дня с временем"
                                ai.nova.core.health.BriefBlocks.HEALTH -> "Настроение, вода и привычки в итогах дня"
                                ai.nova.core.health.BriefBlocks.SPEND -> "Траты за день в итогах"
                                else -> "Идеи, записанные за день"
                            },
                            ai.nova.core.health.BriefBlocks.on(s.briefBlocks, block),
                        ) { v ->
                            val next = if (v) s.briefBlocks + block else s.briefBlocks - block
                            scope.launch { c.settings.setBriefBlocks(next) }
                        }
                    }
                }
                editing?.let { which ->
                    val initial = when (which) { Brief.MORNING -> morningAt; Brief.EVENING -> eveningAt; Brief.WEEKLY -> weeklyAt }
                    BriefTimeDialog(initial, onDismiss = { editing = null }) { picked ->
                        editing = null
                        when (which) {
                            Brief.MORNING -> {
                                morningAt = picked; ai.nova.app.reminders.BriefTimes.setMorning(context, picked)
                                ai.nova.app.reminders.MorningBrief.schedule(context, s.morningBrief, replace = true)
                            }
                            Brief.EVENING -> {
                                eveningAt = picked; ai.nova.app.reminders.BriefTimes.setEvening(context, picked)
                                ai.nova.app.reminders.EveningBrief.schedule(context, s.eveningBrief, replace = true)
                            }
                            Brief.WEEKLY -> {
                                weeklyAt = picked; ai.nova.app.reminders.BriefTimes.setWeekly(context, picked)
                                ai.nova.app.reminders.WeeklyReview.schedule(context, s.weeklyReview, replace = true)
                            }
                        }
                    }
                }
                GroupDivider()
                SwitchItem(
                    "Быстрый ввод из шторки",
                    "Постоянное уведомление с полем: напишите «кофе 250» или «купить хлеб» — запишу, не открывая приложение",
                    s.quickInput,
                ) { v ->
                    scope.launch { c.settings.setQuickInput(v); ai.nova.app.quick.QuickInput.sync(context, v) }
                }
            }
        }
    }
}

/** Сценарии: фраза → набор функций Новы (галочки в конструкторе) плюс свои команды. */
@Composable
internal fun RoutinesSection(c: AppContainer) {
    val scope = rememberCoroutineScope()
    val routines by remember { c.store.routines.observe() }.collectAsStateWithLifecycle(emptyList())
    // Расписание живёт в напоминании «Сценарий: …» — по нему и видно, запускается ли сценарий сам.
    val reminders by remember { c.store.reminders.observe() }.collectAsStateWithLifecycle(emptyList())
    val schedules = reminders.filter { it.active && it.text.startsWith(ai.nova.core.model.Routine.SCHEDULE_PREFIX) }
        .associate { r ->
            ai.nova.core.model.Routine.normalize(r.text.removePrefix(ai.nova.core.model.Routine.SCHEDULE_PREFIX)) to
                RoutineSchedule.from(r)
        }
    var editing by remember { mutableStateOf<ai.nova.core.model.Routine?>(null) }
    var creating by remember { mutableStateOf(false) }
    if (creating) RoutineEditorDialog(c, null) { creating = false }
    editing?.let { r -> RoutineEditorDialog(c, r) { editing = null } }
    SectionLabel("Мои сценарии")
    Group {
        if (routines.isEmpty()) {
            Hint("Соберите сценарий из галочек: погода, дела, напоминания — что хотите слышать. Или скажите голосом: «когда я говорю „спокойной ночи“ — поставь будильник на 7».")
        }
        routines.forEachIndexed { i, r ->
            if (i > 0) GroupDivider()
            val schedule = schedules[ai.nova.core.model.Routine.normalize(r.trigger)]
            RowItem(
                title = "«${r.trigger}»",
                subtitle = (if (schedule != null) "${schedule.label()} · " else "") +
                    r.commands.joinToString(" · "),
                maxSubtitleLines = 3,
                chevron = true, onClick = { editing = r },
                trailing = {
                    IconButton(onClick = { scope.launch { deleteRoutine(c, r) } }) {
                        Icon(Icons.Rounded.Close, contentDescription = "Удалить сценарий", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                },
            )
        }
        if (routines.isNotEmpty()) {
            GroupDivider()
            RowItem(title = "＋ Свой сценарий", subtitle = "Выбрать галочками, что рассказывать", onClick = { creating = true })
        }
    }
    if (routines.isEmpty()) {
        Row(Modifier.padding(horizontal = 8.dp)) {
            TextButton(onClick = { creating = true }) { Text("＋ Свой сценарий") }
        }
    }
    val context = LocalContext.current
    Row(Modifier.padding(horizontal = 8.dp)) {
        TextButton(onClick = {
            scope.launch {
                val r = ai.nova.app.device.BirthdayImport.run(context, c)
                val parts = listOfNotNull(
                    r.fromContacts.takeIf { it > 0 }?.let { "$it из контактов" },
                    r.fromCalendar.takeIf { it > 0 }?.let { "$it из календаря" },
                )
                val msg = when {
                    r.permissionDenied -> "Нужен доступ к контактам или календарю, чтобы найти дни рождения"
                    r.imported == 0 && r.calendarSkipped -> "Новых дней рождения не нашлось. В календарь доступа нет — разрешите его, чтобы искать и там."
                    r.imported == 0 -> "Новых дней рождения не нашлось"
                    else -> "Добавила ${ai.nova.core.assistant.RuFormat.count(r.imported, "день рождения", "дня рождения", "дней рождения")} (${parts.joinToString(", ")}) — напомню накануне и в сам день"
                }
                android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_LONG).show()
            }
        }) { Text("Дни рождения из контактов и календаря") }
    }
    val missing = ROUTINE_TEMPLATES.filter { t -> routines.none { ai.nova.core.model.Routine.normalize(it.trigger) == ai.nova.core.model.Routine.normalize(t.first) } }
    if (missing.isNotEmpty()) {
        SectionLabel("Готовые")
        Row(Modifier.padding(horizontal = 8.dp).horizontalScroll(rememberScrollState())) {
            missing.forEach { (trigger, commands) ->
                TextButton(onClick = { scope.launch { c.store.routines.save(trigger, commands) } }) { Text("+ $trigger") }
            }
        }
    }
}

private val ROUTINE_TEMPLATES = listOf(
    "Доброе утро" to listOf("что у меня на сегодня", "какая погода"),
    "Спокойной ночи" to listOf("поставь будильник на 7:00", "включи не беспокоить"),
    "Я за рулём" to listOf("включи не беспокоить", "включи музыку"),
    "Я дома" to listOf("выключи не беспокоить", "что у меня на сегодня"),
)

/**
 * Конструктор сценария: фраза-триггер, галочки функций Новы и свои команды.
 *
 * Одна галочка — одна обычная фраза, поэтому сценарий можно собрать мышкой, а потом проверить голосом,
 * и наоборот: сценарий, созданный голосом, открывается здесь с уже отмеченными галочками.
 */
@Composable
internal fun RoutineEditorDialog(c: AppContainer, editing: ai.nova.core.model.Routine?, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val original = editing?.commands.orEmpty()
    var trigger by remember { mutableStateOf(editing?.trigger.orEmpty()) }
    var selected by remember { mutableStateOf(ai.nova.core.assistant.RoutineBlocks.selectedIds(original)) }
    val extras = remember {
        mutableStateListOf<String>().apply { addAll(ai.nova.core.assistant.RoutineBlocks.extras(original)) }
    }
    var newExtra by remember { mutableStateOf("") }
    var scheduled by remember { mutableStateOf(false) }
    var at by remember { mutableStateOf(LocalTime.of(8, 0)) }
    var days by remember { mutableStateOf(RoutineSchedule.ALL) }
    // Расписание хранится напоминанием, поэтому читаем его из базы, а не из сценария.
    androidx.compose.runtime.LaunchedEffect(editing?.trigger) {
        val existing = routineSchedule(c, editing?.trigger)
        if (existing != null) { scheduled = true; at = existing.time; days = existing.days }
    }
    val commands = ai.nova.core.assistant.RoutineBlocks.compose(original, selected, extras)
    val chosen = RoutineSchedule(at, days)
    val canSave = trigger.isNotBlank() && commands.isNotEmpty() && (!scheduled || days.isNotEmpty())

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = androidx.compose.foundation.shape.RoundedCornerShape(24.dp),
        title = { Text(if (editing == null) "Новый сценарий" else "Сценарий") },
        text = {
            Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
                NovaField(trigger, { trigger = it.take(60) }, "Когда сказать")
                Text(
                    "Скажите эту фразу — Нова выполнит всё отмеченное ниже. А в выбранное время сделает это сама, как сводку.",
                    style = captionStyle(),
                    modifier = Modifier.padding(top = 6.dp, bottom = 10.dp),
                )
                ai.nova.core.assistant.RoutineBlocks.ALL.forEach { b ->
                    val on = b.id in selected
                    RowItem(
                        title = b.title, subtitle = b.hint,
                        onClick = { selected = if (on) selected - b.id else selected + b.id },
                        trailing = { Checkbox(checked = on, onCheckedChange = { selected = if (on) selected - b.id else selected + b.id }) },
                    )
                }
                if (extras.isNotEmpty()) {
                    Text(
                        "Свои команды", style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.padding(top = 12.dp, bottom = 4.dp),
                    )
                    extras.forEach { cmd ->
                        RowItem(
                            title = cmd,
                            trailing = {
                                IconButton(onClick = { extras.remove(cmd) }) {
                                    Icon(Icons.Rounded.Close, contentDescription = "Убрать команду", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            },
                        )
                    }
                }
                NovaField(newExtra, { newExtra = it.take(120) }, "Своя команда", modifier = Modifier.padding(top = 12.dp))
                GroupDivider()
                SwitchItem(
                    "Запускать по расписанию",
                    if (scheduled) "${chosen.label()} — сама, голосом, как сводка" else "Пока только по фразе",
                    scheduled,
                ) { scheduled = it }
                if (scheduled) {
                    var picking by remember { mutableStateOf(false) }
                    RowItem(
                        title = "Время запуска",
                        subtitle = ai.nova.app.reminders.BriefTimes.label(at),
                        trailing = { TextButton(onClick = { picking = true }) { Text("Изменить") } },
                    )
                    if (picking) {
                        BriefTimeDialog(
                            initial = at,
                            title = "Когда запускать сценарий",
                            hint = "В это время Нова сама выполнит все команды сценария и расскажет их голосом.",
                            onDismiss = { picking = false },
                        ) { picked -> at = picked; picking = false }
                    }
                    RoutineDayPicker(days) { days = it }
                    if (days.isEmpty()) {
                        Text(
                            "Выберите хотя бы один день недели.",
                            style = captionStyle(),
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        )
                    }
                    Text(
                        "Повторяю: ${chosen.label()}. Результат прозвучит целиком и останется в истории общения — " +
                            "в списке напоминаний сценария не будет.",
                        style = captionStyle(),
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
                TextButton(
                    enabled = newExtra.isNotBlank(),
                    onClick = { extras.add(newExtra.trim()); newExtra = "" },
                ) { Text("Добавить команду") }
                Text(
                    if (commands.isEmpty()) "Пока ничего не отмечено — сценарий пустой." else "Прозвучит: " + commands.joinToString(" · "),
                    style = captionStyle(),
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = canSave,
                onClick = {
                    scope.launch {
                        val saved = c.store.routines.save(trigger.trim(), commands)
                        val old = editing
                        // Фраза изменилась — старый сценарий заменяется новым, а его напоминание начинает звать новый.
                        if (old != null && ai.nova.core.model.Routine.normalize(old.trigger) != ai.nova.core.model.Routine.normalize(saved.trigger)) {
                            c.store.routines.delete(old.id)
                            retargetScheduledReminder(c, old.trigger, saved.trigger)
                        }
                        setRoutineSchedule(c, saved.trigger, if (scheduled) chosen else null)
                        onDismiss()
                    }
                },
            ) { Text("Сохранить") }
        },
        dismissButton = {
            Row {
                val saved = editing
                if (saved != null) {
                    TextButton(onClick = {
                        scope.launch {
                            ai.nova.app.reminders.ScenarioRun.now(context, c, saved.trigger)
                            onDismiss()
                        }
                    }) { Text("Выполнить сейчас") }
                }
                TextButton(onClick = onDismiss) { Text("Отмена") }
            }
        },
    )
}

/**
 * Расписание сценария: время и дни недели. Пустой набор дней в UI не сохраняется;
 * все семь дней — это привычное «каждый день», остальные — еженедельное правило.
 */
internal data class RoutineSchedule(val time: LocalTime, val days: Set<DayOfWeek>) {
    /** Правило для напоминания: DAILY, если выбраны все дни, иначе WEEKLY с днями. */
    val rule: ai.nova.core.model.Recurrence
        get() = if (days.size == 7) {
            ai.nova.core.model.Recurrence(ai.nova.core.model.Recurrence.Frequency.DAILY, time = time)
        } else {
            ai.nova.core.model.Recurrence(
                ai.nova.core.model.Recurrence.Frequency.WEEKLY,
                daysOfWeek = days,
                time = time,
            )
        }

    /** «каждый день в 08:00», «по будням в 06:00», «Пн, Ср, Пт в 07:30». */
    fun label(): String {
        val t = "%02d:%02d".format(time.hour, time.minute)
        if (days.isEmpty()) return "дни не выбраны"
        val daysText = when (days) {
            ALL -> "каждый день"
            WEEKDAYS -> "по будням"
            WEEKEND -> "по выходным"
            else -> days.sorted().joinToString(", ") { short(it) }
        }
        return "$daysText в $t"
    }

    companion object {
        val ALL: Set<DayOfWeek> = DayOfWeek.entries.toSet()
        val WEEKDAYS: Set<DayOfWeek> = setOf(
            DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY,
        )
        val WEEKEND: Set<DayOfWeek> = setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)

        private val SHORT = mapOf(
            DayOfWeek.MONDAY to "Пн", DayOfWeek.TUESDAY to "Вт", DayOfWeek.WEDNESDAY to "Ср",
            DayOfWeek.THURSDAY to "Чт", DayOfWeek.FRIDAY to "Пт", DayOfWeek.SATURDAY to "Сб", DayOfWeek.SUNDAY to "Вс",
        )

        fun short(day: DayOfWeek): String = SHORT.getValue(day)

        /** Читает сохранённое напоминание, включая старые ежедневные расписания. */
        fun from(reminder: ai.nova.core.model.Reminder): RoutineSchedule {
            val zone = runCatching { java.time.ZoneId.of(reminder.timeZone) }.getOrDefault(java.time.ZoneId.systemDefault())
            val at = reminder.triggerAt.atZone(zone)
            val rule = reminder.recurrence
            val time = rule?.time ?: at.toLocalTime()
            val days = when (rule?.frequency) {
                ai.nova.core.model.Recurrence.Frequency.WEEKLY ->
                    rule.daysOfWeek.ifEmpty { setOf(at.dayOfWeek) }
                else -> ALL
            }
            return RoutineSchedule(time, days)
        }
    }
}

/** Семь переключателей дней недели и быстрые наборы «Будни / Выходные / Все». */
@Composable
private fun RoutineDayPicker(days: Set<DayOfWeek>, onChange: (Set<DayOfWeek>) -> Unit) {
    Text(
        "Дни недели", style = MaterialTheme.typography.titleSmall,
        modifier = Modifier.padding(start = 8.dp, end = 8.dp, top = 8.dp, bottom = 4.dp),
    )
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        DayOfWeek.entries.forEach { day ->
            val on = day in days
            Box(
                Modifier.weight(1f).aspectRatio(1f).clip(CircleShape)
                    .background(if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHigh)
                    .border(1.dp, if (on) Color.Transparent else MaterialTheme.colorScheme.outlineVariant, CircleShape)
                    .clickable { onChange(if (on) days - day else days + day) },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    RoutineSchedule.short(day),
                    style = MaterialTheme.typography.labelMedium,
                    color = if (on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                )
            }
        }
    }
    Row(Modifier.padding(horizontal = 4.dp)) {
        TextButton(onClick = { onChange(RoutineSchedule.WEEKDAYS) }) { Text("Будни") }
        TextButton(onClick = { onChange(RoutineSchedule.WEEKEND) }) { Text("Выходные") }
        TextButton(onClick = { onChange(RoutineSchedule.ALL) }) { Text("Все") }
    }
}

/** Когда сценарий запускается сам, или null — только по фразе. */
private suspend fun routineSchedule(c: AppContainer, trigger: String?): RoutineSchedule? {
    if (trigger.isNullOrBlank()) return null
    val reminder = c.scheduleReminders(trigger).firstOrNull { it.active } ?: return null
    return RoutineSchedule.from(reminder)
}

/**
 * Расписание сценария — напоминание «Сценарий: фраза»: его срабатывание и запускает сценарий.
 * Старое расписание снимаем, чтобы сценарий не сработал дважды; без расписания — снимаем совсем.
 */
private suspend fun setRoutineSchedule(c: AppContainer, trigger: String, schedule: RoutineSchedule?) {
    c.scheduleReminders(trigger)
        .forEach { c.store.reminders.delete(it.id); c.reminderScheduler.cancel(it.id) }
    if (schedule == null || schedule.days.isEmpty()) return
    val zone = c.time.zone()
    val rule = schedule.rule
    val text = ai.nova.core.model.Routine.SCHEDULE_PREFIX + trigger
    val reminder = c.store.reminders.create(text, rule.nextAfter(c.time.now(), zone), rule, zone.id)
    c.reminderScheduler.schedule(reminder)
}

/** Напоминания-расписания этой фразы: по ним сценарий запускается сам. */
internal suspend fun AppContainer.scheduleReminders(trigger: String): List<ai.nova.core.model.Reminder> {
    val prefix = ai.nova.core.model.Routine.SCHEDULE_PREFIX
    val key = ai.nova.core.model.Routine.normalize(trigger)
    return store.reminders.all().filter {
        it.text.startsWith(prefix) && ai.nova.core.model.Routine.normalize(it.text.removePrefix(prefix)) == key
    }
}

/**
 * Удаление сценария вместе с его расписанием.
 *
 * Одной записи в базе мало: расписание живёт отдельным напоминанием «Сценарий: …», и без его снятия
 * удалённый сценарий продолжал срабатывать каждый день.
 */
internal suspend fun deleteRoutine(c: AppContainer, routine: ai.nova.core.model.Routine) {
    c.store.routines.delete(routine.id)
    setRoutineSchedule(c, routine.trigger, null)
}

/** Напоминание «Сценарий: старое имя» должно запускать сценарий с новым именем, иначе он пропадёт из расписания. */
private suspend fun retargetScheduledReminder(c: AppContainer, oldTrigger: String, newTrigger: String) {
    val prefix = ai.nova.core.model.Routine.SCHEDULE_PREFIX
    c.scheduleReminders(oldTrigger)
        .filter { it.active }
        .forEach { c.store.reminders.update(it.copy(text = prefix + newTrigger)) }
}

/** Какое время сводки меняем. */
internal enum class Brief { MORNING, EVENING, WEEKLY }

/** Выбор времени сводки: системные часы-циферблат не нужны, хватает компактного ввода. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
internal fun BriefTimeDialog(
    initial: java.time.LocalTime,
    onDismiss: () -> Unit,
    title: String = "Время сводки",
    hint: String = "Сводка придёт в это время. Если уведомления выключены, ничего не приходит.",
    onPicked: (java.time.LocalTime) -> Unit,
) {
    val state = androidx.compose.material3.rememberTimePickerState(
        initialHour = initial.hour, initialMinute = initial.minute, is24Hour = true,
    )
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                androidx.compose.material3.TimeInput(state = state)
                Text(hint, style = captionStyle())
            }
        },
        confirmButton = {
            TextButton(onClick = { onPicked(java.time.LocalTime.of(state.hour, state.minute)); }) { Text("Сохранить") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } },
    )
}
