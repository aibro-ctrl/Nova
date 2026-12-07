package ai.nova.app.device

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract
import android.provider.ContactsContract
import androidx.core.content.ContextCompat
import ai.nova.app.AppContainer
import ai.nova.core.assistant.AssistantAction
import ai.nova.core.util.Logger
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * Дни рождения → ежегодные напоминания (накануне вечером и в сам день).
 *
 * Два источника: контакты телефона и календарь. Календарь нужен потому, что дни рождения часто живут
 * только там — их ведёт Google или Samsung, а в контактах даты нет. Один и тот же человек,
 * найденный в обоих местах, добавляется один раз.
 */
object BirthdayImport {
    private const val TAG = "BirthdayImport"

    /** Что нашли: сколько добавлено и из какого источника — чтобы честно сказать об этом. */
    data class Result(
        val imported: Int,
        val fromContacts: Int = 0,
        val fromCalendar: Int = 0,
        val permissionDenied: Boolean = false,
        val calendarSkipped: Boolean = false,
    )

    suspend fun run(context: Context, c: AppContainer): Result {
        // Без доступа к контактам ещё не всё потеряно: календарь — второй источник.
        val contactsAllowed = c.permissions.ensure(Manifest.permission.READ_CONTACTS)
        val calendarAllowed = calendarAllowed(context) || c.permissions.ensure(Manifest.permission.READ_CALENDAR)
        if (!contactsAllowed && !calendarAllowed) return Result(0, permissionDenied = true)

        val fromContacts = if (contactsAllowed) readContacts(context) else emptyList()
        val fromCalendar = if (calendarAllowed) readCalendar(context) else emptyList()
        // Контакты идут первыми: если человек есть и там и там, берём написание из контактов.
        val all = (fromContacts + fromCalendar).distinctBy { BirthdayParse.stem(it.first) }
        if (all.isEmpty()) return Result(0, calendarSkipped = !calendarAllowed)

        // Уже добавленные дни рождения: «День рождения Маша — сегодня!» и «Завтра день рождения Маши».
        val known = c.store.reminders.all()
            .mapNotNull { Regex("""(?:День|день) рождения ([^—–\-]+)""").find(it.text)?.groupValues?.get(1) }
            .map { BirthdayParse.stem(it) }
            .toSet()
        val fresh = all.filter { BirthdayParse.stem(it.first) !in known }
        if (fresh.isEmpty()) return Result(0, calendarSkipped = !calendarAllowed)

        c.executor.execute(fresh.map { (name, m, d) -> AssistantAction.AddBirthday(name, m, d) }, c.engine.context)
        val contactNames = fromContacts.map { BirthdayParse.stem(it.first) }.toSet()
        val fromCal = fresh.count { BirthdayParse.stem(it.first) !in contactNames }
        return Result(
            imported = fresh.size,
            fromContacts = fresh.size - fromCal,
            fromCalendar = fromCal,
            calendarSkipped = !calendarAllowed,
        )
    }

