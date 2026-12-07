package ai.nova.app.voice

import ai.nova.core.voice.ListenOptions
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RecognitionExtrasTest {
    @Test
    fun silenceIsPassedAsInt() {
        // Google читает эти значения через getIntExtra: Long раньше давал ClassCastException,
        // сервис брал 0 и обрывал фразу на первом вдохе.
        val numbers = RecognitionExtras.numbers(ListenOptions(silenceMillis = 2000))
        assertEquals(2000, numbers[RecognitionExtras.COMPLETE_SILENCE])
        assertEquals(1500, numbers[RecognitionExtras.POSSIBLY_COMPLETE_SILENCE])
        // Окно до первого слова: 1,2 с не хватало — человек не успевал заговорить после нажатия на сферу,
        // и Нова отвечала «не расслышала» на любой запрос.
        assertEquals(6000, numbers[RecognitionExtras.MINIMUM_LENGTH])
    }

    @Test
    fun silenceIsBounded() {
        assertEquals(500, RecognitionExtras.numbers(ListenOptions(silenceMillis = 0))[RecognitionExtras.COMPLETE_SILENCE])
        assertEquals(10_000, RecognitionExtras.numbers(ListenOptions(silenceMillis = 99_000))[RecognitionExtras.COMPLETE_SILENCE])
    }

    @Test
    fun dictationHasNoCommandHintsAndSingleVariant() {
        val dictation = ListenOptions(freeForm = true, biasing = listOf("Нова", "потратила"))
        assertEquals(emptyList(), RecognitionExtras.biasing(dictation))
        assertEquals(1, RecognitionExtras.numbers(dictation)[RecognitionExtras.MAX_RESULTS])

        val command = ListenOptions(biasing = listOf("Нова", "напомни"))
        assertEquals(listOf("Нова", "напомни"), RecognitionExtras.biasing(command))
        assertEquals(5, RecognitionExtras.numbers(command)[RecognitionExtras.MAX_RESULTS])
    }

    @Test
    fun beepsFollowMicSoundSetting() {
        assertTrue(RecognitionExtras.muteBeeps(ListenOptions(cueSounds = false)))
        assertTrue(!RecognitionExtras.muteBeeps(ListenOptions(cueSounds = true)))
    }
}
