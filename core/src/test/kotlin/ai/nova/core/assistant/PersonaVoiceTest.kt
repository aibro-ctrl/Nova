package ai.nova.core.assistant

import ai.nova.core.ScriptedAI
import ai.nova.core.TestEnv
import ai.nova.core.ai.LocalChat
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * Характеры различаются не только промптом модели: те же команды, навыки и подтверждения должны
 * звучать по-разному. Иначе человек выбирает «деловую», а слышит тот же голос, что и у «заботливой».
 */
class PersonaVoiceTest {

    private fun env(p: Persona) = TestEnv().apply { settings = AssistantSettings(useAI = false, persona = p) }

    private val playfulOpenings = listOf(
        "Золотце", "Солнце моё", "Солнышко", "Лапушка", "Ягодка", "Так-так",
        "Ого", "Ух ты", "Вот так", "Ну надо же", "Ох ты", "Ага",
    )

    private val obedientOpenings = listOf(
        "Слушаюсь", "Да, сэр", "Будет исполнено", "Уже выполняю",
        "Так точно", "Да, мой господин", "Есть",
    )

    /** Одна и та же фраза в каждом характере. */
    private suspend fun all(phrase: String): Map<Persona, String> =
        Persona.entries.associateWith { env(it).engine.handle(phrase).text }

    @Test fun sameCommandSoundsInEveryCharacter() = runTest {
        listOf("потратил 500 на продукты", "добавь задачу купить хлеб", "запиши заметку где ключи").forEach { phrase ->
            val texts = all(phrase)
            assertEquals(4, texts.values.toSet().size, "$phrase → $texts")
        }
        // Деловая говорит предметом и без «я записала».
        val expense = all("потратил 500 на продукты")
        assertTrue(expense.getValue(Persona.BUSINESS).startsWith("Расход:"), expense.toString())
        assertFalse(expense.getValue(Persona.BUSINESS).contains("Записала"), expense.toString())
        // Шутливая начинает с обращения или реакции: «Золотце, …» или «Ого! …».
        val playful = expense.getValue(Persona.PLAYFUL)
        assertTrue(playfulOpenings.any { playful.startsWith("$it!") || playful.startsWith("$it,") }, playful)
        // Заботливая остаётся человеческой: результат и никаких канцеляризмов.
        assertTrue(expense.getValue(Persona.CARING).startsWith("Записала"), expense.toString())
        // Послушная рапортует с первых слов.
        val obedient = expense.getValue(Persona.OBEDIENT)
        assertTrue(obedientOpenings.any { obedient.startsWith("$it!") }, obedient)
        assertTrue(obedient.contains("Записала") || obedient.contains("записала"), obedient)
    }

    @Test fun playfulVocativeKeepsSentenceCase() = runTest {
        val env = env(Persona.PLAYFUL)
        env.engine.handle("начни зарядку")
        env.engine.handle("дальше")
        val text = env.engine.handle("хватит").text
        // Обращение отдельной запятой, а дальше обычное предложение: «Золотце, закончили…».
        playfulOpenings.forEach { address ->
            assertFalse(text.contains("$address, Закончили"), text)
        }
        assertTrue(text.contains("закончили", ignoreCase = true), text)
    }

    @Test fun businessIsDryAndShort() = runTest {
        val business = env(Persona.BUSINESS)
        listOf("потратил 500 на продукты", "добавь задачу купить хлеб", "запиши заметку где ключи", "включи фонарик")
            .forEach { phrase ->
                val text = business.engine.handle(phrase).text
                assertFalse(text.contains('!'), "$phrase → $text")
                assertFalse(text.contains("…"), "$phrase → $text")
                assertFalse(text.contains("пожалуйста", ignoreCase = true), "$phrase → $text")
            }
        // Непонятная фраза без модели — короткий ответ в своём тоне с отсылкой к разделу «Что умеет Нова»,
        // без технических отчётов о модели.
        val hint = business.engine.handle("абракадабра фывапролд").text
        assertTrue(hint.contains("Что умеет Нова"), hint)
        assertFalse(hint.contains("Модель"), hint)
    }

