package ai.nova.core.qr

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** QR одинаково рисуется и читается на телефоне, часах и компьютере. */
class QrCodesTest {

    /** Рисует код в «кадр камеры»: белое поле, модули чёрным, масштаб как у экрана. */
    private fun frame(text: String, scale: Int = 6, margin: Int = 2): Pair<IntArray, Int> {
        val qr = QrCodes.encode(text)
        val side = (qr.size + margin * 2) * scale
        val pixels = IntArray(side * side) { 0xFFFFFFFF.toInt() }
        for (y in 0 until qr.size) for (x in 0 until qr.size) {
            if (!qr.isDark(x, y)) continue
            for (dy in 0 until scale) for (dx in 0 until scale) {
                val px = (x + margin) * scale + dx
                val py = (y + margin) * scale + dy
                pixels[py * side + px] = 0xFF000000.toInt()
            }
        }
        return pixels to side
    }

    @Test fun payloadSurvivesRoundTrip() {
        val text = "nova://health/123456"
        val (pixels, side) = frame(text)
        assertEquals(text, QrCodes.decode(pixels, side, side))
    }

    @Test fun emptyFrameIsNotRead() {
        val pixels = IntArray(64 * 64) { 0xFFFFFFFF.toInt() }
        assertNull(QrCodes.decode(pixels, 64, 64))
    }

    @Test fun sameTextGivesSamePatternAndDifferentTextDiffers() {
        val a = QrCodes.encode("nova://link/ABCD2345")
        val b = QrCodes.encode("nova://link/ABCD2345")
        val c = QrCodes.encode("nova://link/ABCD2346")
        assertNotNull(a)
        assertTrue(a.size >= 21, "размер кода: ${a.size}")
        assertEquals(dump(a), dump(b))
        assertNotEquals(dump(a), dump(c))
    }

    private fun dump(qr: QrMatrix): String =
        (0 until qr.size).joinToString("/") { y -> (0 until qr.size).joinToString("") { x -> if (qr.isDark(x, y)) "1" else "0" } }
}
