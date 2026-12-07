package ai.nova.core.assistant

import ai.nova.core.TestEnv
import ai.nova.core.export.CsvExport
import ai.nova.core.review.ChatSearch
import ai.nova.core.skills.Flashcards
import kotlinx.coroutines.test.runTest
import java.time.Duration
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 2.9: карточки, поиск по разговорам, выгрузка в таблицу, голосовая заметка. */
class Study29Test {
    private fun env() = TestEnv().apply { settings = AssistantSettings(useAI = false) }

    @Test fun flashcardsFlow() = runTest {
        val e = env()
        assertTrue(e.engine.handle("запомни слово apple — яблоко").text.startsWith("Добавила карточку: apple — яблоко"))
        e.engine.handle("добавь карточку столица Франции — Париж")
        e.engine.handle("запомни слово dog - собака, пёс")
        assertTrue(e.engine.handle("сколько у меня карточек").text.startsWith("Карточек: 3"))
        val q = e.engine.handle("проверь меня по словам")
        assertTrue(q.text.contains("1 из 3") && q.awaitingAnswer, q.text)
        // Отвечаем по тому, что спросили.
        var reply = q.text
        var right = 0
        repeat(3) { i ->
            val answer = when {
                reply.contains("apple") -> "яблоко"
                reply.contains("dog") -> "пёс"
                else -> "не знаю"
            }
            if (answer != "не знаю") right++
            reply = e.engine.handle(answer).text
        }
        assertTrue(reply.contains("Итог: $right из 3"), reply)
        // Угаданные ушли во вторую коробку, неугаданная — в первую.
        val boxes = Flashcards(e.store.memories).all().associate { it.front to it.box }
        assertEquals(2, boxes["apple"]); assertEquals(1, boxes["столица Франции"])
    }

    @Test fun answerMatching() {
        assertTrue(Flashcards.correct("Яблоко", "яблоко"))
        assertTrue(Flashcards.correct("пес", "собака, пёс"))
        assertTrue(Flashcards.correct("это париж", "Париж"))
        assertTrue(Flashcards.correct("собоака", "собака"))
        assertTrue(!Flashcards.correct("груша", "яблоко"))
        assertNull(Flashcards.parse("запомни что я люблю чай"))
    }

    @Test fun chatSearch() = runTest {
        val e = env()
        e.engine.handle("запиши заметку ремонт на кухне: поменять плитку")
        e.time.advanceMillis(Duration.ofDays(2).toMillis())
        e.engine.handle("добавь задачу купить краску для ремонта")
        e.engine.handle("какая сегодня дата")
        val r = e.engine.handle("что я говорила про ремонт").text
        assertTrue(r.startsWith("Про «ремонт» вы говорили:") && r.contains("ремонт на кухне") && r.contains("краску для ремонта"), r)
        assertTrue(!r.contains("что я говорила"), r)
        val y = e.engine.handle("что я говорила про ремонт сегодня").text
        assertTrue(y.contains("краску") && !y.contains("плитку"), y)
        assertTrue(e.engine.handle("что я говорила про отпуск").text.startsWith("Не нашла"))
        assertEquals(ChatSearch.Ask(null, LocalDate.of(2026, 9, 24), LocalDate.of(2026, 9, 24)), ChatSearch.parse("о чём мы говорили вчера", LocalDate.of(2026, 9, 25)))
        // Фраза из правок: период стоит перед темой, а не в конце.
        assertEquals(
            ChatSearch.Ask("ремонта", LocalDate.of(2026, 9, 24), LocalDate.of(2026, 9, 24)),
            ChatSearch.parse("о чём я говорил вчера насчёт ремонта", LocalDate.of(2026, 9, 25)),
        )
        assertEquals(ChatSearch.Ask("ремонта", null, null), ChatSearch.parse("о чём я говорил насчёт ремонта", LocalDate.of(2026, 9, 25)))
        assertTrue(e.engine.handle("о чём я говорила насчёт ремонта").text.contains("краску"))
    }

