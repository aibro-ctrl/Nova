package ai.nova.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Alarm
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.NotificationsNone
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.ShoppingCart
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ai.nova.core.assistant.NoopReminderScheduler
import ai.nova.core.assistant.QuickAdd
import ai.nova.core.assistant.RuFormat
import ai.nova.core.assistant.TaskReminders
import ai.nova.core.model.Reminder
import ai.nova.core.model.ShoppingItem
import ai.nova.core.model.TaskItem
import ai.nova.core.shopping.ProductWatch
import ai.nova.core.shopping.ProductWatchHit
import ai.nova.core.shopping.ProductWatchRunner
import ai.nova.core.shopping.ShoppingProduct
import ai.nova.core.nlp.RuDateTimeParser
import ai.nova.desktop.DesktopContainer
import ai.nova.desktop.DeviceBrowser
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId

/** Вкладка «Планы» — как на телефоне: задачи, напоминания и списки покупок. */
@Composable
fun PlansScreen(c: DesktopContainer) {
    val p = palette
    val tasks by remember { c.store.tasks.observe() }.collectAsState(emptyList())
    val reminders by remember { c.store.reminders.observe() }.collectAsState(emptyList())
    val shopping by remember { c.store.shopping.observe() }.collectAsState(emptyList())
    val name = c.settings.state.collectAsState().value.assistantName
    var segment by remember { mutableStateOf(0) }
    var filter by remember { mutableStateOf(0) }
    var editTask by remember { mutableStateOf<TaskItem?>(null) }
    var newTask by remember { mutableStateOf(false) }
    var newReminder by remember { mutableStateOf(false) }
    // День, на который создаём напоминание из календаря: подставляется в поле «Когда».
    var newReminderOn by remember { mutableStateOf<LocalDate?>(null) }
    var openReminder by remember { mutableStateOf<Reminder?>(null) }
    var newItems by remember { mutableStateOf(false) }
    // Календарь живёт в «Напоминаниях»: месяц сеткой, как в настольном календаре, и год — обзором по месяцам.
    var calMode by remember { mutableStateOf(0) }
    // Как показывать напоминания: 0 — списком, 1 — календарём с днём справа.
    var remMode by remember { mutableStateOf(0) }
    var calMonth by remember { mutableStateOf(YearMonth.now()) }
    var calDay by remember { mutableStateOf<LocalDate?>(LocalDate.now()) }
    // Отслеживания товаров: список проверок и найденное по выбранной проверке.
    var watches by remember { mutableStateOf<List<ProductWatch>>(emptyList()) }
    var watchHits by remember { mutableStateOf<List<ProductWatchHit>>(emptyList()) }
    var selectedWatchId by remember { mutableStateOf<String?>(null) }
    var watchReload by remember { mutableStateOf(0) }
    var checkingWatches by remember { mutableStateOf(false) }
    val marks = remember(tasks, reminders) { dayMarks(tasks, reminders, ZoneId.systemDefault()) }
    val scope = rememberCoroutineScope()
    val today = LocalDate.now()
    val now = LocalTime.now()
    val zone = ZoneId.systemDefault()
    val open = remember(tasks) {
        tasks.filter { !it.done }.sortedWith(compareBy<TaskItem> { it.dueDate == null }.thenBy { it.dueDate?.toEpochDay() ?: 0L }.thenBy { it.dueTime })
    }
    val shownTasks = when (filter) {
        0 -> open
        1 -> open.filter { it.isOverdue(today, now) }
        else -> tasks.filter { it.done }.sortedByDescending { it.completedAt }
    }
    // Расписания сценариев — служебные записи: их место в «Сценариях», а не в списке напоминаний.
    val shown = remember(reminders) { reminders.filter { !it.isRoutineSchedule } }
    val upcoming = remember(shown) { shown.filter { it.active }.sortedBy { it.triggerAt } }
    val past = remember(shown) { shown.filter { !it.active }.sortedByDescending { it.lastFiredAt ?: it.triggerAt }.take(30) }
    LaunchedEffect(segment, watchReload, selectedWatchId) {
        if (segment != 3) return@LaunchedEffect
        val list = runCatching { c.store.productWatches.watches() }.getOrDefault(emptyList())
        watches = list
        val id = selectedWatchId?.takeIf { sid -> list.any { it.id == sid } }
        if (id == null) {
            selectedWatchId = null
            watchHits = emptyList()
        } else {
            watchHits = runCatching { c.store.productWatches.hits(id) }.getOrDefault(emptyList())
        }
    }
    WithToast { toast ->
        Page {
            LazyColumn(contentPadding = PaddingValues(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                item {
                    PageHeader(
                        "Планы",
                        if (segment == 3) {
                            val selected = watches.firstOrNull { it.id == selectedWatchId }
                            selected?.let { "Отслеживание · ${it.speech()}" }
                                ?: "${RuFormat.count(watches.size, "отслеживание", "отслеживания", "отслеживаний")} · найденное и ссылки"
                        } else {
                            "${RuFormat.count(open.size, "задача", "задачи", "задач")} · ${RuFormat.count(upcoming.size, "напоминание", "напоминания", "напоминаний")}" +
                                " · ${RuFormat.count(shopping.count { !it.done }, "покупка", "покупки", "покупок")}"
                        },
                    ) {
                        when (segment) {
                            0 -> AccentButton("Новая задача", { newTask = true }, icon = Icons.Rounded.Add)
                            1 -> AccentButton("Новое напоминание", { newReminder = true }, icon = Icons.Rounded.Add)
                            2 -> AccentButton("Добавить в список", { newItems = true }, icon = Icons.Rounded.Add)
                            3 -> {
                                GhostButton(if (checkingWatches) "Проверяю…" else "Проверить сейчас", {
                                    if (checkingWatches) return@GhostButton
                                    checkingWatches = true
                                    scope.launch {
                                        val found = runCatching { ProductWatchRunner(c.store.productWatches, c.skillHost, c.time).check() }
                                        checkingWatches = false
                                        watchReload++
                                        found.onSuccess { list ->
                                            val count = list.sumOf { it.products.size }
                                            toast(true to if (count == 0) "Новых подходящих товаров нет." else "Проверила отслеживания: новинок — $count.")
                                        }.onFailure { toast(false to "Проверить отслеживания не удалось.") }
                                    }
                                }, enabled = !checkingWatches)
                            }
                        }
                    }
                    Segmented(listOf(0 to "Задачи", 1 to "Напоминания", 2 to "Покупки", 3 to "Отслеживания"), segment, { segment = it })
                }
                when (segment) {
                    0 -> {
                        item {
                            QuickAddBar(c, listOf(QuickAdd.Kind.TASK to "Задача"), mapOf(QuickAdd.Kind.TASK to "Быстро: «купить хлеб завтра», «созвон в пятницу в 15:00» — и Enter"), toast)
                        }
                        item { Segmented(listOf(0 to "Активные · ${open.size}", 1 to "Просроченные", 2 to "Готово"), filter, { filter = it }) }
                        item {
                            Panel {
                                if (shownTasks.isEmpty()) Text(
                                    when (filter) { 1 -> "Просроченных нет."; 2 -> "Пока ничего не сделано."; else -> "Задач нет. Добавьте выше или скажите: «$name, добавь задачу купить продукты завтра»." },
                                    style = MaterialTheme.typography.bodyMedium.copy(color = p.muted),
                                )
                                shownTasks.forEachIndexed { i, t ->
                                    if (i > 0) Divider(Modifier.padding(vertical = 2.dp))
                                    TaskRow(t, today, now, onToggle = {
                                        scope.launch {
                                            val upd = c.store.tasks.setDone(t.id, !t.done) ?: return@launch
                                            if (upd.done) TaskReminders.cancel(upd.title, c.store.reminders, NoopReminderScheduler)
                                            else TaskReminders.schedule(upd, c.store.reminders, NoopReminderScheduler, c.time.zone(), c.time.now())
                                        }
                                    }, onOpen = { editTask = t })
                                }
                            }
                        }
                    }
                    1 -> {
                        item {
                            QuickAddBar(c, listOf(QuickAdd.Kind.REMINDER to "Напоминание"), mapOf(QuickAdd.Kind.REMINDER to "Быстро: «завтра в 9 позвонить маме», «через 20 минут чай» — и Enter"), toast)
                        }
                        item {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                Text("Отображать", style = MaterialTheme.typography.labelLarge.copy(color = p.muted))
                                Segmented(listOf(0 to "Список", 1 to "Календарь"), remMode, { remMode = it })
                            }
                        }
                        if (remMode == 1) {
                            // Календарь и день рядом: клик по дате сразу меняет то, что справа, — искать список ниже не нужно.
                            item {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                                    Panel(Modifier.weight(1.75f)) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Text(
                                                if (calMode == 0) monthTitle(calMonth) else calMonth.year.toString(),
                                                style = MaterialTheme.typography.titleMedium,
                                                modifier = Modifier.weight(1f),
                                            )
                                            GhostButton("‹", { if (calMode == 0) calMonth = calMonth.minusMonths(1) else calMonth = calMonth.minusYears(1) })
                                            Box(Modifier.width(6.dp))
                                            GhostButton("Сегодня", { calMonth = YearMonth.now(); calDay = LocalDate.now() })
                                            Box(Modifier.width(6.dp))
                                            GhostButton("›", { if (calMode == 0) calMonth = calMonth.plusMonths(1) else calMonth = calMonth.plusYears(1) })
                                        }
                                        Segmented(listOf(0 to "Месяц", 1 to "Год"), calMode, { calMode = it }, Modifier.padding(top = 12.dp))
                                        if (calMode == 0) {
                                            MonthGrid(calMonth, today, calDay, marks) { d -> calDay = d; calMonth = YearMonth.from(d) }
                                        } else {
                                            YearGrid(calMonth.year, today, marks) { m ->
                                                calMonth = YearMonth.of(calMonth.year, m)
                                                calMode = 0
                                            }
                                        }
                                    }
                                    DayAgenda(
                                        modifier = Modifier.weight(1f),
                                        day = calDay ?: today,
                                        tasks = tasks,
                                        reminders = shown,
                                        zone = zone,
                                        today = today,
                                        now = now,
                                        onToggleTask = { t ->
                                            scope.launch {
                                                val upd = c.store.tasks.setDone(t.id, !t.done) ?: return@launch
                                                if (upd.done) TaskReminders.cancel(upd.title, c.store.reminders, NoopReminderScheduler)
                                                else TaskReminders.schedule(upd, c.store.reminders, NoopReminderScheduler, c.time.zone(), c.time.now())
                                            }
                                        },
                                        onOpenTask = { editTask = it },
                                        onOpenReminder = { openReminder = it },
                                        onAddReminder = { newReminderOn = it },
                                    )
                                }
                            }
                        } else {
                            item {
                                Panel {
                                    SectionLabel("Запланированные")
                                    if (upcoming.isEmpty()) Text("Напоминаний нет. Добавьте выше или скажите: «$name, напомни завтра в 10 позвонить маме».", style = MaterialTheme.typography.bodyMedium.copy(color = p.muted))
                                    upcoming.forEachIndexed { i, r ->
                                        if (i > 0) Divider(Modifier.padding(vertical = 2.dp))
                                        ReminderRow(r, zone, active = true) { openReminder = r }
                                    }
                                }
                            }
                            if (past.isNotEmpty()) item {
                                Panel {
                                    SectionLabel("Прошедшие и отключённые")
                                    past.forEachIndexed { i, r ->
                                        if (i > 0) Divider(Modifier.padding(vertical = 2.dp))
                                        ReminderRow(r, zone, active = false) { openReminder = r }
                                    }
                                }
                            }
                        }
                        item {
                            Text(
                                "Напоминания приходят, пока $name запущена (закрытое окно остаётся в трее): окно поверх всех программ со звуком. " +
                                    "Чтобы ничего не пропустить — «Настройки → Напоминания и запуск → Запускать вместе с Windows».",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                    2 -> {
                        if (shopping.isEmpty()) item {
                            EmptyState(Icons.Rounded.ShoppingCart, "Список покупок пуст", "Нажмите «Добавить в список» или скажите: «$name, добавь в покупки молоко, хлеб и яйца».")
                        }
                        shopping.groupBy { it.listName }.forEach { (list, rows) ->
                            item(key = "list-$list") {
                                Panel {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        SectionLabel("$list · осталось ${rows.count { !it.done }}", Modifier.weight(1f))
                                        if (rows.any { it.done }) GhostButton("Убрать купленное", { scope.launch { c.store.shopping.clear(list, onlyDone = true) } })
                                    }
                                    rows.sortedWith(compareBy({ it.done }, { it.createdAt })).forEachIndexed { i, it ->
                                        if (i > 0) Divider(Modifier.padding(vertical = 2.dp))
                                        ShoppingRow(it, onToggle = { scope.launch { c.store.shopping.setDone(it.id, !it.done) } }, onDelete = { scope.launch { c.store.shopping.delete(it.id) } })
                                    }
                                }
                            }
                        }
                    }
                    else -> {
                        val selected = watches.firstOrNull { it.id == selectedWatchId }
                        if (selected != null) {
                            val shownHits = watchHits.filter { it.isRelevantFor(selected) }
                            item(key = "watch-head") {
                                Panel {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                        GhostButton("← Все отслеживания", { selectedWatchId = null })
                                        Column(Modifier.weight(1f)) {
                                            Text(selected.speech(), style = MaterialTheme.typography.titleMedium)
                                            Text(
                                                selected.lastCheckedAt?.let { "Проверено ${RuFormat.dateTime(it, c.time.zone(), c.time.now())}" } ?: "Ещё не проверялось",
                                                style = MaterialTheme.typography.bodySmall.copy(color = p.muted),
                                            )
                                        }
                                        GhostButton("Больше не следить", {
                                            scope.launch {
                                                c.store.productWatches.remove(selected.id)
                                                selectedWatchId = null
                                                watchReload++
                                                toast(true to "Больше не слежу за «${selected.text}».")
                                            }
                                        }, icon = Icons.Rounded.DeleteOutline, danger = true)
                                    }
                                }
                            }
                            item(key = "watch-hits") {
                                Panel {
                                    SectionLabel("Найденное · ${shownHits.size}")
                                    if (shownHits.isEmpty()) Text(
                                        "Пока ничего подходящего не нашлось. Нова проверяет это отслеживание в фоне и пришлёт уведомление, когда появится товар.",
                                        style = MaterialTheme.typography.bodyMedium.copy(color = p.muted),
                                    )
                                    shownHits.forEachIndexed { i, hit ->
                                        if (i > 0) Divider(Modifier.padding(vertical = 6.dp))
                                        WatchHitRow(hit, today)
                                    }
                                }
                            }
                        } else if (watches.isEmpty()) {
                            item(key = "watches-empty") {
                                EmptyState(
                                    Icons.Rounded.NotificationsNone,
                                    "Пока ничего не отслеживаю",
                                    "Скажите Нове: «Следи за часами Samsung не дороже 5000» — найденное появится здесь и в уведомлениях.",
                                )
                            }
                        } else {
                            item(key = "watches-list") {
                                Panel {
                                    SectionLabel("Слежу · ${watches.size}")
                                    watches.forEachIndexed { i, w ->
                                        if (i > 0) Divider(Modifier.padding(vertical = 2.dp))
                                        WatchRow(w, onClick = { selectedWatchId = w.id })
                                    }
                                }
                            }
                            item(key = "watches-hint") {
                                Text(
                                    "Всё, что нашла Нова, остаётся здесь — даже если уведомление закрыли или пропустили. " +
                                        "Нажмите на отслеживание, чтобы открыть найденные товары с ценами и ссылками.",
                                    style = MaterialTheme.typography.bodySmall.copy(color = p.muted),
                                )
                            }
                        }
                    }
                }
            }
        }
        if (newTask || editTask != null) TaskEditor(c, editTask, onDone = toast, onDismiss = { newTask = false; editTask = null })
        if (newReminder || newReminderOn != null) ReminderCreator(
            c,
            prefill = newReminderOn?.let { prefillWhen(it, today) },
            onDone = toast,
            onDismiss = { newReminder = false; newReminderOn = null },
        )
        openReminder?.let { r -> ReminderDetails(c, r, onDone = toast, onDismiss = { openReminder = null }) }
        if (newItems) ShoppingAdder(c, onDone = toast, onDismiss = { newItems = false })
    }
}

