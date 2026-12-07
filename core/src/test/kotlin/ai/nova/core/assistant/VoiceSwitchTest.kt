package ai.nova.core.assistant

import ai.nova.core.TestEnv
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** «Нова, выключись» — выход из фонового ожидания в режим нажатия на сферу. */
class VoiceSwitchTest {

    @Test fun sleepPhrasesAreRecognised() {
        listOf(
            "выключись",
            "Нова, выключись",
            "отключись",
            "перестань слушать",
            "хватит слушать",
            "не слушай меня",
            "отключи прослушивание",
            "выйди из режима ожидания",
            "режим нажатия",
            "перестань подслушивать",
            "выключи микрофон",
            "Нова, отключись!",
        ).forEach { assertTrue(VoiceSwitchCommands.isSleepRequest(it), it) }
    }

    @Test fun otherCommandsAreNotSleepRequests() {
        listOf(
            "выключи свет",
            "выключи музыку",
            "поставь будильник на семь",
            "выключи звук микрофона",
            "найди аптеку",
        ).forEach { assertFalse(VoiceSwitchCommands.isSleepRequest(it), it) }
    }

    @Test fun sleepTurnsOffBackgroundListening() = runTest {
        val env = TestEnv()
        var turnedOff = 0
        env.settings = AssistantSettings(useAI = false, wakeWord = true)
        env.onWakeWordOff = { turnedOff++ }
        val engine = env.restart()
        val reply = engine.handle("Нова, выключись", InputSource.VOICE)
        assertEquals(1, turnedOff, "фоновое ожидание должно выключиться")
        assertTrue(reply.endsDialog, "после «выключись» разговор заканчивается")
        assertTrue(reply.text.contains("сфер", ignoreCase = true), reply.text)
    }

    @Test fun sleepWithoutBackgroundListeningJustConfirms() = runTest {
        val env = TestEnv()
        var turnedOff = 0
        env.settings = AssistantSettings(useAI = false, wakeWord = false)
        env.onWakeWordOff = { turnedOff++ }
        val engine = env.restart()
        val reply = engine.handle("выключись", InputSource.VOICE)
        assertEquals(0, turnedOff)
        assertTrue(reply.text.contains("нажатию", ignoreCase = true), reply.text)
    }
}
