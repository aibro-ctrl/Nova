package ai.nova.core.personal

import ai.nova.core.TestEnv
import ai.nova.core.review.ReviewSection
import ai.nova.core.skills.SkillCommand
import ai.nova.core.skills.SkillHost
import ai.nova.core.skills.SkillPhrases
import ai.nova.core.skills.Skills
import kotlinx.coroutines.test.runTest
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class UserProfileTest {

    private val today = LocalDate.of(2026, 12, 8)

    @Test fun birthdayWithoutYearKnowsNoAge() {
        val b = Birthday(5, 5)
        assertNull(b.age(today))
        assertEquals("5 мая", b.text())
        assertEquals("--05-05", b.iso())
        assertEquals(b, Birthday.fromIso("--05-05"))
    }

    @Test fun birthdayCountsAgeAfterTheDate() {
        val b = Birthday(5, 5, 1990)
        assertEquals(36, b.age(today))
        // До дня рождения в этом году возраст на год меньше.
        assertEquals(35, Birthday(20, 12, 1990).age(today))
        assertEquals("5 мая 1990", b.text())
        assertEquals(b, Birthday.fromIso("1990-05-05"))
    }

    @Test fun wordsAndIsoAreUnderstood() {
        assertEquals(Birthday(5, 5, 1990), Birthday.parse("5 мая 1990"))
        assertEquals(Birthday(5, 5), Birthday.parse("5 мая"))
        assertEquals(Birthday(12, 3, 1985), Birthday.parse("12 марта 1985"))
        assertEquals(Birthday(1, 1), Birthday.parse("1 января"))
        assertEquals(Birthday(31, 12, 2000), Birthday.parse("31 декабря 2000"))
        // Не дата — не выдумываем.
        assertNull(Birthday.parse("30 февраля"))
        assertNull(Birthday.parse("скоро"))
        assertNull(Birthday.parse("март"))
    }

    @Test fun profileTellsOnlyWhatIsFilled() {
        val empty = UserProfile()
        assertTrue(empty.isEmpty)
        assertEquals(emptyList(), empty.facts(today))
        val full = UserProfile(name = "Аня", city = "Казань", birthday = Birthday(5, 5, 1990))
        assertEquals(
            listOf("Имя: Аня", "Город: Казань", "День рождения: 5 мая 1990, возраст 36"),
            full.facts(today),
        )
        // Возраст без даты рождения — отдельной строкой; когда есть дата, возраст считается из неё.
        assertEquals(listOf("Возраст: 30"), UserProfile(ageYears = 30).facts(today))
        assertEquals(30, UserProfile(birthday = Birthday(5, 5, 1996), ageYears = 30).age(today))
    }

    @Test fun filledFieldsAreNeverOverwritten() {
        val mine = UserProfile(name = "Аня", city = "")
        val fromMemory = UserProfile(name = "Анна", city = "Казань")
        assertEquals(UserProfile(name = "Аня", city = "Казань"), mine.fillFrom(fromMemory))
    }

    @Test fun memoryRecordsBecomeProfile() {
        val found = ProfilePrefill.fromMemory(
            listOf(
                "m1" to "Меня зовут Аня",
                "m2" to "Я живу в Казани",
                "m3" to "Мой день рождения 5 мая 1990",
                "m5" to "Люблю кофе",
            ),
        )
        assertEquals("Аня", found.profile.name)
        assertEquals("Казань", found.profile.city)
        assertEquals(Birthday(5, 5, 1990), found.profile.birthday)
        // Записи, из которых профиль заполнен, стали дублем; вкусы в памяти остаются.
        assertEquals(listOf("m1", "m2", "m3"), found.usedMemoryIds)
    }

    @Test fun ageFromMemoryWhenBirthdayUnknown() {
        val found = ProfilePrefill.fromMemory(listOf("m1" to "Мне 30 лет"))
        assertEquals(30, found.profile.ageYears)
        assertEquals(listOf("m1"), found.usedMemoryIds)
    }

    /** «День рождения мамы 5 мая» — это про маму, а не про человека: в профиль не попадает. */
    @Test fun birthdaysOfOtherPeopleStayOutOfProfile() {
        assertTrue(ProfilePrefill.parseOne("У мамы день рождения 5 мая").isEmpty)
    }

    @Test fun phrasesGoToSkillsNotMemory() {
        val cmds = listOf(
            "мой день рождения 5 мая 1990" to SkillCommand.SetBirthday(Birthday(5, 5, 1990)),
            "запомни, что я родилась 12 марта" to SkillCommand.SetBirthday(Birthday(12, 3)),
            "мне 35 лет" to SkillCommand.SetAge(35),
            "сколько мне лет" to SkillCommand.AskAge,
            "когда у меня день рождения" to SkillCommand.AskAge,
        )
        cmds.forEach { (phrase, expected) ->
            assertEquals(expected, SkillPhrases.parse(phrase, today), phrase)
        }
    }

    /** «Итоги недели» собираются только из выбранных разделов — тем же кодом на телефоне и на ПК. */
    @Test fun weeklyReviewShowsOnlyChosenSections() = runTest {
        val env = TestEnv()
        val today = env.time.today()
        env.store.expenses.create(50_000, "RUB", "Продукты", "", today)
        env.settings = env.settings.copy(reviewSections = setOf(ReviewSection.TASKS))
        val tasksOnly = env.engine.weeklySummary()
        assertFalse(tasksOnly.contains("Потрачено"), tasksOnly)
        assertTrue(tasksOnly.contains("Закрытых задач"), tasksOnly)

        env.settings = env.settings.copy(reviewSections = setOf(ReviewSection.MONEY))
        val moneyOnly = env.engine.weeklySummary()
        assertTrue(moneyOnly.contains("Потрачено"), moneyOnly)
        assertFalse(moneyOnly.contains("Закрыто задач") || moneyOnly.contains("Закрытых задач"), moneyOnly)
    }

    /** Хост профиля: навык сохраняет день рождения и возраст туда же, куда «Настройки → Профиль». */
    private class ProfileHost : SkillHost {
        var savedBirthday: Birthday? = null
        var savedAge: Int? = null
        override fun setBirthday(birthday: Birthday?) { savedBirthday = birthday }
        override fun setAgeYears(years: Int?) { savedAge = years }
    }

    /** Фразы о себе становятся профилем, а не записью в памяти. */
    @Test fun birthdayAndAgeGoToProfileNotMemory() = runTest {
        val host = ProfileHost()
        val env = TestEnv(skillsFactory = { t -> Skills(host, null, t) })
            .apply { settings = settings.copy(useAI = false) }

        val said = env.engine.handle("мой день рождения 5 мая 1990").text
        assertTrue(said.contains("Запомнила день рождения"), said)
        assertEquals(Birthday(5, 5, 1990), host.savedBirthday)
        assertTrue(env.store.memories.all().isEmpty())

        assertTrue(env.engine.handle("мне 35 лет").text.contains("35"))
        assertEquals(35, host.savedAge)
        assertTrue(env.store.memories.all().isEmpty())

        env.settings = env.settings.copy(birthday = Birthday(5, 5, 1990))
        val answer = env.engine.handle("сколько мне лет").text
        assertTrue(answer.contains("5 мая 1990"), answer)
        assertTrue(answer.contains("36"), answer)
    }

    /** «Что ты обо мне знаешь» отвечает по профилю из настроек, даже если навыки недоступны. */
    @Test fun profileQuestionComesFromSettings() = runTest {
        val env = TestEnv()
        env.settings = env.settings.copy(userName = "Аня", city = "Казань", birthday = Birthday(5, 5, 1990))
        val answer = env.engine.handle("что ты обо мне знаешь").text
        assertTrue(answer.contains("Аня"), answer)
        assertTrue(answer.contains("Казань"), answer)
        assertTrue(answer.contains("5 мая 1990"), answer)

        val age = env.engine.handle("сколько мне лет").text
        assertTrue(age.contains("5 мая 1990") || age.contains("36"), age)
    }

    @Test fun genderMakesAddressingRight() {
        // «Саша» может быть и мужчиной, и женщиной — названный пол главнее догадки по имени.
        assertEquals(ai.nova.core.nlp.Gender.MASCULINE, ai.nova.core.nlp.Gender.ofWire("male"))
        assertEquals(ai.nova.core.nlp.Gender.FEMININE, ai.nova.core.nlp.Gender.ofWire(" FEMALE "))
        assertNull(ai.nova.core.nlp.Gender.ofWire(""))
        assertNull(ai.nova.core.nlp.Gender.ofWire(null))

        val male = UserProfile(name = "Саша", gender = ai.nova.core.nlp.Gender.MASCULINE)
        assertTrue(male.facts(today).any { it.contains("мужской") }, male.facts(today).toString())
        assertEquals("male", male.gender?.wire)

        val prompt = ai.nova.core.ai.LocalChat.systemPrompt("Нова", "Саша", userGender = male.gender)
        assertTrue(prompt.contains("Это мужчина"), prompt)
    }

    @Test fun genderComesFromWords() {
        assertEquals(UserProfile(gender = ai.nova.core.nlp.Gender.FEMININE), ProfilePrefill.parseOne("я женщина"))
        assertEquals(UserProfile(gender = ai.nova.core.nlp.Gender.MASCULINE), ProfilePrefill.parseOne("мужской пол"))
        assertNull(ProfilePrefill.parseOne("я живу в Казани").gender)
        // Заполненный человеком пол не перезаписывается найденным в памяти.
        val kept = UserProfile(gender = ai.nova.core.nlp.Gender.MASCULINE)
            .fillFrom(UserProfile(gender = ai.nova.core.nlp.Gender.FEMININE))
        assertEquals(ai.nova.core.nlp.Gender.MASCULINE, kept.gender)
    }

    @Test fun reviewSectionsRoundTrip() {
        assertEquals(ReviewSection.ALL, ReviewSection.parse(""))
        assertEquals(ReviewSection.ALL, ReviewSection.parse(null))
        val picked = setOf(ReviewSection.MONEY, ReviewSection.HABITS)
        assertEquals("money,habits", ReviewSection.encode(picked))
        assertEquals(picked, ReviewSection.parse("money, habits"))
        // Неизвестные слова не выключают сводку целиком.
        assertEquals(ReviewSection.ALL, ReviewSection.parse("что-то своё"))
        assertFalse(ReviewSection.parse("water").contains(ReviewSection.MONEY))
    }
}