@Composable
private fun WatchRow(w: ProductWatch, onClick: () -> Unit) {
    val p = palette
    val src = remember { MutableInteractionSource() }
    val hovered by src.collectIsHoveredAsState()
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(if (hovered) p.surfaceHigh else Color.Transparent)
            .hoverable(src).clickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(32.dp).clip(RoundedCornerShape(10.dp)).background(p.accent.copy(alpha = 0.12f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Rounded.NotificationsNone, null, tint = p.accent, modifier = Modifier.size(17.dp))
        }
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text(w.speech(), style = MaterialTheme.typography.bodyMedium.copy(color = p.text))
            Text(
                w.lastCheckedAt?.let { "Проверено ${RuFormat.dateTime(it, ZoneId.systemDefault(), Instant.now())}" } ?: "Ещё не проверялось",
                style = MaterialTheme.typography.bodySmall.copy(color = p.muted),
            )
        }
        Text("›", style = MaterialTheme.typography.titleMedium.copy(color = p.muted))
    }
}

@Composable
private fun WatchHitRow(hit: ProductWatchHit, today: LocalDate) {
    val p = palette
    val src = remember { MutableInteractionSource() }
    val hovered by src.collectIsHoveredAsState()
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(if (hovered) p.surfaceHigh else Color.Transparent)
            .hoverable(src).clickable { DeviceBrowser.open(hit.url) }.padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(hit.title, style = MaterialTheme.typography.bodyMedium.copy(color = p.text), maxLines = 2, overflow = TextOverflow.Ellipsis)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 4.dp)) {
                Text(
                    hit.price?.let { "${ShoppingProduct.formatMoney(it)} ₽" } ?: "цена не указана",
                    style = MaterialTheme.typography.titleSmall.copy(color = p.accent),
                )
                val old = hit.oldPrice
                val price = hit.price
                if (old != null && price != null && old > price) {
                    Text(
                        "${ShoppingProduct.formatMoney(old)} ₽",
                        style = MaterialTheme.typography.bodySmall.copy(color = p.muted, textDecoration = TextDecoration.LineThrough),
                    )
                }
                Text(
                    "${hit.marketplaceTitle()} · ${RuFormat.date(hit.foundAt.atZone(ZoneId.systemDefault()).toLocalDate(), today).removePrefix("в ")}",
                    style = MaterialTheme.typography.bodySmall.copy(color = p.muted),
                )
            }
        }
        Text("Открыть ↗", style = MaterialTheme.typography.labelMedium.copy(color = p.accent), modifier = Modifier.padding(start = 12.dp))
    }
}

