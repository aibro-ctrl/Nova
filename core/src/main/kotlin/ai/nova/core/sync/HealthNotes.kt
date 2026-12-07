package ai.nova.core.sync

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.time.Instant

/**
 * Здоровье едет обычными записями — отдельной таблицы на сервере нет.
 *
 * Журнал здоровья (вода, таблетки, шаги, сон, пульс, вес, давление) хранится локально в своей таблице,
 * но в облако уходит строкой таблицы «заметки»: сервер уже умеет её принимать, ничего настраивать
 * и мигрировать не нужно. Чтобы такая строка не стала заметкой в списке, в её тексте стоит метка
 * [PREFIX] — по ней «заметки» пропускают чужую строку, а здоровье узнаёт свою.
 *
 * Формат текста — одна строка через разделитель: вид, значение, время, подпись. Читается и человеком,
 * если посмотреть в базу, и разбирается без JSON-библиотеки.
 */
object HealthNotes {
    /** Метка строки здоровья. Версия в метке — на случай смены формата. */
    const val PREFIX = "nova:health:1|"

    /** Заголовок строки: так она выглядит, если всё-таки попадёт в чей-то список заметок. */
    const val TITLE = "Здоровье"

    private const val SEP = '|'

    data class Entry(val kind: String, val name: String, val amount: Double, val at: Instant)

    /** Текст строки здоровья: `nova:health:1|steps|8400.0|2026-12-05T07:30:00Z|счётчик телефона`. */
    fun text(entry: Entry): String =
        PREFIX + listOf(entry.kind, entry.amount.toString(), entry.at.toString(), entry.name).joinToString(SEP.toString())

    fun text(kind: String, name: String, amount: Double, at: Instant): String =
        text(Entry(kind, name, amount, at))

    /** Разбор строки; null — это не наша строка (обычная заметка или испорченные данные). */
    fun parse(text: String?): Entry? {
        val raw = text?.trim().orEmpty()
        if (!raw.startsWith(PREFIX)) return null
        val parts = raw.removePrefix(PREFIX).split(SEP)
        if (parts.size < 4) return null
        val kind = parts[0].trim()
        val amount = parts[1].trim().toDoubleOrNull() ?: return null
        val at = runCatching { Instant.parse(parts[2].trim()) }.getOrNull() ?: return null
        // Подпись — всё, что осталось: в ней может встретиться разделитель.
        val name = parts.drop(3).joinToString(SEP.toString()).trim()
        if (kind.isEmpty()) return null
        return Entry(kind, name, amount, at)
    }

    /** Строка синхронизации — это здоровье, а не заметка. */
    fun isHealth(payload: JsonObject): Boolean =
        (payload["content"] as? JsonPrimitive)?.contentOrNull?.startsWith(PREFIX) == true
}
