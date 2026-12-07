package ai.nova.core.assistant

import ai.nova.core.TestEnv
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * «Отмени» и «верни как было»: откат последнего изменения Новы.
 * Отличается от «удали последнее» — не удаляет выбранную запись по описанию и не спрашивает подтверждения.
 */
class UndoTest {

    @Test fun createdNoteIsUndone() = runTest {
        val e = TestEnv()
        e.settings = AssistantSettings(useAI = false)
        e.engine.handle("запиши заметку про отпуск: море в июле")
        assertEquals(1, e.store.notes.all().size, "заметка создана")

        val text = e.engine.handle("верни").text
        assertTrue(e.store.notes.all().isEmpty(), "отмена убрала созданную заметку: $text")
        assertTrue(text.contains("Отменила"), text)
    }

    @Test fun createdTaskIsUndone() = runTest {
        val e = TestEnv()
        e.settings = AssistantSettings(useAI = false)
        e.engine.handle("добавь задачу купить хлеб")
        assertEquals(1, e.store.tasks.all().size)

        e.engine.handle("откати")
        assertTrue(e.store.tasks.all().isEmpty(), "задача удалена отменой")
    }

    @Test fun completedTaskGoesBackToWork() = runTest {
        val e = TestEnv()
        e.settings = AssistantSettings(useAI = false)
        e.engine.handle("добавь задачу купить хлеб")
        e.engine.handle("отметь задачу купить хлеб выполненной")
        assertTrue(e.store.tasks.all().single().done, "задача выполнена")

        val text = e.engine.handle("верни").text
        assertFalse(e.store.tasks.all().single().done, "задача снова в работе: $text")
        assertTrue(e.store.tasks.all().isNotEmpty(), "задача не удалена, а возвращена")
    }

    @Test fun undoAfterUndoWalksBack() = runTest {
        val e = TestEnv()
        e.settings = AssistantSettings(useAI = false)
        e.engine.handle("запиши заметку первая")
        e.engine.handle("запиши заметку вторая")

        e.engine.handle("верни")
        assertEquals(listOf("Первая"), e.store.notes.all().map { it.title }, "отменилась последняя запись")

        e.engine.handle("верни")
        assertTrue(e.store.notes.all().isEmpty(), "отменилась и предыдущая")
    }

    @Test fun nothingToUndoIsSaidHonestly() = runTest {
        val e = TestEnv()
        e.settings = AssistantSettings(useAI = false)
        val text = e.engine.handle("верни").text
        assertTrue(text.contains("нечего возвращать"), text)
    }

    @Test fun deleteLastPrefersUndoingTheStatus() = runTest {
        // «Отмени последнее» сразу после отметки «сделано» — это возврат статуса, а не удаление задачи.
        val e = TestEnv()
        e.settings = AssistantSettings(useAI = false)
        e.engine.handle("добавь задачу купить хлеб")
        e.engine.handle("отметь задачу купить хлеб выполненной")

        e.engine.handle("отмени последнее")
        assertFalse(e.store.tasks.all().single().done, "задача вернулась в работу, а не удалилась")
    }

    @Test fun journalForgetsOldChanges() = runTest {
        val journal = ActionJournal(limit = 2)
        journal.record(ActionJournal.Created(ai.nova.core.model.RecordType.NOTE, "1", "первая"))
        journal.record(ActionJournal.Created(ai.nova.core.model.RecordType.NOTE, "2", "вторая"))
        journal.record(ActionJournal.Created(ai.nova.core.model.RecordType.NOTE, "3", "третья"))

        assertEquals(2, journal.size())
        assertEquals("3", journal.pop()?.id)
        assertEquals("2", journal.pop()?.id)
        assertEquals(null, journal.pop(), "старое изменение уже не вернуть")
    }

    @Test fun aiUndoMapsToUndoActionNotDelete() {
        val plan = ActionParser(java.time.Instant.parse("2026-09-25T09:00:00Z"), java.time.ZoneId.of("Europe/Moscow"))
            .parse("""{"reply":"Верну.","actions":[{"type":"undo"}]}""")
        assertTrue(plan.actions.single() is AssistantAction.UndoLast, "undo — это откат, а не удаление")
    }

