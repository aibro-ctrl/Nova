package ai.nova.core

import ai.nova.core.assistant.AssistantAction
import ai.nova.core.assistant.AssistantSettings
import ai.nova.core.assistant.ConversationContext
import ai.nova.core.assistant.TaskReminders
import ai.nova.core.data.LocalStore
import ai.nova.core.db.NovaDatabase
import ai.nova.core.health.BriefBlocks
import ai.nova.core.health.Habits
import ai.nova.core.health.Vitals
import ai.nova.core.model.Recurrence
import ai.nova.core.sync.FakeSupabase
import ai.nova.core.sync.SyncEngine
import ai.nova.core.util.FixedTimeSource
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Исправления по итогам полного аудита: свежесть здоровья, напоминания, сводки и повторные сценарии. */
class AuditFixesTest {

    @Test fun daySummaryDoesNotShowMissedRemindersWhenBlockDisabled() = runTest {
        val e = TestEnv()
        val h = Habits(e.store.habits, e.time)
        val onlyTasks = h.daySummaryText(1, null, setOf(BriefBlocks.TASKS), missed = 2)
        assertTrue(onlyTasks.contains("Закрыто задач"), onlyTasks)
        assertFalse(onlyTasks.contains("Не подтверждено"), onlyTasks)

        // Всё выключено — сводки нет вовсе, даже если напоминания не подтверждены.
        assertEquals("", h.daySummaryText(0, null, emptySet(), missed = 2))
        // Включённый блок напоминаний по-прежнему говорит о них.
        val withReminders = h.daySummaryText(0, null, setOf(BriefBlocks.REMINDERS), missed = 2)
        assertTrue(withReminders.contains("Не подтверждено напоминаний: 2"), withReminders)
    }

    @Test fun healthIsRefreshedBeforePhrasesAboutHealthAndSummaries() = runTest {
        var refreshes = 0
        val e = TestEnv(healthRefresh = { refreshes++ }).apply { settings = AssistantSettings(useAI = false) }

        e.engine.handle("сколько я прошёл шагов")
        assertEquals(1, refreshes, "вопрос о шагах должен сначала обновить здоровье")

        refreshes = 0
        e.engine.handle("какой у меня пульс")
        assertEquals(1, refreshes, "вопрос о пульсе тоже обновляет здоровье")

        refreshes = 0
        e.engine.handle("итоги дня")
        assertEquals(1, refreshes, "итоги дня читают журнал после обновления")

        refreshes = 0
        e.engine.handle("итоги недели")
        assertEquals(1, refreshes, "итоги недели читают журнал после обновления")

        refreshes = 0
        e.engine.handle("привет")
        assertEquals(0, refreshes, "обычная реплика не трогает Health Connect")
    }

    @Test fun putDayWithSameValueDoesNotMarkRowDirty() = runTest {
        val time = FixedTimeSource(Instant.parse("2026-12-05T09:00:00Z"), ZoneId.of("Europe/Moscow"))
        fun device(): LocalStore =
            LocalStore(JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { NovaDatabase.Schema.create(it) }, time, Dispatchers.Unconfined)
        val server = FakeSupabase()
        val phone = device()
        val from = time.today().atStartOfDay(time.zone()).toInstant()

        val first = assertNotNull(phone.habits.putDay(Vitals.STEPS, "счётчик телефона", 4_072.0, from, time.now()))
        SyncEngine(phone, server.remoteFor("user-a"), userId = { "user-a" }).sync()
        assertTrue(phone.habits.dirtyRows().isEmpty(), "после синхронизации строка чистая")

        val again = assertNotNull(phone.habits.putDay(Vitals.STEPS, "счётчик телефона", 4_072.0, from, time.now()))
        assertEquals(first.id, again.id)
        assertTrue(phone.habits.dirtyRows().isEmpty(), "та же цифра за день не должна снова уходить в синхронизацию")

        phone.habits.putDay(Vitals.STEPS, "счётчик телефона", 4_100.0, from, time.now())
        assertEquals(1, phone.habits.dirtyRows().size, "изменившаяся цифра сохраняется и уезжает в облако")
    }

    @Test fun reschedulingTaskIntoPastCancelsItsReminder() = runTest {
        val e = TestEnv()
        val today = e.time.today()
        val task = e.store.tasks.create("Созвон", "", today, LocalTime.of(19, 0))
        val reminder = assertNotNull(
            TaskReminders.schedule(task, e.store.reminders, e.scheduler, e.time.zone(), e.time.now()),
        )
        assertEquals(1, e.store.reminders.all().size)

        val past = e.store.tasks.update(task.copy(dueDate = today.minusDays(1)))
        assertNull(TaskReminders.schedule(past, e.store.reminders, e.scheduler, e.time.zone(), e.time.now()))
        assertTrue(e.store.reminders.active().isEmpty(), "старое напоминание не должно остаться активным")
        assertTrue(reminder.id in e.scheduler.cancelled, "будильник старого напоминания отменён")
    }

    @Test fun looksRelatedRecognisesHealthPhrases() {
        assertTrue(Vitals.looksRelated("сколько я прошёл сегодня"))
        assertTrue(Vitals.looksRelated("какой у меня пульс?"))
        assertTrue(Vitals.looksRelated("как мой сон за неделю"))
        assertTrue(Vitals.looksRelated("покажи давление"))
        assertTrue(Vitals.looksRelated("сколько осталось до цели по шагам"))
        assertFalse(Vitals.looksRelated("включи радио"))
        assertFalse(Vitals.looksRelated("напомни позвонить маме в 19:00"))
    }

    @Test fun resavingRoutineWithoutScheduleRemovesOldReminder() = runTest {
        val e = TestEnv().apply { settings = AssistantSettings(useAI = false) }
        val ctx = ConversationContext(e.time)
        val trigger = "Доброе утро"
        val rule = Recurrence(Recurrence.Frequency.DAILY, time = LocalTime.of(8, 0))
        e.executor.execute(
            listOf(AssistantAction.CreateRoutine(trigger, listOf("включи радио"), rule)),
            ctx,
        )
        assertEquals(1, e.store.reminders.all().size, "расписание сценария создано")

        e.executor.execute(
            listOf(AssistantAction.CreateRoutine(trigger, listOf("включи радио"), null)),
            ctx,
        )
        assertTrue(e.store.reminders.all().isEmpty(), "сценарий без повтора не оставляет старое расписание")
    }
}
