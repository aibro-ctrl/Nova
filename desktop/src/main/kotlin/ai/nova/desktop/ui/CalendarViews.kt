package ai.nova.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.height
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
import androidx.compose.material.icons.rounded.TaskAlt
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ai.nova.core.assistant.QuickAdd
import ai.nova.core.assistant.ReminderScheduler
import ai.nova.core.assistant.RuFormat
import ai.nova.core.assistant.TaskReminders
import ai.nova.core.model.Reminder
import ai.nova.core.model.ShoppingItem
import ai.nova.core.model.TaskItem
import ai.nova.core.nlp.RuDateTimeParser
import ai.nova.desktop.DesktopContainer
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId

/** Сколько чего запланировано на день — точки в клетке календаря и подсказка при наведении. */
internal data class DayMark(val tasks: Int, val reminders: Int) {
    val total get() = tasks + reminders
}

/**
 * Что отмечать полоской в клетке дня. Считаем ровно то же, что показывает список дня, включая сделанные
 * задачи и уже сработавшие напоминания: иначе полоска стоит, а под ней пусто — выглядит как ошибка.
 */
internal fun dayMarks(tasks: List<TaskItem>, reminders: List<Reminder>, zone: ZoneId): Map<LocalDate, DayMark> {
    val result = HashMap<LocalDate, DayMark>()
    tasks.forEach { t ->
        t.dueDate?.let { d ->
            val old = result[d] ?: DayMark(0, 0)
            result[d] = old.copy(tasks = old.tasks + 1)
        }
    }
    // Прошедшие напоминания тоже считаем: полоска должна совпадать со списком дня, а он показывает историю.
    reminders.filter { !it.isRoutineSchedule }.forEach { r ->
        val d = LocalDate.ofInstant(r.triggerAt, zone)
        val old = result[d] ?: DayMark(0, 0)
        result[d] = old.copy(reminders = old.reminders + 1)
    }
    return result
}

private val MONTH_TITLES = listOf(
    "Январь", "Февраль", "Март", "Апрель", "Май", "Июнь",
    "Июль", "Август", "Сентябрь", "Октябрь", "Ноябрь", "Декабрь",
)

internal fun monthTitle(m: YearMonth): String = "${MONTH_TITLES[m.monthValue - 1]} ${m.year}"

/** Первый день сетки — понедельник той недели, в которую попал первый день месяца. */
internal fun gridStart(m: YearMonth): LocalDate = m.atDay(1).minusDays((m.atDay(1).dayOfWeek.value - 1).toLong())

/**
 * Месяц сеткой: семь столбцов, в клетке число и полоски дел.
 * Сетка всегда шесть недель — при листании месяцев высота не «прыгает».
 */
@Composable
internal fun MonthGrid(m: YearMonth, today: LocalDate, picked: LocalDate?, marks: Map<LocalDate, DayMark>, onPick: (LocalDate) -> Unit) {
    val p = palette
    val start = gridStart(m)
    val weeks = (0 until 6).map { w -> (0 until 7).map { d -> start.plusDays((w * 7 + d).toLong()) } }
    Column(Modifier.fillMaxWidth().padding(top = 12.dp)) {
        Row(Modifier.fillMaxWidth().padding(bottom = 6.dp)) {
            WEEKDAYS.forEach { day ->
                Text(
                    day, style = MaterialTheme.typography.labelSmall.copy(color = p.faint),
                    modifier = Modifier.weight(1f), textAlign = TextAlign.Center,
                )
            }
        }
        weeks.forEachIndexed { index, week ->
            if (index > 0) Box(Modifier.height(4.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                week.forEach { date ->
                    MonthCell(
                        modifier = Modifier.weight(1f),
                        date = date,
                        inMonth = date.monthValue == m.monthValue,
                        isToday = date == today,
                        isPicked = date == picked,
                        mark = marks[date],
                        onPick = { onPick(date) },
                    )
                }
            }
        }
        // Что означает цвет полоски — один раз под сеткой, а не в каждой строке недели.
        Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            listOf("задача" to p.accent, "напоминание" to p.warning).forEach { (label, color) ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.width(16.dp).height(3.dp).clip(RoundedCornerShape(2.dp)).background(color))
                    Text(label, style = MaterialTheme.typography.labelSmall.copy(color = p.faint), modifier = Modifier.padding(start = 6.dp))
                }
            }
        }
    }
}

private val WEEKDAYS = listOf("пн", "вт", "ср", "чт", "пт", "сб", "вс")

/**
 * Клетка дня: число сверху, полоски снизу — по одной на вид дел.
 * Полоска не во всю ширину, а чуть уже: так соседние дни не сливаются в общую линию.
 */
/**
 * Готовая дата для поля «Когда»: прошедший день подписывается с годом — иначе разбор переносит его
 * на следующий год, и напоминание молча уезжает на 12 месяцев вперёд.
 */
internal fun prefillWhen(day: LocalDate, today: LocalDate): String? = when {
    day == today -> null
    day.isBefore(today) -> RuFormat.dayMonthYear(day)
    else -> RuFormat.dayMonth(day)
}

/** Напоминания, попавшие на день: прошедшие тоже нужны — иначе история дня выглядела бы пустой. */
internal fun remindersOn(day: LocalDate, reminders: List<Reminder>, zone: ZoneId): List<Reminder> =
    reminders.filter { LocalDate.ofInstant(it.triggerAt, zone) == day }.sortedBy { it.triggerAt }

/** Задачи дня: незакрытые сверху, внутри — по времени (без времени в конце). */
internal fun tasksOn(day: LocalDate, tasks: List<TaskItem>): List<TaskItem> =
    tasks.filter { it.dueDate == day }.sortedWith(compareBy<TaskItem> { it.done }.thenBy { it.dueTime ?: LocalTime.MAX })