    @Test fun deletedNoteComesBackWithContent() = runTest {
        val e = TestEnv()
        e.settings = AssistantSettings(useAI = false)
        e.engine.handle("запиши заметку отпуск: море в июле")
        val before = e.store.notes.all().single()
        e.engine.handle("удали заметку отпуск")
        e.engine.handle("да")
        assertTrue(e.store.notes.all().isEmpty(), "после подтверждения заметка удалена")

        val text = e.engine.handle("верни").text
        val restored = e.store.notes.all().single()
        assertEquals(before.title, restored.title, "заголовок вернулся")
        assertEquals(before.content, restored.content, "содержимое вернулось целиком")
        assertTrue(text.contains("Вернула"), text)
    }

    @Test fun deletedTaskComesBackInWork() = runTest {
        val e = TestEnv()
        e.settings = AssistantSettings(useAI = false)
        e.engine.handle("добавь задачу купить хлеб завтра")
        e.engine.handle("удали задачу купить хлеб")
        e.engine.handle("да")
        assertTrue(e.store.tasks.all().isEmpty())

        e.engine.handle("верни")
        val task = e.store.tasks.all().single()
        assertEquals("Купить хлеб", task.title)
        assertFalse(task.done, "возвращённая задача снова в работе")
        assertEquals(java.time.LocalDate.of(2026, 9, 26), task.dueDate, "срок сохранён")
    }

    @Test fun cancelledReminderIsUndone() = runTest {
        val e = TestEnv()
        e.settings = AssistantSettings(useAI = false)
        e.engine.handle("напомни в 7:50 достать мясо")
        e.engine.handle("отмени напоминание достать мясо")
        e.engine.handle("да")
        assertTrue(e.store.reminders.active().isEmpty(), "напоминание отменено")

        val text = e.engine.handle("верни").text
        assertEquals(listOf("Достать мясо"), e.store.reminders.active().map { it.text }, text)
    }

    @Test fun deletedNoteIsNotResurrectedTwice() = runTest {
        val e = TestEnv()
        e.settings = AssistantSettings(useAI = false)
        e.engine.handle("запиши заметку отпуск: море")
        e.engine.handle("удали заметку отпуск")
        e.engine.handle("да")
        e.engine.handle("верни")
        assertTrue(e.engine.handle("верни").text.contains("нечего возвращать"), "журнал не отдаёт удаление дважды")
        assertEquals(1, e.store.notes.all().size)
    }

    @Test fun editedNoteGoesBackToPreviousText() = runTest {
        val e = TestEnv()
        e.settings = AssistantSettings(useAI = false)
        e.engine.handle("запиши заметку дача: поехать на дачу")
        val note = e.store.notes.all().single()
        // Правки приходят от AI: локальный разбор заметки не меняет, поэтому действие выполняем напрямую.
        e.executor.execute(
            listOf(AssistantAction.UpdateNote(TargetRef(null, "дача", setOf(ai.nova.core.model.RecordType.NOTE)), null, "поехать на море")),
            ConversationContext(e.time),
        )
        assertTrue(e.store.notes.all().single().content.contains("море"), "правка применена")

        val text = e.engine.handle("верни").text
        val back = e.store.notes.all().single()
        assertEquals(note.title, back.title, "заголовок вернулся: $text")
        assertEquals(note.content, back.content, "текст вернулся")
        assertTrue(!back.content.contains("море"), "правка отменена: ${back.content}")
    }

    @Test fun appendedTextIsUndone() = runTest {
        val e = TestEnv()
        e.settings = AssistantSettings(useAI = false)
        e.engine.handle("запиши заметку покупки: молоко")
        e.engine.handle("добавь хлеб в заметку покупки")
        assertTrue(e.store.notes.all().single().content.contains("хлеб"), "дописано")

        val text = e.engine.handle("верни").text
        val back = e.store.notes.all().single()
        assertEquals("Покупки: молоко", back.title, "запись та же: $text")
        assertTrue(!back.content.contains("хлеб"), "дописанное убрано: ${back.content}")
    }
}
