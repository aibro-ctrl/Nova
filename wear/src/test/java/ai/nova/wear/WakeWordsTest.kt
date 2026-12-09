package ai.nova.wear

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Обращение к Нове на часах: имя должно узнаваться в любом регистре и в обрывке фразы. */
class WakeWordsTest {

    @Test
    fun recognizesNameAnywhereInPhrase() {
        assertTrue(WakeWords.said("нова, который час"))
        assertTrue(WakeWords.said("Привет, ДЖАРВИС"))
        assertTrue(WakeWords.said("jarvis what time is it"))
        assertTrue(WakeWords.said("Nova, play music"))
    }

    @Test
    fun ignoresPhrasesWithoutName() {
        assertFalse(WakeWords.said("который час"))
        assertFalse(WakeWords.said(""))
    }
}