/** Что запланировано на выбранный в календаре день: напоминания по времени, ниже — задачи. */
@Composable
internal fun DayAgenda(
    modifier: Modifier = Modifier,
    day: LocalDate,
    tasks: List<TaskItem>,
    reminders: List<Reminder>,
    zone: ZoneId,
    today: LocalDate,
    now: LocalTime,
    onToggleTask: (TaskItem) -> Unit,
    onOpenTask: (TaskItem) -> Unit,
    onOpenReminder: (Reminder) -> Unit,
    onAddReminder: (LocalDate) -> Unit,
) {
    val p = palette
    val dayReminders = remember(reminders, day) { remindersOn(day, reminders, zone) }
    val dayTasks = remember(tasks, day) { tasksOn(day, tasks) }
    Panel(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    (if (day == today) "Сегодня" else RuFormat.weekday(day).replaceFirstChar { it.uppercase() }) + ", " + RuFormat.dayMonth(day),
                    style = MaterialTheme.typography.labelLarge,
                )
                val counts = listOfNotNull(
                    dayReminders.size.takeIf { it > 0 }?.let { RuFormat.count(it, "напоминание", "напоминания", "напоминаний") },
                    dayTasks.size.takeIf { it > 0 }?.let { RuFormat.count(it, "задача", "задачи", "задач") },
                ).joinToString(" · ")
                if (counts.isNotEmpty()) Text(counts, style = MaterialTheme.typography.bodySmall.copy(color = p.muted))
            }
            // В узкой колонке места хватает только значку; подпись остаётся подсказкой при наведении.
            IconCircle(Icons.Rounded.Add, "Напомнить в этот день", { onAddReminder(day) }, size = 32.dp, tint = p.accent)
        }
        if (dayReminders.isEmpty() && dayTasks.isEmpty()) {
            Text("На этот день ничего не запланировано.", style = MaterialTheme.typography.bodyMedium.copy(color = p.muted))
        }
        dayReminders.forEachIndexed { i, r ->
            if (i > 0) Divider(Modifier.padding(vertical = 2.dp))
            ReminderRow(r, zone, active = r.active) { onOpenReminder(r) }
        }
        dayTasks.forEachIndexed { i, t ->
            if (i > 0 || dayReminders.isNotEmpty()) Divider(Modifier.padding(vertical = 2.dp))
            TaskRow(t, today, now, onToggle = { onToggleTask(t) }, onOpen = { onOpenTask(t) })
        }
    }
}

@Composable
internal fun MonthCell(
    modifier: Modifier = Modifier,
    date: LocalDate,
    inMonth: Boolean,
    isToday: Boolean,
    isPicked: Boolean,
    mark: DayMark?,
    onPick: () -> Unit,
) {
    val p = palette
    val src = remember { MutableInteractionSource() }
    val hovered by src.collectIsHoveredAsState()
    Column(
        modifier.height(58.dp).clip(RoundedCornerShape(10.dp))
            .background(
                when {
                    isPicked -> p.accent.copy(alpha = 0.16f)
                    hovered -> p.surfaceHigh
                    else -> Color.Transparent
                },
            )
            .then(if (isToday) Modifier.border(1.dp, p.accent, RoundedCornerShape(10.dp)) else Modifier)
            .hoverable(src).clickable(onClick = onPick).padding(horizontal = 4.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            date.dayOfMonth.toString(),
            style = MaterialTheme.typography.bodyMedium.copy(
                color = if (!inMonth) p.faint else if (isToday) p.accent else p.text,
            ),
        )
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 6.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            if ((mark?.tasks ?: 0) > 0 && inMonth) {
                Box(Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)).background(p.accent))
            }
            if ((mark?.reminders ?: 0) > 0 && inMonth) {
                Box(Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)).background(p.warning))
            }
        }
    }
}

/** Год целиком: двенадцать месяцев мини-сетками. Клик по месяцу открывает его крупно. */
@Composable
internal fun YearGrid(year: Int, today: LocalDate, marks: Map<LocalDate, DayMark>, onMonth: (Int) -> Unit) {
    val p = palette
    Column(Modifier.fillMaxWidth().padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        (1..12).chunked(3).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                row.forEach { month ->
                    val m = YearMonth.of(year, month)
                    val planned = (1..m.lengthOfMonth()).count { marks.containsKey(m.atDay(it)) }
                    Column(
                        Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).background(p.surfaceHigh)
                            .clickable { onMonth(month) }.padding(10.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(MONTH_TITLES[month - 1], style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
                            if (planned > 0) Text("$planned", style = MaterialTheme.typography.labelSmall.copy(color = p.accent))
                        }
                        // Мини-сетка: неделя строкой, дни — точками. Видно, где месяц густой, а где пустой.
                        val start = gridStart(m)
                        Column(Modifier.padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            repeat(6) { w ->
                                Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                    repeat(7) { d ->
                                        val date = start.plusDays((w * 7 + d).toLong())
                                        val inMonth = date.monthValue == month
                                        val busy = inMonth && (marks[date]?.total ?: 0) > 0
                                        Box(
                                            Modifier.size(7.dp).clip(RoundedCornerShape(4.dp)).background(
                                                when {
                                                    !inMonth -> Color.Transparent
                                                    date == today -> p.accent
                                                    busy -> p.accent.copy(alpha = 0.55f)
                                                    else -> p.outline
                                                },
                                            ),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                repeat(3 - row.size) { Box(Modifier.weight(1f)) }
            }
        }
    }
}
