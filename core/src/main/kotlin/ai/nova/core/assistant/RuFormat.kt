package ai.nova.core.assistant

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Форматирование дат и времени по-русски для ответов ассистента. */
object RuFormat {
    private val ru = Locale.forLanguageTag("ru")
    /** Месяц в родительном падеже задан списком: данные локали в некоторых прошивках дают «20 ноябрь». */
    private val MONTHS_GEN = listOf("января", "февраля", "марта", "апреля", "мая", "июня", "июля", "августа", "сентября", "октября", "ноября", "декабря")

    fun dayMonth(date: LocalDate): String = "${date.dayOfMonth} ${MONTHS_GEN[date.monthValue - 1]}"

    fun dayMonthYear(date: LocalDate): String = "${dayMonth(date)} ${date.year}"

    private val weekday = DateTimeFormatter.ofPattern("EEEE", ru)

    fun date(date: LocalDate, today: LocalDate): String = when (date) {
        today -> "сегодня"
        today.plusDays(1) -> "завтра"
        today.plusDays(2) -> "послезавтра"
        today.minusDays(1) -> "вчера"
        else -> when {
            date.isAfter(today) && date.isBefore(today.plusDays(7)) -> "${weekdayAcc(date)}, ${dayMonth(date)}"
            date.year == today.year -> dayMonth(date)
            else -> dayMonthYear(date)
        }
    }

    /** «завтра, 26 сентября» — относительное слово и точная дата, чтобы не было сомнений. */
    fun dateFull(date: LocalDate, today: LocalDate): String {
        val rel = date(date, today)
        return if (rel in setOf("сегодня", "завтра", "послезавтра", "вчера")) "$rel, ${dayMonth(date)}" else rel
    }

    fun time(t: LocalTime): String = "%02d:%02d".format(t.hour, t.minute)

    /** «7 декабря, 15:15» — дата и время записи. Месяц берём из списка: локаль прошивки даёт «7 декабрь». */
    fun stamp(instant: Instant, zone: ZoneId, now: LocalDate): String {
        val z = instant.atZone(zone)
        val day = if (z.year == now.year) dayMonth(z.toLocalDate()) else dayMonthYear(z.toLocalDate())
        return "$day, ${time(z.toLocalTime())}"
    }

    fun dateTime(instant: Instant, zone: ZoneId, now: Instant): String {
        val z = instant.atZone(zone)
        val today = now.atZone(zone).toLocalDate()
        return "${date(z.toLocalDate(), today)} в ${time(z.toLocalTime())}"
    }

    /** День недели словами: «в среду» — так его называют в ответах и заголовках. */
    fun weekday(date: LocalDate): String = weekdayAcc(date)

    private val SHORT_WEEKDAYS = listOf("пн", "вт", "ср", "чт", "пт", "сб", "вс")

    /** День недели для подписей под графиком: «пн», «вт», … — коротко, чтобы влезало 30 дней. */
    fun weekdayShort(date: LocalDate): String = SHORT_WEEKDAYS[date.dayOfWeek.value - 1]

    private fun weekdayAcc(date: LocalDate): String = when (weekday.format(date)) {
        "среда" -> "в среду"; "пятница" -> "в пятницу"; "суббота" -> "в субботу"
        "понедельник" -> "в понедельник"; "вторник" -> "во вторник"; "четверг" -> "в четверг"; "воскресенье" -> "в воскресенье"
        else -> weekday.format(date)
    }

    fun quote(s: String): String = "«${s.trim().take(80)}»"

    /** Форма слова для числа: plural(1, "задача", "задачи", "задач") → «задача»; 2 → «задачи»; 5 → «задач». */
    // Сами правила — в модели ([ai.nova.core.model.RuPlural]): ими пользуется и текст повторений.
    fun plural(n: Long, one: String, few: String, many: String): String =
        ai.nova.core.model.RuPlural.plural(n, one, few, many)

    fun plural(n: Int, one: String, few: String, many: String): String = plural(n.toLong(), one, few, many)

    /** «5 задач», «1 задача», «22 задачи». */
    fun count(n: Int, one: String, few: String, many: String): String = "$n ${plural(n, one, few, many)}"

    /** Опоздание словами: «5 минут», «1 час 20 минут». Общее для телефона и компьютера. */
    fun delay(d: java.time.Duration): String {
        val minutes = d.toMinutes().coerceAtLeast(0)
        val hours = minutes / 60
        val rest = (minutes % 60).toInt()
        return when {
            hours == 0L -> count(minutes.toInt(), "минуту", "минуты", "минут")
            rest == 0 -> count(hours.toInt(), "час", "часа", "часов")
            else -> count(hours.toInt(), "час", "часа", "часов") + " " + count(rest, "минуту", "минуты", "минут")
        }
    }
}
