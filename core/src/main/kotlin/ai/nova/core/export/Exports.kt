package ai.nova.core.export

import ai.nova.core.model.Expense
import ai.nova.core.model.MemoryItem
import ai.nova.core.model.Note
import ai.nova.core.model.NoteKind
import ai.nova.core.model.Reminder
import ai.nova.core.model.TaskItem
import java.time.LocalDate
import java.time.ZoneId

/**
 * Формат выгрузки. Раньше был только CSV для таблиц; теперь рядом Markdown (читать и переносить),
 * ICS (календарь) и JSON (всё сразу, для переноса в другое приложение).
 */
enum class ExportFormat(val ext: String, val mime: String) {
    CSV("csv", "text/csv"),
    MARKDOWN("md", "text/markdown"),
    ICS("ics", "text/calendar"),
    JSON("json", "application/json"),
}

/**
 * Markdown: заметки и идеи одним файлом. Заголовки, теги и даты читаются глазами и открываются
 * в любом редакторе — это выгрузка «для себя», а не для Excel.
 */
object MarkdownExport {
    fun notes(list: List<Note>, zone: ZoneId): String = buildString {
        appendLine("# Заметки Нова")
        appendLine()
        val byKind = list.sortedByDescending { it.createdAt }.groupBy { it.kind }
        for (kind in listOf(NoteKind.NOTE, NoteKind.IDEA)) {
            val items = byKind[kind].orEmpty()
            if (items.isEmpty()) continue
            appendLine("## " + if (kind == NoteKind.IDEA) "Идеи" else "Заметки")
            appendLine()
            for (n in items) {
                appendLine("### ${n.title.ifBlank { "Без названия" }}")
                appendLine()
                appendLine("_${n.createdAt.atZone(zone).toLocalDate()}_" + if (n.tags.isNotEmpty()) " · " + n.tags.joinToString(", ") { "#$it" } else "")
                appendLine()
                if (n.content.isNotBlank()) {
                    appendLine(n.content.trim())
                    appendLine()
                }
            }
        }
    }.trimEnd() + "\n"

    fun tasks(list: List<TaskItem>, today: LocalDate): String = buildString {
        appendLine("# Задачи Нова")
        appendLine()
        val open = list.filter { !it.done }
        val done = list.filter { it.done }
        if (open.isNotEmpty()) {
            appendLine("## Сделать")
            appendLine()
            open.sortedWith(compareBy({ it.dueDate ?: LocalDate.MAX }, { it.dueTime })).forEach { t ->
                val due = t.dueDate?.let { d -> " — до ${d}" + (t.dueTime?.let { time -> " $time" } ?: "") }.orEmpty()
                appendLine("- [ ] ${t.title}$due")
            }
            appendLine()
        }
        if (done.isNotEmpty()) {
            appendLine("## Готово")
            appendLine()
            done.forEach { appendLine("- [x] ${it.title}") }
            appendLine()
        }
    }.trimEnd() + "\n"
}

/**
 * Календарь (ICS): напоминания и задачи со сроком в одном файле — открывается в Google Календаре,
 * Apple Календаре и Outlook. Время пишем в UTC, чтобы файл одинаково понимали все календари.
 */
object IcsExport {
    fun calendar(reminders: List<Reminder>, tasks: List<TaskItem>, now: java.time.Instant, zone: ZoneId): String = buildString {
        appendLine("BEGIN:VCALENDAR")
        appendLine("VERSION:2.0")
        appendLine("PRODID:-//Nova//Nova Assistant//RU")
        appendLine("CALSCALE:GREGORIAN")
        val stamp = format(java.time.Instant.ofEpochSecond(now.epochSecond / 60 * 60))
        reminders.filter { it.active }.forEach { r ->
            appendLine("BEGIN:VEVENT")
            appendLine("UID:nova-reminder-${r.id}@nova.app")
            appendLine("DTSTAMP:$stamp")
            appendLine("DTSTART:${format(r.triggerAt)}")
            appendLine("SUMMARY:${escape(r.text)}")
            appendLine("END:VEVENT")
        }
        tasks.filter { !it.done && it.dueDate != null }.forEach { t ->
            val day = t.dueDate ?: return@forEach
            appendLine("BEGIN:VEVENT")
            appendLine("UID:nova-task-${t.id}@nova.app")
            appendLine("DTSTAMP:$stamp")
            val time = t.dueTime
            if (time == null) {
                // Задача на день: событие на весь день, по стандарту — дата без времени.
                appendLine("DTSTART;VALUE=DATE:${day.toString().replace("-", "")}")
                appendLine("DTEND;VALUE=DATE:${day.plusDays(1).toString().replace("-", "")}")
            } else {
                val at = day.atTime(time).atZone(zone).toInstant()
                appendLine("DTSTART:${format(at)}")
                appendLine("DTEND:${format(at.plusSeconds(1800))}")
            }
            appendLine("SUMMARY:${escape(t.title)}")
            if (t.details.isNotBlank()) appendLine("DESCRIPTION:${escape(t.details)}")
            appendLine("END:VEVENT")
        }
        appendLine("END:VCALENDAR")
    }