    @Test fun errorsAreInCharacter() = runTest {
        val caring = env(Persona.CARING).engine.handle("абракадабра фывапролд").text
        val business = env(Persona.BUSINESS).engine.handle("абракадабра фывапролд").text
        val playful = env(Persona.PLAYFUL).engine.handle("абракадабра фывапролд").text
        val obedient = env(Persona.OBEDIENT).engine.handle("абракадабра фывапролд").text
        assertTrue(caring.contains("Что умеет Нова"), caring)
        assertTrue(business.contains("Что умеет Нова"), business)
        assertTrue(playful.contains("Что умеет Нова"), playful)
        assertTrue(obedient.contains("Что умеет Нова"), obedient)
        // Одинаковая по смыслу фраза, но своим голосом у каждого характера.
        assertEquals(4, setOf(caring, business, playful, obedient).size)
        // Отказ устройства тоже в своём тоне.
        assertEquals("Так не умею.", env(Persona.BUSINESS).engine.handle("включи фонарик").text)
        assertTrue(env(Persona.CARING).engine.handle("включи фонарик").text.startsWith("Извините"))
        assertTrue(env(Persona.PLAYFUL).engine.handle("включи фонарик").text.startsWith("Ой"))
        assertTrue(env(Persona.OBEDIENT).engine.handle("включи фонарик").text.startsWith("Слушаюсь"), obedient)
    }

    @Test fun confirmationsKeepTheirMeaning() {
        val flags = PersonaVoice.Flags(changedData = true)
        // «Включила музыку» — это не «Включено: музыку»: предмет остаётся предметом при любом характере.
        assertEquals("Включила музыку.", PersonaVoice.apply("Включила музыку.", Persona.BUSINESS, 1, flags))
        // Деловая начинает с записи о деньгах, а не с «я».
        assertEquals(
            "Расход: 500 ₽ — Продукты",
            PersonaVoice.apply("Записала расход: 500 ₽ — Продукты", Persona.BUSINESS, 1, flags),
        )
        // Шутливая обращается, но обращение не спорит с делом.
        PersonaVoice.apply("Добавила задачу «Купить хлеб».", Persona.PLAYFUL, 2, flags).let {
            assertFalse(it.startsWith("Ну что!"), it)
            assertTrue(it.contains("Добавила") || it.contains("добавила"), it)
        }
        // Послушная начинает с рапорта, а само дело остаётся прежним.
        PersonaVoice.apply("Записала расход: 500 ₽ — Продукты", Persona.OBEDIENT, 1, flags).let {
            assertTrue(obedientOpenings.any { lead -> it.startsWith("$lead!") }, it)
            assertTrue(it.contains("Записала расход: 500 ₽ — Продукты"), it)
        }
    }

    @Test fun playfulNeverSaysOpLya() {
        val flags = PersonaVoice.Flags(changedData = true)
        (0L..40L).forEach { seed ->
            val text = PersonaVoice.apply("Записала задачу «Позвонить маме».", Persona.PLAYFUL, seed, flags)
            assertFalse(text.contains("Оп-ля", ignoreCase = true), "seed=$seed: $text")
        }
    }

    @Test fun caringSympathisesAndBusinessDoesNot() {
        val flags = PersonaVoice.Flags()
        assertTrue(
            PersonaVoice.apply("Ничего не нашла по запросу «аптека».", Persona.CARING, 1, flags)
                .startsWith("К сожалению, ничего не нашла"),
        )
        assertEquals(
            "Ничего не нашла по запросу «аптека».",
            PersonaVoice.apply("К сожалению, ничего не нашла по запросу «аптека».", Persona.BUSINESS, 1, flags),
        )
    }

    @Test fun longAnswersAndQuestionsAreNotWrapped() = runTest {
        // Список и вопрос — не место для «Золотце!»: шутливая не перебивает содержание.
        val playful = env(Persona.PLAYFUL)
        val plan = playful.engine.handle("что у меня на сегодня").text
        assertFalse(plan.startsWith("Золотце"), plan)
        assertFalse(plan.contains("Можно аплодировать"), plan)
        // Уточняющий вопрос не разукрашиваем: человек должен ответить, а не смеяться.
        val ask = env(Persona.PLAYFUL).engine.handle("напомни позвонить маме").text
        assertFalse(ask.startsWith("Золотце"), ask)
    }

    @Test fun menuAndCategoryTailSpeakInCharacter() = runTest {
        val caring = env(Persona.CARING).engine.handle("что ты умеешь").text
        val business = env(Persona.BUSINESS).engine.handle("что ты умеешь").text
        val playful = env(Persona.PLAYFUL).engine.handle("что ты умеешь").text
        val obedient = env(Persona.OBEDIENT).engine.handle("что ты умеешь").text
        assertEquals(4, setOf(caring, business, playful, obedient).size)
        assertTrue(caring.endsWith("Расскажу спокойно и по порядку."), caring)
        assertTrue(business.endsWith("«про маршруты»."), business)
        assertTrue(playful.endsWith("О чём поболтаем? Выбирайте!"), playful)
        assertTrue(obedient.endsWith("Слушаюсь! О чём рассказать подробнее?"), obedient)
        // Категории одинаковые: характер меняет слова вокруг, а не то, что Нова умеет.
        listOf(caring, business, playful, obedient).forEach {
            assertTrue(it.contains("Деньги и счёт"), it)
            assertTrue(it.contains("Маршруты и места рядом"), it)
        }
        val businessEnv = env(Persona.BUSINESS)
        businessEnv.engine.handle("что ты умеешь")
        val tail = businessEnv.engine.handle("про деньги").text
        assertTrue(tail.endsWith("Примеры — в настройках, раздел «Что умеет Нова»."), tail)
    }