@Composable
internal fun TaskRow(t: TaskItem, today: LocalDate, now: LocalTime, onToggle: () -> Unit, onOpen: () -> Unit) {
    val p = palette
    val src = remember { MutableInteractionSource() }
    val hovered by src.collectIsHoveredAsState()
    val overdue = t.isOverdue(today, now)
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(if (hovered) p.surfaceHigh else Color.Transparent)
            .hoverable(src).clickable(onClick = onOpen).padding(horizontal = 8.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CheckCircle(t.done, onToggle)
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text(
                t.title,
                style = MaterialTheme.typography.bodyMedium.copy(
                    color = if (t.done) p.faint else if (overdue) p.danger else p.text,
                    textDecoration = if (t.done) TextDecoration.LineThrough else null,
                ),
            )
            if (t.details.isNotBlank()) Text(t.details, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        t.dueDate?.let { d ->
            Tag(
                RuFormat.date(d, today).removePrefix("в ") + (t.dueTime?.let { " ${RuFormat.time(it)}" } ?: ""),
                if (overdue) p.danger else if (d == today) p.accent else null,
            )
        }
    }
}

@Composable
internal fun ReminderRow(r: Reminder, zone: ZoneId, active: Boolean, onClick: () -> Unit) {
    val p = palette
    val src = remember { MutableInteractionSource() }
    val hovered by src.collectIsHoveredAsState()
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(if (hovered) p.surfaceHigh else Color.Transparent)
            .hoverable(src).clickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(32.dp).clip(RoundedCornerShape(10.dp)).background((if (active) p.accent else p.faint).copy(alpha = 0.12f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                if (r.recurrence != null) Icons.Rounded.Repeat else if (active) Icons.Rounded.Alarm else Icons.Rounded.NotificationsNone,
                null, tint = if (active) p.accent else p.faint, modifier = Modifier.size(17.dp),
            )
        }
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text(r.text, style = MaterialTheme.typography.bodyMedium.copy(color = if (active) p.text else p.muted))
            Text(
                (if (active) "" else "Было ") + RuFormat.dateTime(if (active) r.triggerAt else (r.lastFiredAt ?: r.triggerAt), zone, Instant.now()) +
                    (r.recurrence?.let { " · ${it.describeRu()}" } ?: ""),
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@Composable
private fun ShoppingRow(item: ShoppingItem, onToggle: () -> Unit, onDelete: () -> Unit) {
    val p = palette
    val src = remember { MutableInteractionSource() }
    val hovered by src.collectIsHoveredAsState()
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(if (hovered) p.surfaceHigh else Color.Transparent)
            .hoverable(src).clickable(onClick = onToggle).padding(horizontal = 8.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CheckCircle(item.done, onToggle)
        Text(
            item.text,
            style = MaterialTheme.typography.bodyMedium.copy(color = if (item.done) p.faint else p.text, textDecoration = if (item.done) TextDecoration.LineThrough else null),
            modifier = Modifier.weight(1f).padding(start = 12.dp),
        )
        Box(Modifier.width(32.dp), contentAlignment = Alignment.CenterEnd) {
            if (hovered) IconCircle(Icons.Rounded.Close, "Удалить", onDelete, size = 26.dp)
        }
    }
}

/** Новая задача или правка: срок можно написать словами прямо в названии — как на телефоне. */
@Composable
private fun TaskEditor(c: DesktopContainer, task: TaskItem?, onDone: (Pair<Boolean, String>) -> Unit, onDismiss: () -> Unit) {
    val p = palette
    val scope = rememberCoroutineScope()
    val today = LocalDate.now()
    var title by remember { mutableStateOf(task?.title.orEmpty()) }
    var details by remember { mutableStateOf(task?.details.orEmpty()) }
    var askDelete by remember { mutableStateOf(false) }
    val parser = remember { RuDateTimeParser() }
    val parsed = remember(title) { parser.parse(title, today) }
    val dueDate = parsed.spec.date ?: parsed.spec.time?.let { today }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    fun save() {
        if (title.isBlank()) return
        scope.launch {
            if (task == null) {
                val clean = parsed.remainder.ifBlank { title }.trim().replaceFirstChar { it.uppercase() }
                val created = c.store.tasks.create(clean, details.trim(), dueDate, parsed.spec.time)
                // Задача со временем — напоминание к сроку (окно поверх программ в назначенное время).
                val alarm = TaskReminders.schedule(created, c.store.reminders, NoopReminderScheduler, c.time.zone(), c.time.now())
                onDone(true to if (alarm != null) "Добавила задачу. Напомню в ${RuFormat.time(created.dueTime!!)}." else "Добавила задачу.")
            } else {
                c.store.tasks.update(task.copy(title = title.trim(), details = details.trim()))
                onDone(true to "Сохранила.")
            }
        }
        onDismiss()
    }
    NovaDialog(if (task == null) "Новая задача" else "Задача", onDismiss, width = 560.dp) {
        Field(title, { title = it }, "Что сделать", "Например: завтра в 15:00 отправить отчёт", onSubmit = ::save, focusRequester = focus)
        Text(
            when {
                task != null -> task.dueDate?.let { "Срок: " + RuFormat.date(it, today) + (task.dueTime?.let { t -> " ${RuFormat.time(t)}" } ?: "") } ?: "Без срока"
                dueDate != null -> "Срок: " + RuFormat.date(dueDate, today) + (parsed.spec.time?.let { " ${RuFormat.time(it)}" } ?: "")
                else -> "Срок можно написать словами: «завтра», «в пятницу в 15:00», «через неделю»"
            },
            style = MaterialTheme.typography.bodySmall.copy(color = if (dueDate != null && task == null) p.accent else p.muted),
            modifier = Modifier.padding(top = 6.dp, start = 4.dp),
        )
        Field(details, { details = it }, "Подробности", "Необязательно", lines = 3, modifier = Modifier.padding(top = 14.dp))
        Row(Modifier.fillMaxWidth().padding(top = 20.dp), verticalAlignment = Alignment.CenterVertically) {
            if (task != null) GhostButton("Удалить", { askDelete = true }, icon = Icons.Rounded.DeleteOutline, danger = true)
            Box(Modifier.weight(1f))
            GhostButton("Отмена", onDismiss)
            Box(Modifier.width(10.dp))
            AccentButton(if (task == null) "Добавить" else "Сохранить", ::save, enabled = title.isNotBlank())
        }
    }
    if (askDelete && task != null) ConfirmDialog(
        "Удалить задачу?", "«${task.title}» будет удалена.", "Удалить",
        onConfirm = {
            scope.launch {
                c.store.tasks.delete(task.id)
                TaskReminders.cancel(task.title, c.store.reminders, NoopReminderScheduler)
                onDone(true to "Удалила задачу.")
            }
            onDismiss()
        },
        onDismiss = { askDelete = false },
    )
}

/** Новое напоминание: о чём и когда — словами, с проверкой «Сработает …» сразу при вводе. */
@Composable
private fun ReminderCreator(
    c: DesktopContainer,
    prefill: String? = null,
    onDone: (Pair<Boolean, String>) -> Unit,
    onDismiss: () -> Unit,
) {
    val p = palette
    val scope = rememberCoroutineScope()
    val zone = c.time.zone()
    var text by remember { mutableStateOf("") }
    // «Напомнить» из календаря приходит с готовой датой — остаётся назвать время.
    var whenText by remember { mutableStateOf(prefill.orEmpty()) }
    val parser = remember { RuDateTimeParser() }
    val spec = remember(whenText) { parser.parse(whenText, LocalDate.now()).spec }
    val trigger = remember(spec) { parser.resolveTrigger(spec, c.time.now(), zone) }
    val todayNoTime = spec.date == LocalDate.now() && spec.time == null && spec.offset == null && spec.recurrence == null
    val valid = trigger != null && trigger.isAfter(c.time.now()) && !todayNoTime
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    fun create() {
        val at = trigger ?: return
        if (text.isBlank() || !valid) return
        scope.launch {
            c.store.reminders.create(text.trim().replaceFirstChar { it.uppercase() }, at, parser.effectiveRecurrence(spec), zone.id)
            onDone(true to "Напомню " + RuFormat.dateTime(at, zone, c.time.now()) + ".")
        }
        onDismiss()
    }
    NovaDialog("Новое напоминание", onDismiss, width = 560.dp) {
        Field(text, { text = it }, "О чём напомнить", "Позвонить маме", focusRequester = focus)
        Field(whenText, { whenText = it }, "Когда", "через 20 минут, завтра в 10:00, каждый понедельник в 9", onSubmit = ::create, modifier = Modifier.padding(top = 14.dp))
        Text(
            when {
                whenText.isBlank() -> "Укажите время словами"
                todayNoTime -> "Во сколько сегодня? Например: «сегодня в 18:00» или «через час»"
                trigger == null -> "Время не распознано"
                !valid -> "Это время уже прошло"
                else -> "Сработает " + RuFormat.dateTime(trigger, zone, c.time.now()) + (parser.effectiveRecurrence(spec)?.let { ", ${it.describeRu()}" } ?: "")
            },
            style = MaterialTheme.typography.bodySmall.copy(color = if (whenText.isNotBlank() && !valid) p.danger else if (valid) p.accent else p.muted),
            modifier = Modifier.padding(top = 6.dp, start = 4.dp),
        )
        Row(Modifier.fillMaxWidth().padding(top = 20.dp), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End)) {
            GhostButton("Отмена", onDismiss)
            AccentButton("Создать", ::create, enabled = text.isNotBlank() && valid)
        }
    }
}

@Composable
private fun ReminderDetails(c: DesktopContainer, r: Reminder, onDone: (Pair<Boolean, String>) -> Unit, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    val zone = c.time.zone()
    var askDelete by remember { mutableStateOf(false) }
    NovaDialog("Напоминание", onDismiss, width = 520.dp) {
        Text(r.text, style = MaterialTheme.typography.bodyLarge)
        Text(
            (if (r.active) "Сработает " else "Было ") + RuFormat.dateTime(if (r.active) r.triggerAt else (r.lastFiredAt ?: r.triggerAt), zone, c.time.now()) +
                (r.recurrence?.let { ", ${it.describeRu()}" } ?: ""),
            style = MaterialTheme.typography.bodyMedium.copy(color = palette.muted), modifier = Modifier.padding(top = 6.dp),
        )
        Row(Modifier.fillMaxWidth().padding(top = 22.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            GhostButton("Удалить", { askDelete = true }, icon = Icons.Rounded.DeleteOutline, danger = true)
            Box(Modifier.weight(1f))
            if (r.active) GhostButton("Отключить", { scope.launch { c.store.reminders.cancel(r.id); onDone(true to "Отключила.") }; onDismiss() })
            else GhostButton("Повторить через 10 мин", {
                scope.launch { c.store.reminders.create(r.text, c.time.now().plusSeconds(600), null, zone.id); onDone(true to "Напомню через 10 минут.") }
                onDismiss()
            })
            AccentButton("Закрыть", onDismiss)
        }
    }
    if (askDelete) ConfirmDialog(
        "Удалить напоминание?", "«${r.text}»" + (if (r.recurrence != null) " — повторяющееся, удалятся и все следующие." else ""), "Удалить",
        onConfirm = { scope.launch { c.store.reminders.delete(r.id); onDone(true to "Удалила напоминание.") }; onDismiss() },
        onDismiss = { askDelete = false },
    )
}

/** Добавить в список: через запятую — сразу несколько, как на телефоне. */
@Composable
private fun ShoppingAdder(c: DesktopContainer, onDone: (Pair<Boolean, String>) -> Unit, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var text by remember { mutableStateOf("") }
    var list by remember { mutableStateOf(ShoppingItem.DEFAULT_LIST) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    fun add() {
        val items = text.split(',', ';', '\n').map { it.trim() }.filter { it.isNotEmpty() }
        if (items.isEmpty()) return
        scope.launch {
            c.store.shopping.add(list.trim().ifEmpty { ShoppingItem.DEFAULT_LIST }, items)
            onDone(true to "Добавила: ${items.size}.")
        }
        onDismiss()
    }
    NovaDialog("В список", onDismiss, width = 520.dp) {
        Field(text, { text = it }, "Что добавить", "Молоко, хлеб, яйца", onSubmit = ::add, focusRequester = focus)
        Field(list, { list = it }, "Список", "Покупки", modifier = Modifier.padding(top = 14.dp))
        Text("Например: «Покупки», «В дорогу», «На дачу».", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp, start = 4.dp))
        Row(Modifier.fillMaxWidth().padding(top = 20.dp), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End)) {
            GhostButton("Отмена", onDismiss)
            AccentButton("Добавить", ::add, enabled = text.isNotBlank())
        }
    }
}
