package ai.nova.desktop

import ai.nova.core.model.Reminder
import ai.nova.core.model.TaskItem
import ai.nova.core.nlp.RuDateTimeParser
import ai.nova.desktop.ui.dayMarks
import ai.nova.desktop.ui.prefillWhen
import ai.nova.desktop.ui.remindersOn
import ai.nova.desktop.ui.tasksOn
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Клик по дню в календаре должен показывать именно этот день: и будущее, и уже прошедшее. */
class PlansDayTest {
    private val zone = ZoneId.of("Asia/Novosibirsk")
    private val today = LocalDate.of(2026, 12, 8)

    private fun reminder(text: String, at: String, active: Boolean = true) = Reminder(
        id = text,
        text = text,
        triggerAt = Instant.parse(at),
        timeZone = zone.id,
        active = active,
        createdAt = Instant.parse("2026-12-01T00:00:00Z"),
        updatedAt = Instant.parse("2026-12-01T00:00:00Z"),
    )

    @Test
    fun dayKeepsOnlyRemindersOfThatDayInTimeOrder() {
        val all = listOf(
            reminder("вечер", "2026-12-08T13:00:00Z"), // 20:00 местного
            reminder("утро", "2026-12-08T02:00:00Z"), // 09:00 местного
            reminder("завтра", "2026-12-09T02:00:00Z"),
        )
        assertEquals(listOf("утро", "вечер"), remindersOn(today, all, zone).map { it.text }, "день берётся по местному времени, внутри — по часам")
        assertTrue(remindersOn(LocalDate.of(2026, 12, 10), all, zone).isEmpty(), "пустой день ничего не показывает")
    }

    @Test
    fun pastRemindersStayInTheirDay() {
        val fired = reminder("сработало", "2026-12-08T02:00:00Z", active = false)
        assertEquals(listOf(fired), remindersOn(today, listOf(fired), zone), "иначе история дня выглядела бы пустой")
    }

    @Test
    fun tasksOfDayPutUnfinishedFirstAndOrderByTime() {
        val all = listOf(
            TaskItem("1", "сделано", dueDate = today, dueTime = LocalTime.of(9, 0), done = true, createdAt = Instant.EPOCH, updatedAt = Instant.EPOCH),
            TaskItem("2", "без времени", dueDate = today, createdAt = Instant.EPOCH, updatedAt = Instant.EPOCH),
            TaskItem("3", "в 15:00", dueDate = today, dueTime = LocalTime.of(15, 0), createdAt = Instant.EPOCH, updatedAt = Instant.EPOCH),
            TaskItem("4", "завтра", dueDate = today.plusDays(1), createdAt = Instant.EPOCH, updatedAt = Instant.EPOCH),
        )
        assertEquals(listOf("3", "2", "1"), tasksOn(today, all).map { it.id }, "незакрытые сверху, по времени, сделанное в конце")
    }

    @Test
    fun prefilledDateParsesBackToTheDayClicked() {
        val parser = RuDateTimeParser()
        // Сегодня время не подставляем: без часов напоминание не создать.
        assertEquals(null, prefillWhen(today, today), "на сегодня дату не подсказываем — нужно время")

        val future = prefillWhen(today.plusDays(3), today)!!
        assertEquals(today.plusDays(3), parser.parse(future, today).spec.date, "будущий день разбирается как есть: $future")

        val pastDay = today.minusDays(5)
        val past = prefillWhen(pastDay, today)!!
        assertEquals(pastDay, parser.parse(past, today).spec.date, "прошедший день подписан годом, иначе уехал бы на следующий: $past")
    }

    @Test
    fun barInCellAlwaysHasSomethingUnderIt() {
        val tasks = listOf(
            TaskItem("done", "сделано", dueDate = today.minusDays(2), done = true, createdAt = Instant.EPOCH, updatedAt = Instant.EPOCH),
            TaskItem("open", "не сделано", dueDate = today, createdAt = Instant.EPOCH, updatedAt = Instant.EPOCH),
        )
        val reminders = listOf(
            reminder("сработало", "2026-12-06T02:00:00Z", active = false),
            reminder("впереди", "2026-12-08T02:00:00Z"),
        )
        val marks = dayMarks(tasks, reminders, zone)
        assertTrue(marks.isNotEmpty())
        // Полоска обещает содержимое: под каждым отмеченным днём список дня не пустой.
        marks.keys.forEach { day ->
            val items = remindersOn(day, reminders, zone).size + tasksOn(day, tasks).size
            assertTrue(items > 0, "полоска на $day, а в списке дня пусто")
        }
        assertEquals(1, marks[today.minusDays(2)]?.tasks, "сделанная задача тоже отмечается — она есть в списке дня")
        assertEquals(1, marks[LocalDate.of(2026, 12, 6)]?.reminders, "сработавшее напоминание остаётся в своём дне")
    }
}
