package ai.nova.app.device

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Разбор дней рождения: даты из контактов, заголовки календарных событий и склейка имён. */
class BirthdayParseTest {

    @Test fun contactDatesInEveryFormat() {
        assertEquals(5 to 5, BirthdayParse.monthDay("1990-05-05"))
        assertEquals(5 to 5, BirthdayParse.monthDay("--05-05"))
        assertEquals(12 to 31, BirthdayParse.monthDay("31.12.1987"))
        assertEquals(3 to 7, BirthdayParse.monthDay("7.3"))
        assertNull(BirthdayParse.monthDay(""))
        assertNull(BirthdayParse.monthDay("13.45"))
    }

    @Test fun namesFromCalendarTitles() {
        // Имя сохраняем как в календаре: «День рождения Маши» и читается правильно.
        assertEquals("Маши", BirthdayParse.nameFromTitle("День рождения Маши"))
        assertEquals("Маша", BirthdayParse.nameFromTitle("Маша — день рождения"))
        assertEquals("Маша", BirthdayParse.nameFromTitle("🎂 Маша"))
        assertEquals("Иван Петров", BirthdayParse.nameFromTitle("День рождения Иван Петров (1990)"))
        assertEquals("Anna", BirthdayParse.nameFromTitle("Anna's birthday"))
        assertNull(BirthdayParse.nameFromTitle("День рождения"))
    }

    @Test fun birthdayCalendarsAreRecognised() {
        assertTrue(BirthdayParse.BIRTHDAY_CALENDAR.containsMatchIn("Дни рождения"))
        assertTrue(BirthdayParse.BIRTHDAY_CALENDAR.containsMatchIn("Birthdays"))
        assertTrue(BirthdayParse.BIRTHDAY_CALENDAR.containsMatchIn("День рождения"))
        assertFalse(BirthdayParse.BIRTHDAY_CALENDAR.containsMatchIn("Работа"))
    }

    @Test fun contactAndCalendarFindTheSamePersonOnce() {
        val contacts = listOf(Triple("Маша", 5, 5))
        val calendar = listOf(Triple("Маши", 5, 5), Triple("Петя", 7, 8))
        val merged = (contacts + calendar).distinctBy { BirthdayParse.stem(it.first) }
        assertEquals(listOf("Маша", "Петя"), merged.map { it.first })
    }

    @Test fun samePersonIsNotAddedTwice() {
        // Напоминание хранит винительный падеж, календарь — именительный.
        assertEquals(BirthdayParse.stem("Маши"), BirthdayParse.stem("Маша"))
        assertEquals(BirthdayParse.stem("Иван Петров (1990)"), BirthdayParse.stem("Иван Петров"))
        // Разные люди с похожими именами остаются разными.
        assertTrue(BirthdayParse.stem("Иван") != BirthdayParse.stem("Иванов"))
        assertTrue(BirthdayParse.stem("Аня") != BirthdayParse.stem("Анна"))
    }
}
