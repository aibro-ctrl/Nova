package ai.nova.core.nlp

import ai.nova.core.TestEnv
import ai.nova.core.assistant.AssistantSettings
import ai.nova.core.assistant.InputSource
import ai.nova.core.assistant.Persona
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Живой разговор без модели: любая короткая реплика человека получает ответ по характеру,
 * а не «модель не ответила». Проверяются все виды реплик и то, что команды не перехватываются.
 */
class SmallTalkLiveTest {

    private val phrases = listOf(
        "окей, спасибо",
        "Окей, спасибо, Нова",
        "окей спасибо нова",
        "ok спасибо",
        "okay thanks",
        "thank you",
        "понял, спасибо",
        "спасибо за помощь",
        "нормально",
        "я в порядке",
        "ты тут?",
        "Нова, ты здесь?",
        "слышишь меня?",
        "как тебя зовут",
        "кто ты",
        "что ты умеешь",
        "молодец",
        "ты лучшая",
        "я устал",
        "мне скучно",
        "я замёрз",
        "пока",
        "извини",
        "ха-ха",
        "да",
        "нет",
        "доброе утро",
        "привет, Нова",
        "как дела",
        // Живые вопросы о ней и просьбы пошутить: самое частое, на что раньше был отказ.
        "кто тебя создал",
        "а кто тебя придумал",
        "ты и есть приложение новое",
        "что делаешь?",
        "чем занята",
        "пошути",
        "расскажи анекдот",
        // Живые реплики без команд: на каждую нужен ответ, а не «этого я не умею».
        "спасибо, ты молодец",
        "ну и ладно",
        "не хочу",
        "я устала",
        "ты здесь",
        "как настроение",
        "до встречи",
        "спокойной ночи",
        "прости, Нова",
    )

    @Test fun everyLivePhraseGetsAnAnswerWithoutModel() = runTest {
        for (persona in Persona.values()) {
            for (source in listOf(InputSource.TEXT, InputSource.VOICE)) {
                val env = TestEnv()
                env.settings = AssistantSettings(useAI = false, persona = persona, dialogMode = source == InputSource.VOICE)
                for (phrase in phrases) {
                    val reply = env.restart().handle(phrase, source)
                    assertTrue(reply.text.isNotBlank(), "[$persona/$source] «$phrase» без ответа")
                    for (bad in listOf("Модель не ответила", "без модели я", "ничего не нашла", "Не поняла")) {
                        assertFalse(reply.text.contains(bad, ignoreCase = true), "[$persona/$source] «$phrase» → ${reply.text}")
                    }
                }
            }
        }
    }

    @Test fun kindsAreToldApart() {
        assertEquals(SmallTalk.Kind.THANKS, SmallTalk.kind("окей, спасибо"))
        assertEquals(SmallTalk.Kind.THANKS, SmallTalk.kind("спасибо, Нова"))
        assertEquals(SmallTalk.Kind.GREETING, SmallTalk.kind("привет"))
        assertEquals(SmallTalk.Kind.HOW_ARE_YOU, SmallTalk.kind("как дела?"))
        assertEquals(SmallTalk.Kind.BYE, SmallTalk.kind("до свидания"))
        assertEquals(SmallTalk.Kind.PRAISE, SmallTalk.kind("ты лучшая"))
        assertEquals(SmallTalk.Kind.PRESENCE, SmallTalk.kind("ты тут?"))
        assertEquals(SmallTalk.Kind.FEELING_LOW, SmallTalk.kind("я устал"))
        assertEquals(SmallTalk.Kind.SELF_QUESTION, SmallTalk.kind("как тебя зовут"))
        assertEquals(SmallTalk.Kind.APOLOGY, SmallTalk.kind("извини"))
        assertEquals(SmallTalk.Kind.LAUGH, SmallTalk.kind("ха-ха"))
        assertNull(SmallTalk.kind("напомни позвонить маме"))
        assertNull(SmallTalk.kind("какая завтра погода?"))
    }

    @Test fun assistantNameDoesNotBreakPoliteness() {
        assertNotNull(SmallTalk.kind("окей спасибо нова", assistantName = "Нова"))
        assertTrue(SmallTalk.isThanks("окей, спасибо, Джарвис", assistantName = "Джарвис"))
        // Своё имя в середине фразы тоже не мешает.
        assertTrue(SmallTalk.isThanks("спасибо, Нова, за помощь", assistantName = "Нова"))
    }

    @Test fun commandsAreStillCommands() = runTest {
        val env = TestEnv()
        env.settings = AssistantSettings(useAI = false, persona = Persona.CARING)
        val reminder = env.engine.handle("напомни позвонить маме", InputSource.TEXT)
        assertTrue(reminder.awaitingAnswer || reminder.changedData, reminder.text)
        val tasks = env.engine.handle("покажи задачи", InputSource.TEXT)
        assertFalse(tasks.text.contains("пожалуйста", ignoreCase = true), tasks.text)
    }

    @Test fun thanksFollowedByTaskIsStillATask() = runTest {
        val env = TestEnv()
        env.settings = AssistantSettings(useAI = false, persona = Persona.CARING)
        val reply = env.engine.handle("спасибо, а теперь напомни про встречу в 18:00", InputSource.TEXT)
        assertTrue(reply.changedData || reply.awaitingAnswer, reply.text)
    }
}
