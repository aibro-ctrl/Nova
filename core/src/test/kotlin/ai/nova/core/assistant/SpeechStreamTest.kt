package ai.nova.core.assistant

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Ответ режется на фразы: первая звучит сразу, длинные куски не заставляют синтез ждать. */
class SpeechStreamTest {

    @Test fun splitsBySentenceEnds() {
        assertEquals(
            listOf("Привет!", "Как дела?", "Отлично."),
            SpeechStream.sentences("Привет! Как дела? Отлично."),
        )
    }

    @Test fun keepsDecimalsAndTime() {
        assertEquals(listOf("Встреча в 7.30 утра."), SpeechStream.sentences("Встреча в 7.30 утра."))
    }

    @Test fun tailWithoutDotIsSpoken() {
        assertEquals(listOf("Готово.", "Проверьте"), SpeechStream.sentences("Готово. Проверьте"))
    }

    @Test fun longSentenceIsCutIntoSpeakablePieces() {
        val long = "Сегодня очень много дел, " + (1..40).joinToString(", ") { "дело номер $it" } + "."
        val parts = SpeechStream.sentences(long)
        assertTrue(parts.size > 1, "длинная фраза разрезана: $parts")
        assertTrue(parts.all { it.length <= 221 }, parts.map { it.length }.toString())
        assertTrue(parts.joinToString(" ").contains("дело номер 40"), "ничего не потерялось")
    }

    @Test fun firstLongSentenceStartsSpeakingAtClause() {
        val text = "Космос — это огромный мир, который состоит из множества галактик, звёзд, планет и туманностей."
        val parts = SpeechStream.sentences(text, allowFirstClause = true)
        assertEquals("Космос — это огромный мир,", parts.first())
        assertEquals(text, parts.joinToString(" "))
    }

    @Test fun shortFirstSentenceIsNotSplitAtClause() {
        val text = "Привет, как дела? Отлично."
        assertEquals(
            listOf("Привет, как дела?", "Отлично."),
            SpeechStream.sentences(text, allowFirstClause = true),
        )
    }

    @Test fun emptyTextGivesNoChunks() {
        assertTrue(SpeechStream.sentences("").isEmpty())
        assertTrue(SpeechStream.sentences("   ").isEmpty())
    }
}
