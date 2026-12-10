package ai.nova.app.ui.screens

import ai.nova.core.model.Recurrence
import ai.nova.core.model.Reminder
import ai.nova.core.model.Routine
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant

class HomeAlertsTest {
    private val now = Instant.parse("2026-12-10T12:00:00Z")

    private fun reminder(
        text: String = "Позвонить маме",
        triggerAt: Instant = now.plusSeconds(3600),
        active: Boolean = true,
        recurrence: Recurrence? = null,
    ) = Reminder(
        id = "r1",
        text = text,
        triggerAt = triggerAt,
        recurrence = recurrence,
        timeZone = "Europe/Moscow",
        active = active,
        lastFiredAt = null,
        createdAt = now,
        updatedAt = now,
    )

    @Test
    fun futureActiveReminderDoesNotLightBell() {
        // Именно из-за этого точка горела постоянно: активное напоминание на будущее — не событие.
        assertEquals(0, dueReminderCount(listOf(reminder()), now))
    }

    @Test
    fun dueReminderLightsBell() {
        assertEquals(1, dueReminderCount(listOf(reminder(triggerAt = now.minusSeconds(60))), now))
    }

    @Test
    fun inactiveReminderDoesNotLightBell() {
        assertEquals(0, dueReminderCount(listOf(reminder(triggerAt = now.minusSeconds(60), active = false)), now))
    }

    @Test
    fun routineScheduleDoesNotLightBell() {
        assertEquals(
            0,
            dueReminderCount(
                listOf(reminder(text = Routine.SCHEDULE_PREFIX + "утро", triggerAt = now.minusSeconds(60))),
                now,
            ),
        )
    }

    @Test
    fun onlyDueRemindersAreCounted() {
        val reminders = listOf(
            reminder("будущее", triggerAt = now.plusSeconds(60)),
            reminder("срок", triggerAt = now.minusSeconds(60)),
            reminder("ещё срок", triggerAt = now.minusSeconds(3600)),
        )
        assertEquals(2, dueReminderCount(reminders, now))
    }
}