    @Test fun modelAnswersAreNotRewrittenTwice() = runTest {
        // Модель уже говорит в своём характере по промпту: механические правила к её ответу не применяются.
        val e = TestEnv().apply { settings = AssistantSettings(useAI = true, persona = Persona.BUSINESS) }
        e.ai = ScriptedAI { """{"reply":"Готово! Всё сделано…","actions":[],"expect_followup":false,"topic":null}""" }
        assertEquals("Готово! Всё сделано…", e.engine.handle("расскажи что-нибудь о море").text)
    }

    @Test fun offlineModelGetsTheCharacterNotOneLine() {
        val prompts = Persona.entries.map { LocalChat.systemPrompt("Нова", "Саня", it.personality.localPrompt) }
        assertEquals(4, prompts.toSet().size)
        prompts.forEach { prompt ->
            assertTrue(prompt.contains("Характер — главнее общих правил"), prompt)
            // У каждого характера есть пример — маленькая модель цепляется за пример, а не за описание.
            assertTrue(prompt.contains("Пример:"), prompt)
        }
        assertTrue(Persona.BUSINESS.personality.localPrompt.contains("одно короткое предложение"))
        assertTrue(Persona.PLAYFUL.personality.localPrompt.contains("Золотце"))
        assertTrue(Persona.CARING.personality.localPrompt.contains("«вы»"))
        assertTrue(Persona.OBEDIENT.personality.localPrompt.contains("Слушаюсь"))
    }

    @Test fun paceAndSamplesDiffer() {
        assertEquals(4, Persona.entries.map { it.pace }.toSet().size)
        assertTrue(Persona.CARING.pace < Persona.BUSINESS.pace, "заботливая говорит медленнее")
        assertEquals(4, Persona.entries.map { it.sample }.toSet().size)
        // Пример в настройках — это фраза самого характера, а не описание.
        assertTrue(Persona.PLAYFUL.sample.contains("!"), Persona.PLAYFUL.sample)
        assertTrue(Persona.OBEDIENT.sample.startsWith("Слушаюсь"), Persona.OBEDIENT.sample)
        assertNotEquals(Persona.CARING.sample, Persona.BUSINESS.sample)
    }

    @Test fun scheduledGreetingIsInCharacter() {
        assertEquals("Доброе утро, Саня!", Persona.CARING.briefGreeting(7, "Саня"))
        assertEquals("Доброе утро, Саня.", Persona.BUSINESS.briefGreeting(7, "Саня"))
        assertEquals("Доброе утро, Саня! Поехали!", Persona.PLAYFUL.briefGreeting(7, "Саня"))
        assertEquals("Доброе утро, Саня! Жду распоряжений.", Persona.OBEDIENT.briefGreeting(7, "Саня"))
    }

    @Test fun obedientUsesRecognisablePhrases() {
        val replies = buildList {
            for (hour in 0..23) {
                for (phrase in listOf("привет", "как дела", "спасибо", "хорошо", "да", "нет", "пока", "молодец", "ты тут", "извини")) {
                    Persona.OBEDIENT.smallTalk(phrase, hour, "Саня", false)?.let { add(it) }
                }
            }
        }
        val joined = replies.joinToString("\n")
        listOf("Слушаюсь", "Да, сэр", "Да, мой господин", "Будет исполнено", "Уже выполняю").forEach { phrase ->
            assertTrue(joined.contains(phrase), "нет узнаваемой фразы «$phrase»")
        }
        assertTrue(replies.all { it.isNotBlank() })
    }

    @Test fun switchToObedientByVoice() = runTest {
        var chosen: Persona? = null
        val e = TestEnv().apply { settings = AssistantSettings(useAI = false); onPersona = { chosen = it } }
        assertEquals("Слушаюсь! Приказывайте — будет исполнено.", e.engine.handle("будь послушной").text)
        assertEquals(Persona.OBEDIENT, chosen)
        chosen = null
        e.engine.handle("стань послушным")
        assertEquals(Persona.OBEDIENT, chosen)
        // Упоминание в обычной просьбе — не смена характера.
        assertTrue(Persona.switch("найди послушную собаку") == null)
    }
}
