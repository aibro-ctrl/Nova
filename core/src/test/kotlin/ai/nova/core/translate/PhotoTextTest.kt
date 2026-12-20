package ai.nova.core.translate

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PhotoTextTest {
    @Test fun detectsForeignAndRussianText() {
        assertTrue(PhotoText.needsRussianTranslation("Hello world! Where is the station?"))
        assertTrue(PhotoText.needsRussianTranslation("Bonjour le monde"))
        assertFalse(PhotoText.needsRussianTranslation("Прочитайте этот текст внимательно."))
        assertFalse(PhotoText.needsRussianTranslation("Цена 250 ₽, скидка 10%"))
    }

    @Test fun splitsLongTextIntoChunks() {
        val chunks = PhotoText.chunks((1..10).joinToString("\n") { "Строка $it " + "а".repeat(30) }, max = 50)
        assertTrue(chunks.size > 1)
        assertTrue(chunks.all { it.length <= 50 })
        assertEquals(10, chunks.sumOf { Regex("Строка").findAll(it).count() })
    }

    @Test fun parsesGoogleTranslateResponse() {
        val body = """[[["Привет, мир! ","Hello world! ",null,null,10],["Где станция?","Where is the station?",null,null,3]],null,"en"]"""
        val parsed = GoogleTranslate(HttpClient(MockEngine { respond("") })).parse(body)
        assertEquals("Привет, мир! Где станция?", parsed)
    }

    @Test fun translatesThroughGoogleEndpoint() = runTest {
        val urls = ArrayList<String>()
        val http = HttpClient(MockEngine { r ->
            val u = r.url.toString()
            urls += u
            val q = Regex("""[?&]q=([^&]*)""").find(u)?.groupValues?.get(1).orEmpty()
            val out = when {
                q.contains("Hello") -> """[[["Привет ","Hello ",null,null,1]],null,"en"]"""
                else -> """[[["мир","world",null,null,1]],null,"en"]"""
            }
            respond(out, HttpStatusCode.OK, headersOf("Content-Type", "application/json; charset=utf-8"))
        })
        val result = assertNotNull(GoogleTranslate(http).toRussian("Hello world"))
        assertTrue(result.contains("Привет"), result)
        assertTrue(urls.single().startsWith("https://translate.googleapis.com/translate_a/single"), urls.toString())
        assertTrue(urls.single().contains("tl=ru"), urls.toString())
    }

    @Test fun failedTranslationReturnsNull() = runTest {
        val http = HttpClient(MockEngine { respond("", HttpStatusCode.ServiceUnavailable) })
        assertNull(GoogleTranslate(http).toRussian("Hello world"))
    }

    @Test fun choosesEnglishOcrOverCyrillicGarbage() {
        val ru = PhotoText.OcrCandidate("rus", "папе! на карте. Насмешки в адрес Вэнса на мероприятии", 55)
        val en = PhotoText.OcrCandidate("eng", "See how Vance responded to hecklers. Analysis. Out of office. 2:26", 82)
        assertEquals(en.text, PhotoText.chooseOcr(listOf(ru, en)))
    }

    @Test fun choosesRussianOcrForRussianText() {
        val ru = PhotoText.OcrCandidate("rus", "Прочитайте этот текст внимательно и сохраните документ.", 84)
        val en = PhotoText.OcrCandidate("eng", "npouuraume 3mom mekcm", 48)
        assertEquals(ru.text, PhotoText.chooseOcr(listOf(ru, en)))
    }

    @Test fun cropsDarkSidebarAndKeepsMainContent() {
        // 180 колонок: 45 тёмных (боковая панель), затем 135 светлых (статья).
        val luma = IntArray(180) { if (it < 45) 45 else 245 }
        val range = assertNotNull(PhotoText.mainContentColumns(luma))
        assertTrue(range.first >= 44, range.toString())
        assertTrue(range.last == 179, range.toString())
        assertNull(PhotoText.mainContentColumns(IntArray(180) { 245 }), "на светлом фото обрезать нечего")
    }

    @Test fun cleansOcrNoiseAndEmptyLines() {
        val cleaned = PhotoText.cleanOcr("  See how Vance responded   to hecklers \n\n---\n  ©) 2:26  \n")
        assertEquals("See how Vance responded to hecklers\n2:26", cleaned)
    }

    @Test fun composesParagraphsAndDropsFragmentsAndGarbage() {
        fun l(t: String, top: Int, h: Int = 22, conf: Int = 88, left: Int = 40, right: Int = 360) =
            PhotoText.OcrLine(t, left, top, right, top + h, conf)
        val lines = listOf(
            // Обрывок прошлой статьи сверху.
            l("to the war-torn country specifically to target", 0),
            l("vulnerable children and impoverished families,", 20),
            l("experts say", 40),
            // Заголовок и лид.
            l("CNN Exclusive", 100, h = 20),
            l("Trump demanded answers for flailing probes in 'retribution", 130, h = 34, conf = 92),
            l("campaign' during heated call with AG Blanche and others", 166, h = 34, conf = 92),
            l("Investigation targets include former FBI Director James Comey,", 220, h = 18),
            l("former CIA Director John Brennan and top officials involved", 240, h = 18),
            l("in the 2023 FBI search of the president's home", 260, h = 18),
            l("Bessent seethes and makes a Mar-a-Lago visit after Lutnick", 320, h = 24),
            l("blames him in Nvidia scandal", 346, h = 24),
            // Мусор снизу.
            l("2:26", 455, h = 16, conf = 90, left = 300, right = 340),
            l("нова-3.10.0", 470, h = 10, conf = 55),
            l("333", 490, h = 14, conf = 5),
            l("OEM & *", 510, h = 12, conf = 15),
            l("а а", 530, h = 12, conf = 40),
        )
        val composed = PhotoText.composeOcr(lines, imageWidth = 400, imageHeight = 560)
        assertTrue(composed.startsWith("CNN Exclusive"), composed)
        assertTrue(composed.contains("Trump demanded answers for flailing probes"), composed)
        assertFalse(composed.contains("war-torn"), "обрывок сверху остался: $composed")
        assertFalse(composed.contains("нова-3.10.0") || composed.contains("OEM") || composed.contains("333") || composed.contains("2:26"), "мусор остался: $composed")
        assertTrue(composed.contains("\n\n"), "абзацы не разделены: $composed")
    }

    @Test fun preparesEnglishNewsTermsForTranslation() {
        val src = "Trump demanded answers for flailing probes in 'retribution campaign' during call with AG Blanche"
        val ready = PhotoText.prepareForTranslation(src)
        assertTrue(ready.contains("failing investigations"), ready)
        assertTrue(ready.contains("campaign of revenge"), ready)
        assertTrue(ready.contains("Attorney General Blanche"), ready)
        val targets = PhotoText.prepareForTranslation("Investigation targets include former FBI Director James Comey")
        assertTrue(targets.startsWith("The list of investigation targets includes"), targets)
        assertEquals("Прочитайте текст", PhotoText.prepareForTranslation("Прочитайте текст"))
        val bessent = PhotoText.prepareForTranslation("Bessent seethes and makes a Mar-a-Lago visit after Lutnick blames him in Nvidia scandal, ex-CLA director")
        assertTrue(bessent.contains("is indignant"), bessent)
        assertTrue(bessent.contains("visits Mar-a-Lago"), bessent)
        assertTrue(bessent.contains("ex-CIA director"), bessent)
    }

    @Test fun chooseOcrKeepsParagraphBreaks() {
        val text = "CNN Exclusive\n\nTrump demanded answers\n\nBessent seethes"
        val chosen = PhotoText.chooseOcr(listOf(PhotoText.OcrCandidate("eng", text, 90)))
        assertEquals(text, chosen)
    }

    @Test fun confidentMixedLanguageOcrWinsOverPartialSingleLanguage() {
        val mixed = PhotoText.OcrCandidate("rus+eng", "ПРИВЕТ 123\n\nHELLO NOVA", 96)
        val engOnly = PhotoText.OcrCandidate("eng", "MPUBET 123\n\nHELLO NOVA", 83)
        val rusOnly = PhotoText.OcrCandidate("rus", "ПРИВЕТ 123", 55)
        assertEquals(mixed.text, PhotoText.chooseOcr(listOf(rusOnly, engOnly, mixed)))
    }
}
