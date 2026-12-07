package ai.nova.core.nlp

import ai.nova.core.TestEnv
import ai.nova.core.assistant.AssistantSettings
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Вежливость без модели: «Понял, спасибо» — разговор, а не повод сказать «модель не ответила». */
class SmallTalkTest {

    @Test fun liveThanksIsRecognised() {
        listOf("спасибо", "Понял, спасибо", "спасибо, понял", "большое спасибо", "спасибо тебе за помощь", "благодарю").forEach {
            assertTrue(SmallTalk.isThanks(it), it)
        }
    }

    @Test fun acknowledgementIsRecognised() {
        listOf("понял", "Поняла.", "ок", "окей", "ясно", "хорошо", "ладно", "принято", "ясно, спасибо").forEach {
            assertTrue(SmallTalk.isAck(it), it)
        }
    }

    @Test fun commandsAreNotSwallowed() {
        listOf("поставь таймер на 5 минут", "хорошо, поставь будильник на 7", "спасибо, а теперь напомни про встречу", "ок, покажи задачи").forEach {
            assertFalse(SmallTalk.isAck(it), it)
            assertFalse(SmallTalk.isThanks(it), it)
        }
    }

    @Test fun engineRepliesToThanksWithoutModel() = runTest {
        val e = TestEnv()
        e.settings = AssistantSettings(useAI = false, persona = ai.nova.core.assistant.Persona.CARING)
        val text = e.engine.handle("Понял, спасибо").text
        assertFalse(text.contains("Модель не ответила"), text)
        assertFalse(text.contains("не отвечу"), text)
        assertTrue(text.contains("пожалуйста", ignoreCase = true) || text.contains("рядом"), text)
    }

    @Test fun thanksWithExplanationIsNotSentToModel() {
        // Пояснение после благодарности не делает фразу вопросом или командой:
        // раньше такие фразы уходили модели или в поиск («ничего не нашла»).
        listOf(
            "спасибо за информацию",
            "спасибо за совет",
            "спасибо за рецепт",
            "спасибо, что помогла",
            "спасибо, что подсказала",
            "спасибо, выручила",
            "о, спасибо",
            "большое спасибо за помощь с рецептом",
            "спасибо за быстрый ответ",
            "спасибо за понимание",
            "благодарю за помощь",
        ).forEach { assertTrue(SmallTalk.isThanks(it), it) }
    }

    @Test fun thanksDoesNotSwallowCommandsOrQuestions() {
        listOf(
            "спасибо, удали заметку",
            "спасибо, напомни купить хлеб",
            "спасибо, сколько дней до нового года",
            "спасибо, какая погода",
        ).forEach { assertFalse(SmallTalk.isThanks(it), it) }
    }

    @Test fun liveQuestionsAboutHerAreRecognised() {
        listOf("Кто тебя создал", "кто твой создатель", "кто тебя сделал", "а кто тебя придумал").forEach {
            assertEquals(SmallTalk.Kind.CREATOR, SmallTalk.kind(it), it)
        }
        listOf("Но ведь ты и есть приложение новое", "ты программа или человек", "ты бот").forEach {
            assertEquals(SmallTalk.Kind.SELF_QUESTION, SmallTalk.kind(it), it)
        }
        listOf("что делаешь", "Чем занята?", "как ты там").forEach {
            assertEquals(SmallTalk.Kind.WHAT_DOING, SmallTalk.kind(it), it)
        }
        listOf("пошути", "Расскажи анекдот", "рассмеши меня", "можешь пошутить").forEach {
            assertEquals(SmallTalk.Kind.JOKE, SmallTalk.kind(it), it)
        }
    }

    @Test fun engineAnswersAboutCreatorAndJokeWithoutModel() = runTest {
        val e = TestEnv()
        e.settings = AssistantSettings(useAI = false, persona = ai.nova.core.assistant.Persona.CARING)
        val creator = e.engine.handle("Кто тебя создал").text
        assertTrue(creator.contains("Новосибирск"), creator)
        val joke = e.engine.handle("Расскажи анекдот").text
        assertTrue(joke.isNotBlank() && !joke.contains("ещё не умею"), joke)
    }

    @Test fun unknownPhraseIsAnsweredPolitely() = runTest {
        // Не поняли ни правила, ни модель: человек слышит спокойный ответ, а не «модель не ответила».
        val e = TestEnv()
        e.settings = AssistantSettings(useAI = false, persona = ai.nova.core.assistant.Persona.CARING)
        val text = e.engine.handle("Синхрофазотрон кваркует бозон").text
        assertFalse(text.contains("Модель не ответила"), text)
        assertFalse(text.contains("без модели"), text)
        assertTrue(text.contains("Что умеет Нова"), text)
    }

    @Test fun engineRepliesToAcknowledgementWithoutModel() = runTest {
        val e = TestEnv()
        e.settings = AssistantSettings(useAI = false, persona = ai.nova.core.assistant.Persona.CARING)
        val text = e.engine.handle("Понял").text
        assertFalse(text.contains("Модель не ответила"), text)
        assertTrue(text.isNotBlank(), text)
    }
}