    /** 20261205T090000Z — время события в UTC. */
    private fun format(at: java.time.Instant): String =
        java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(java.time.ZoneOffset.UTC).format(at)

    /** По RFC 5545 запятая, точка с запятой, обратная косая черта и перевод строки экранируются. */
    fun escape(text: String): String = text
        .replace("\\", "\\\\")
        .replace(";", "\\;")
        .replace(",", "\\,")
        .replace("\r\n", "\\n")
        .replace("\n", "\\n")
}

/**
 * JSON: всё сразу — заметки, задачи, расходы, напоминания и память. Для переноса в другое
 * приложение и для своих скриптов: структура простая и стабильная.
 */
object JsonExport {
    fun all(
        notes: List<Note>,
        tasks: List<TaskItem>,
        expenses: List<Expense>,
        reminders: List<Reminder>,
        memories: List<MemoryItem>,
        now: java.time.Instant,
    ): String = ai.nova.core.data.NovaJson.encodeToString(
        kotlinx.serialization.json.JsonObject.serializer(),
        kotlinx.serialization.json.buildJsonObject {
            put("format", kotlinx.serialization.json.JsonPrimitive("nova-export-1"))
            put("createdAt", kotlinx.serialization.json.JsonPrimitive(now.toString()))
            put(
                "notes",
                kotlinx.serialization.json.JsonArray(notes.map { n ->
                    kotlinx.serialization.json.buildJsonObject {
                        put("id", kotlinx.serialization.json.JsonPrimitive(n.id))
                        put("kind", kotlinx.serialization.json.JsonPrimitive(n.kind.wire))
                        put("title", kotlinx.serialization.json.JsonPrimitive(n.title))
                        put("content", kotlinx.serialization.json.JsonPrimitive(n.content))
                        put("tags", kotlinx.serialization.json.JsonArray(n.tags.map { kotlinx.serialization.json.JsonPrimitive(it) }))
                        put("createdAt", kotlinx.serialization.json.JsonPrimitive(n.createdAt.toString()))
                    }
                }),
            )
            put(
                "tasks",
                kotlinx.serialization.json.JsonArray(tasks.map { t ->
                    kotlinx.serialization.json.buildJsonObject {
                        put("id", kotlinx.serialization.json.JsonPrimitive(t.id))
                        put("title", kotlinx.serialization.json.JsonPrimitive(t.title))
                        put("details", kotlinx.serialization.json.JsonPrimitive(t.details))
                        put("done", kotlinx.serialization.json.JsonPrimitive(t.done))
                        t.dueDate?.let { put("dueDate", kotlinx.serialization.json.JsonPrimitive(it.toString())) }
                        t.dueTime?.let { put("dueTime", kotlinx.serialization.json.JsonPrimitive(it.toString())) }
                    }
                }),
            )
            put(
                "expenses",
                kotlinx.serialization.json.JsonArray(expenses.map { e ->
                    kotlinx.serialization.json.buildJsonObject {
                        put("id", kotlinx.serialization.json.JsonPrimitive(e.id))
                        put("amountMinor", kotlinx.serialization.json.JsonPrimitive(e.amountMinor))
                        put("currency", kotlinx.serialization.json.JsonPrimitive(e.currency))
                        put("category", kotlinx.serialization.json.JsonPrimitive(e.category))
                        put("description", kotlinx.serialization.json.JsonPrimitive(e.description))
                        put("date", kotlinx.serialization.json.JsonPrimitive(e.occurredOn.toString()))
                    }
                }),
            )
            put(
                "reminders",
                kotlinx.serialization.json.JsonArray(reminders.map { r ->
                    kotlinx.serialization.json.buildJsonObject {
                        put("id", kotlinx.serialization.json.JsonPrimitive(r.id))
                        put("text", kotlinx.serialization.json.JsonPrimitive(r.text))
                        put("triggerAt", kotlinx.serialization.json.JsonPrimitive(r.triggerAt.toString()))
                        put("active", kotlinx.serialization.json.JsonPrimitive(r.active))
                    }
                }),
            )
            put(
                "memories",
                kotlinx.serialization.json.JsonArray(memories.map { m ->
                    kotlinx.serialization.json.buildJsonObject {
                        put("id", kotlinx.serialization.json.JsonPrimitive(m.id))
                        put("content", kotlinx.serialization.json.JsonPrimitive(m.content))
                        put("category", kotlinx.serialization.json.JsonPrimitive(m.category))
                    }
                }),
            )
        },
    )
}

/** Имя файла выгрузки: вид, дата и правильное расширение. */
object ExportFiles {
    fun name(kind: String, format: ExportFormat, today: LocalDate, from: LocalDate? = null, to: LocalDate? = null): String =
        "nova-$kind" + (if (from != null && to != null) "-$from-$to" else "-$today") + "." + format.ext
}
