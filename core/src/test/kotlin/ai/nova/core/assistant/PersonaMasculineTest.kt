package ai.nova.core.assistant

import ai.nova.core.TestEnv
import ai.nova.core.nlp.Gender
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** Мужской род ассистента — отдельные характеры, примеры и живые реплики, без женских форм. */
class PersonaMasculineTest {

    private val feminineForms = Regex(
        """(?iu)\b(записала|нашла|поняла|готова|рада|проверила|сделала|сказала|спросила|ответила|показала|""" +
            """сохранила|забыла|поставила|получилась|развеселила|подняла|добыла|разложила|придумала|""" +
            """свежая|бодрая|обидчивая|электронная|умная|полезная|согласна|занята|сама|была|стала|""" +
            """послушная|исполнительная|расслышала|""" +
            """смогла|хотела|успела|закончила|рассказала|создала|убрала|включила|выключила|""" +
            """отправила|попросила|предложила|предупредила|уточнила|решила|подумала|вспомнила)\b""",
    )

    @Test
    fun `у каждого характера есть отдельный мужской профиль`() {
        Persona.entries.forEach { p ->
            val female = p.personality.instructions
            val male = p.personality.instructionsFor(Gender.MASCULINE)
            assertNotEquals(female, male, "мужской характер ${p.wire} должен отличаться от женского")
            assertFalse(feminineForms.containsMatchIn(male), "женские формы в мужском характере ${p.wire}: ${feminineForms.find(male)?.value}")
            assertTrue(male.length > 600, "мужской профиль слишком короткий: ${male.length}")
            val brief = p.personality.briefFor(Gender.MASCULINE)
            val local = p.personality.localPromptFor(Gender.MASCULINE)
            assertFalse(feminineForms.containsMatchIn(brief), "женские формы в brief ${p.wire}: ${feminineForms.find(brief)?.value}")
            assertFalse(feminineForms.containsMatchIn(local), "женские формы в local ${p.wire}: ${feminineForms.find(local)?.value}")
            assertFalse(feminineForms.containsMatchIn(p.personality.sampleFor(Gender.MASCULINE)), "женские формы в sample ${p.wire}")
            assertTrue(p.personality.blockFor(Gender.MASCULINE).contains(p.personality.parameters))
        }
        assertTrue(Persona.CARING.personality.sampleFor(Gender.MASCULINE).contains("записал"))
        assertTrue(Persona.PLAYFUL.personality.sampleFor(Gender.MASCULINE).contains("Записал"))
        assertTrue(Persona.OBEDIENT.personality.sampleFor(Gender.MASCULINE).contains("Записал"))
        assertEquals("Заботливый", Persona.CARING.titleFor(Gender.MASCULINE))
        assertEquals("Деловой", Persona.BUSINESS.titleFor(Gender.MASCULINE))
        assertEquals("Шутливый", Persona.PLAYFUL.titleFor(Gender.MASCULINE))
        assertEquals("Послушный", Persona.OBEDIENT.titleFor(Gender.MASCULINE))
    }

    @Test
    fun `мужские примеры в промпте планировщика`() {
        val prompt = PromptBuilder.build(
            "Соло", java.time.Instant.parse("2026-09-25T09:00:00Z"), java.time.ZoneId.of("Europe/Moscow"),
            emptyList(), emptyList(), null, null, false, persona = Persona.CARING, assistantGender = "male",
        )
        assertTrue(prompt.contains("от мужского лица"), prompt.take(400))
        assertTrue(prompt.contains("Записал: 850"), "нет мужского примера расхода")
        assertTrue(prompt.contains("Добавил в идею"), "нет мужского примера заметки")
        assertFalse(prompt.contains("Записала"), "женский пример в мужском промпте")
        assertFalse(prompt.contains("Добавила в идею"), "женский пример в мужском промпте")
        assertTrue(prompt.contains("ЗАБОТЛИВЫЙ"), "в промпт попал женский характер")
        assertFalse(prompt.contains("ЗАБОТЛИВАЯ"), "в мужской промпт попал женский характер")
    }

    @Test
    fun `живые реплики в мужском роде без женских форм`() {
        val phrases = listOf(
            "привет", "как дела", "спасибо", "хорошо", "да", "нет", "пока", "ты молодец", "ты тут",
            "извини", "я устал", "я в порядке", "кто ты", "кто тебя создал", "чем занята", "пошути", "хаха",
        )
        Persona.entries.forEach { p ->
            for (phrase in phrases) {
                for (hour in 0..23) {
                    val text = p.smallTalk(phrase, hour, "Саня", false, "Соло", Gender.MASCULINE) ?: continue
                    assertFalse(
                        feminineForms.containsMatchIn(text),
                        "женская форма в мужской реплике ${p.wire} на «$phrase» (час $hour): $text",
                    )
                }
            }
        }
    }

    @Test
    fun `ответ о характере согласован с мужским родом`() = runTest {
        val e = TestEnv().apply {
            settings = AssistantSettings(useAI = false, assistantName = "Соло", assistantGender = "male")
        }
        val reply = e.engine.handle("какой у тебя характер").text
        assertTrue(reply.startsWith("Сейчас я заботливый:"), reply)
        assertTrue(reply.contains("будь заботливым"), reply)
        assertFalse(feminineForms.containsMatchIn(reply), reply)
        assertTrue(e.engine.handle("спасибо").text.let { !feminineForms.containsMatchIn(it) })
    }

    @Test
    fun `послушный характер в мужском роде`() = runTest {
        val e = TestEnv().apply {
            settings = AssistantSettings(useAI = false, assistantName = "Соло", assistantGender = "male", persona = Persona.OBEDIENT)
        }
        val switched = e.engine.handle("будь послушным").text
        assertTrue(switched.startsWith("Слушаюсь!"), switched)
        assertFalse(feminineForms.containsMatchIn(switched), switched)
        val error = e.engine.handle("абракадабра фывапролд").text
        assertFalse(feminineForms.containsMatchIn(error), error)
        val task = e.engine.handle("добавь задачу купить хлеб").text
        assertTrue(task.contains("Слушаюсь") || task.contains("Да, сэр") || task.contains("Будет исполнено"), task)
        assertFalse(feminineForms.containsMatchIn(task), task)
    }
}