    private fun calendarAllowed(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED

    private fun readContacts(context: Context): List<Triple<String, Int, Int>> {
        val out = ArrayList<Triple<String, Int, Int>>()
        val projection = arrayOf(ContactsContract.Contacts.DISPLAY_NAME, ContactsContract.CommonDataKinds.Event.START_DATE)
        val selection = "${ContactsContract.Data.MIMETYPE} = ? AND ${ContactsContract.CommonDataKinds.Event.TYPE} = ?"
        val args = arrayOf(ContactsContract.CommonDataKinds.Event.CONTENT_ITEM_TYPE, ContactsContract.CommonDataKinds.Event.TYPE_BIRTHDAY.toString())
        runCatching {
            context.contentResolver.query(ContactsContract.Data.CONTENT_URI, projection, selection, args, null)?.use { cur ->
                while (cur.moveToNext()) {
                    val name = cur.getString(0)?.trim().orEmpty()
                    val date = cur.getString(1)?.trim().orEmpty()
                    val md = BirthdayParse.monthDay(date) ?: continue
                    if (name.isNotEmpty()) out += Triple(name, md.first, md.second)
                }
            }
        }.onFailure { Logger.w(TAG, "Не удалось прочитать дни рождения из контактов", it) }
        return out.distinctBy { BirthdayParse.nameKey(it.first) }.take(300)
    }

    /**
     * Дни рождения из календаря: годовые события и всё, что лежит в календаре «Дни рождения».
     * Год берём из месяца и числа — возраст в напоминании не нужен.
     */
    private fun readCalendar(context: Context): List<Triple<String, Int, Int>> {
        val out = ArrayList<Triple<String, Int, Int>>()
        val birthdayCalendars = birthdayCalendarIds(context)
        val yearly = "(${CalendarContract.Events.RRULE} LIKE '%FREQ=YEARLY%')"
        val inBirthdayCalendar = if (birthdayCalendars.isEmpty()) "0" else "${CalendarContract.Events.CALENDAR_ID} IN (${birthdayCalendars.joinToString(",")})"
        val selection = "($yearly OR $inBirthdayCalendar) AND ${CalendarContract.Events.DELETED} = 0"
        val projection = arrayOf(
            CalendarContract.Events.TITLE,
            CalendarContract.Events.DTSTART,
            CalendarContract.Events.ALL_DAY,
            CalendarContract.Events.CALENDAR_ID,
        )
        runCatching {
            context.contentResolver.query(CalendarContract.Events.CONTENT_URI, projection, selection, null, null)?.use { cur ->
                while (cur.moveToNext()) {
                    val title = cur.getString(0)?.trim().orEmpty()
                    if (title.isEmpty()) continue
                    val start = cur.getLong(1)
                    if (start <= 0L) continue
                    val allDay = cur.getInt(2) != 0
                    val calendarId = cur.getLong(3)
                    val looksBirthday = BirthdayParse.BIRTHDAY_TITLE.containsMatchIn(title) || calendarId in birthdayCalendars
                    if (!looksBirthday) continue
                    // День рождения — дата, а не время: у событий «весь день» начало записано в UTC.
                    val date = Instant.ofEpochMilli(start)
                        .atZone(if (allDay) ZoneOffset.UTC else ZoneId.systemDefault())
                        .toLocalDate()
                    val name = BirthdayParse.nameFromTitle(title) ?: continue
                    out += Triple(name, date.monthValue, date.dayOfMonth)
                }
            }
        }.onFailure { Logger.w(TAG, "Не удалось прочитать дни рождения из календаря", it) }
        return out.distinctBy { BirthdayParse.nameKey(it.first) }.take(300)
    }

    /** Календари, целиком посвящённые дням рождения: их события считаем днями рождения и без FREQ=YEARLY. */
    private fun birthdayCalendarIds(context: Context): Set<Long> {
        val ids = HashSet<Long>()
        val projection = arrayOf(
            CalendarContract.Calendars._ID,
            CalendarContract.Calendars.CALENDAR_DISPLAY_NAME,
            CalendarContract.Calendars.ACCOUNT_NAME,
        )
        runCatching {
            context.contentResolver.query(CalendarContract.Calendars.CONTENT_URI, projection, null, null, null)?.use { cur ->
                while (cur.moveToNext()) {
                    val name = (cur.getString(1).orEmpty() + " " + cur.getString(2).orEmpty()).lowercase()
                    if (BirthdayParse.BIRTHDAY_CALENDAR.containsMatchIn(name)) ids += cur.getLong(0)
                }
            }
        }.onFailure { Logger.w(TAG, "Не удалось прочитать список календарей", it) }
        return ids
    }
}

/**
 * Разбор дат и имён — отдельно от чтения контактов и календаря, чтобы это можно было проверить тестом:
 * провайдеры Android в тестах недоступны, а ошибки в разборе строк — самая частая причина «пусто».
 */
internal object BirthdayParse {
    /** Названия календарей, где лежат именно дни рождения. */
    val BIRTHDAY_CALENDAR = Regex("""(?:дн[яи]|день)\s*рожд|birthday|днюх|именин""", RegexOption.IGNORE_CASE)

    /** Заголовок события-дня-рождения: «День рождения Маши», «Маша — день рождения», «🎂 Маша». */
    val BIRTHDAY_TITLE = Regex("""день\s*рожд[\p{L}]*|дн[яи]\s*рожд[\p{L}]*|birthday[\p{L}]*|днюх[\p{L}]*|именин[\p{L}]*|🎂""", RegexOption.IGNORE_CASE)

    /** Ключ сравнения: «Иван Петров (1990)» и «иван петров» — один человек. */
    fun nameKey(raw: String): String = raw.lowercase()
        .replace(Regex("""\(.*?\)"""), " ")
        .replace('ё', 'е')
        .replace(Regex("""[^\p{L}\d ]"""), " ")
        .replace(Regex("""\s+"""), " ")
        .trim()

    /** Основа имени: «Маша» и «Маши» — один человек, а «Иван» и «Иванов» — разные. */
    fun stem(raw: String): String = nameKey(raw)
        .split(' ')
        .joinToString(" ") { word -> word.trimEnd('а', 'я', 'и', 'ы', 'е', 'у', 'ю', 'о') }
        .trim()

    /** Форматы контактов: 1990-05-05, --05-05, 05.05.1990. Возвращает месяц и день. */
    fun monthDay(date: String): Pair<Int, Int>? {
        val iso = Regex("""(?:\d{4}|-)-(\d{1,2})-(\d{1,2})""").find(date)?.let { it.groupValues[1].toInt() to it.groupValues[2].toInt() }
        val dotted = Regex("""(\d{1,2})\.(\d{1,2})(?:\.\d{2,4})?""").find(date)?.let { it.groupValues[2].toInt() to it.groupValues[1].toInt() }
        val md = iso ?: dotted ?: return null
        return md.takeIf { it.first in 1..12 && it.second in 1..31 }
    }

    /** Кто именно: из заголовка убираем всё, кроме имени. */
    fun nameFromTitle(title: String): String? {
        var t = title.replace("🎂", " ")
        t = BIRTHDAY_TITLE.replace(t, " ")
        t = t.replace(Regex("""\(.*?\)"""), " ")
        t = t.replace(Regex("""(?i)\b(?:день|дня|дни|рождения|рожд|birthday)\b"""), " ")
        t = t.replace(Regex("""(?i)^\s*(?:у|для|от)\s+"""), " ")
        // Притяжательная форма: «Anna's birthday» → «Anna».
        t = t.replace(Regex("""['’]s\b""", RegexOption.IGNORE_CASE), " ")
        t = t.replace(Regex("""\s*[—–\-:]\s*"""), " ")
        val cleaned = t.replace(Regex("""[^\p{L} .'\-]"""), " ").replace(Regex("""\s+"""), " ").trim()
        if (cleaned.length < 2) return null
        return cleaned.take(60).replaceFirstChar { it.uppercase() }
    }
}
