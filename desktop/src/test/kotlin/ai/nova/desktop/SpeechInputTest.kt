package ai.nova.desktop

import ai.nova.desktop.voice.SpeechInput
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Молчание и тихая речь: раньше тихий микрофон не проходил порог громкости, и Нова ждала
 * все 30 секунд, хотя Vosk уже разобрал фразу. Это и было «голосовые запросы отвечают долго».
 */
class SpeechInputTest {
    @Test
    fun `тишина без текста - не речь`() {
        assertFalse(SpeechInput.speechDetected(level = 100f, piece = "", partial = "", lastPartial = ""))
    }

    @Test
    fun `громкая речь сразу считается речью`() {
        assertTrue(SpeechInput.speechDetected(level = 900f, piece = "", partial = "", lastPartial = ""))
    }

    @Test
    fun `тихий микрофон, но Vosk разобрал слова - это речь`() {
        assertTrue(SpeechInput.speechDetected(level = 120f, piece = "", partial = "открой", lastPartial = ""))
        assertTrue(SpeechInput.speechDetected(level = 120f, piece = "звук", partial = "", lastPartial = "звук"))
    }

    @Test
    fun `тот же частичный результат не продлевает фразу`() {
        assertFalse(SpeechInput.speechDetected(level = 120f, piece = "", partial = "открой", lastPartial = "открой"))
    }
}