    @Test fun chatSearchByTopic() = runTest {
        val e = env()
        val day = LocalDate.of(2026, 9, 25)
        assertEquals(ChatSearch.Topic.ROUTES, ChatSearch.parse("какие маршруты я искал вчера", day)?.topic)
        assertEquals(ChatSearch.Topic.MUSIC, ChatSearch.parse("какие песни я просила на этой неделе", day)?.topic)
        // Незнакомое слово — ищем его как обычный текст, а не выдумываем тему.
        assertNull(ChatSearch.parse("какие виджеты я искал вчера", day)?.topic)
        assertNull(ChatSearch.parse("какие маршруты я искал вчера", day)?.query)

        e.engine.handle("построй маршрут до аптеки")
        e.engine.handle("построй маршрут до музея")
        e.engine.handle("построй маршрут до аптеки")
        e.engine.handle("включи песню кино группа крови")
        e.time.advanceMillis(Duration.ofDays(1).toMillis())
        e.engine.handle("построй маршрут до вокзала")

        val today = e.engine.handle("какие маршруты я искал сегодня").text
        assertTrue(today.startsWith("Вы искали маршруты") && today.contains("окзал"), today)
        assertTrue(!today.contains("птек"), today)

        val yesterday = e.engine.handle("какие маршруты я искал вчера").text
        assertTrue(yesterday.contains("птек") && yesterday.contains("узе"), yesterday)
        assertTrue(!yesterday.contains("окзал"), yesterday)
        // Повтор схлопывается: две поездки в аптеку — одна строка с «2 раза».
        assertTrue(yesterday.contains("2 раза"), yesterday)

        val songs = e.engine.handle("какие песни я просила вчера").text
        assertTrue(songs.contains("кино", ignoreCase = true), songs)
        assertTrue(!songs.contains("птек"), songs)
        assertTrue(e.engine.handle("какие рецепты я искал вчера").text.contains("ничего не нашла"))
    }

    @Test fun csv() {
        assertEquals("'=1+1", CsvExport.cell("=1+1").trim('"'))
        assertEquals("\"а;б\"", CsvExport.cell("а;б"))
        assertEquals("\"он сказал \"\"да\"\"\"", CsvExport.cell("он сказал \"да\""))
    }

    @Test fun exportCommand() = runTest {
        val e = env()
        val n = "выгрузи расходы за прошлый месяц в таблицу"
        assertEquals(AssistantAction.Export("expenses", LocalDate.of(2026, 8, 1), LocalDate.of(2026, 8, 31)), PersonalCommands.parse(n, n, LocalDate.of(2026, 9, 25)))
        assertTrue(e.engine.handle("выгрузи расходы в таблицу").text.startsWith("Выгружать нечего"))
        e.engine.handle("потратила 500 на кафе")
        // В тестах телефона нет: выгрузка доходит до команды телефону, а та отвечает «не умею».
        assertTrue(!e.engine.handle("выгрузи расходы в эксель").text.startsWith("Выгружать нечего"))
    }

    @Test fun findWatchCommand() {
        val now = java.time.Instant.parse("2026-09-25T09:00:00Z")
        val z = java.time.ZoneId.of("Europe/Moscow")
        fun p(s: String) = DevicePhrases.parse(s, now, z)?.command
        assertEquals(DeviceCommand.FindWatch, p("где часы"))
        assertEquals(DeviceCommand.FindWatch, p("Где мои часы?"))
        assertEquals(DeviceCommand.FindWatch, p("найди часы"))
        assertEquals(DeviceCommand.FindWatch, p("найди мои часы"))
        assertEquals(DeviceCommand.FindWatch, p("поищи часы"))
        assertEquals(DeviceCommand.FindWatch, p("часы потерял"))
        // «Открой часы» — это будильники, а не поиск: команды не должны путаться.
        assertEquals(DeviceCommand.ShowAlarms, p("открой часы"))
        // Про время и статьи о часах поиск часов не включается.
        assertTrue(p("который час") != DeviceCommand.FindWatch)
        assertTrue(p("что такое умные часы") != DeviceCommand.FindWatch)
    }

    @Test fun findWatchIsNotShopping() = runTest {
        val e = env()
        // «Найди часы» — про свои часы, а не товары на маркетплейсе и не статья о наручных часах:
        // фраза доходит до команды телефону (в тестах телефона нет — он честно отвечает «не умею»).
        listOf("найди часы", "где мои часы?", "поищи часы").forEach { phrase ->
            val r = e.engine.handle(phrase)
            assertTrue(r.text.contains("не умею"), "$phrase → ${r.text}")
            assertTrue(!r.text.contains("₽"), r.text)
        }
    }

    @Test fun voiceMemoCommand() {
        val now = java.time.Instant.parse("2026-09-25T09:00:00Z")
        val z = java.time.ZoneId.of("Europe/Moscow")
        assertEquals(DeviceCommand.VoiceMemo, DevicePhrases.parse("запиши голосовую заметку", now, z)?.command)
        assertEquals(DeviceCommand.VoiceMemo, DevicePhrases.parse("включи диктофон", now, z)?.command)
        assertTrue(!SpecialCommands.isDictationStart("запиши голосовую заметку"))
        assertTrue(SpecialCommands.isDictationStart("надиктую заметку"))
    }
}
