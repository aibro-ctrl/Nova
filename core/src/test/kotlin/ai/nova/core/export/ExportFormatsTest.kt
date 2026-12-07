package ai.nova.core.export

import ai.nova.core.TestEnv
import ai.nova.core.assistant.AssistantAction
import ai.nova.core.assistant.AssistantSettings
import ai.nova.core.assistant.PersonalCommands
import ai.nova.core.model.NoteKind
import kotlinx.coroutines.test.runTest
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Выгрузка: таблица остаётся, но рядом появились читаемый текст (Markdown), календарь (ICS)
 * и JSON со всеми данными. Проверяем и содержимое файлов, и то, что фраза приводит к нужному формату.
 */
class ExportFormatsTest {
    private val now: Instant = Instant.parse("2026-09-25T09:00:00Z")
    private fun phrase(text: String) = PersonalCommands.parse(text, text, LocalDate.of(2026, 9, 25))

    @Test fun voicePicksTheFormat() {
        assertEquals(ExportFormat.MARKDOWN, (phrase("выгрузи заметки в markdown") as AssistantAction.Export).format)
        assertEquals(ExportFormat.MARKDOWN, (phrase("сохрани идеи как md") as AssistantAction.Export).format)
        assertEquals(ExportFormat.MARKDOWN, (phrase("выгрузи заметки текстом") as AssistantAction.Export).format, "«текстом» — это markdown")
        assertEquals(ExportFormat.ICS, (phrase("выгрузи календарь") as AssistantAction.Export).format)
        assertEquals(ExportFormat.ICS, (phrase("экспортируй напоминания в ics") as AssistantAction.Export).format)
        assertEquals(ExportFormat.JSON, (phrase("выгрузи все данные в json") as AssistantAction.Export).format)
        // Старое поведение не сломалось: таблица по-прежнему CSV.
        assertEquals(ExportFormat.CSV, (phrase("выгрузи расходы в таблицу") as AssistantAction.Export).format)
    }

    @Test fun markdownIsReadable() = runTest {
        val e = TestEnv()
        e.store.notes.create(NoteKind.NOTE, "Рецепт борща", "Свёкла, капуста, мясо", listOf("еда"))
        e.store.notes.create(NoteKind.IDEA, "Приложение для холодильника", "учёт продуктов", emptyList())
        val md = MarkdownExport.notes(e.store.notes.all(), e.time.zone())

        assertTrue(md.startsWith("# Заметки Нова"), md)
        assertTrue(md.contains("## Заметки") && md.contains("## Идеи"), md)
        assertTrue(md.contains("### Рецепт борща"), md)
        assertTrue(md.contains("#еда"), md)
        assertTrue(md.contains("Свёкла, капуста, мясо"), md)
    }

    @Test fun markdownTasksSplitByState() = runTest {
        val e = TestEnv()
        val a = e.store.tasks.create("Купить хлеб", dueDate = LocalDate.of(2026, 9, 26), dueTime = LocalTime.of(18, 0))
        e.store.tasks.create("Позвонить в банк")
        e.store.tasks.setDone(a.id, true)

        val md = MarkdownExport.tasks(e.store.tasks.all(), LocalDate.of(2026, 9, 25))
        assertTrue(md.contains("- [x] Купить хлеб"), md)
        assertTrue(md.contains("- [ ] Позвонить в банк"), md)
    }

    @Test fun calendarHoldsRemindersAndDatedTasks() = runTest {
        val e = TestEnv()
        val zone = e.time.zone()
        e.store.reminders.create("Выпить таблетку", Instant.parse("2026-09-25T06:00:00Z"), null, zone.id)
        e.store.tasks.create("Сдать отчёт", dueDate = LocalDate.of(2026, 9, 30))
        e.store.tasks.create("Созвон", dueDate = LocalDate.of(2026, 9, 30), dueTime = LocalTime.of(15, 0))

        val ics = IcsExport.calendar(e.store.reminders.all(), e.store.tasks.all(), now, zone)
        assertTrue(ics.startsWith("BEGIN:VCALENDAR"), ics)
        assertTrue(ics.contains("DTSTART:20260925T060000Z"), "напоминание в UTC: $ics")
        assertTrue(ics.contains("DTSTART;VALUE=DATE:20260930"), "задача на день — событие на весь день: $ics")
        assertTrue(ics.contains("DTSTART:20260930T120000Z"), "задача со временем — в UTC (15:00 МСК): $ics")
        assertEquals(3, Regex("BEGIN:VEVENT").findAll(ics).count())
        assertTrue(ics.trimEnd().endsWith("END:VCALENDAR"))
    }

    @Test fun calendarEscapesSpecialCharacters() {
        assertEquals("Молоко\\, хлеб", IcsExport.escape("Молоко, хлеб"))
        assertEquals("а\\;б", IcsExport.escape("а;б"))
        assertEquals("строка\\nвторая", IcsExport.escape("строка\nвторая"))
    }

    @Test fun jsonHoldsEverything() = runTest {
        val e = TestEnv()
        e.store.notes.create(NoteKind.NOTE, "Заметка", "текст", emptyList())
        e.store.tasks.create("Задача")
        e.store.expenses.create(12_300, "RUB", "Кафе", "кофе", LocalDate.of(2026, 9, 25))
        e.store.reminders.create("Позвонить", Instant.parse("2026-09-26T09:00:00Z"), null, e.time.zone().id)
        e.store.memories.create("не ем сладкое", "food")

        val json = JsonExport.all(
            e.store.notes.all(), e.store.tasks.all(), e.store.expenses.all(), e.store.reminders.all(), e.store.memories.all(), now,
        )
        val obj = ai.nova.core.data.NovaJson.parseToJsonElement(json) as kotlinx.serialization.json.JsonObject
        assertEquals("nova-export-1", (obj["format"] as kotlinx.serialization.json.JsonPrimitive).content)
        for (key in listOf("notes", "tasks", "expenses", "reminders", "memories")) {
            assertEquals(1, (obj[key] as kotlinx.serialization.json.JsonArray).size, key)
        }
    }

    @Test fun fileNameFollowsFormat() {
        assertEquals("nova-notes-2026-09-25.md", ExportFiles.name("notes", ExportFormat.MARKDOWN, LocalDate.of(2026, 9, 25)))
        assertEquals("nova-calendar-2026-09-25.ics", ExportFiles.name("calendar", ExportFormat.ICS, LocalDate.of(2026, 9, 25)))
        assertEquals(
            "nova-expenses-2026-08-01-2026-08-31.csv",
            ExportFiles.name("expenses", ExportFormat.CSV, LocalDate.of(2026, 9, 25), LocalDate.of(2026, 8, 1), LocalDate.of(2026, 8, 31)),
        )
    }

    @Test fun emptyExportSaysHonestly() = runTest {
        val e = TestEnv()
        e.settings = AssistantSettings(useAI = false)
        val text = e.engine.handle("выгрузи заметки в markdown").text
        assertTrue(text.startsWith("Выгружать нечего"), text)
    }
}
