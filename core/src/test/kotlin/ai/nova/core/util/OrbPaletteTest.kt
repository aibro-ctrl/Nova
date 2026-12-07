package ai.nova.core.util

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** Одна сфера на всех устройствах: у каждого состояния свой цвет, ошибка — красная. */
class OrbPaletteTest {

    @Test fun everyStateHasItsOwnColor() {
        val states = listOf("IDLE", "LISTENING", "THINKING", "SPEAKING", "ERROR")
        val cores = states.map { OrbPalette.of(it).core }
        assertEquals(states.size, cores.distinct().size, "цвета состояний различаются: $cores")
    }

    @Test fun errorIsRed() {
        val error = OrbPalette.of("ERROR").core
        val red = (error shr 16 and 0xFF).toInt()
        val green = (error shr 8 and 0xFF).toInt()
        val blue = (error and 0xFF).toInt()
        assertTrue(red > 200 && green < 120 && blue < 120, "ошибка краснеет: ${Integer.toHexString(error.toInt())}")
    }

    @Test fun unknownStateFallsBackToCalmMint() {
        assertEquals(OrbPalette.of("IDLE"), OrbPalette.of("что-то новое"))
    }

    @Test fun idleTakesThemeColor() {
        val teal = 0xFF2F7D6AL
        val tone = OrbPalette.idleFor(teal)
        assertEquals(teal, tone.core, "ядро в покое — цвет оформления")
        assertNotEquals(tone.core, tone.top, "верх светлее основы")
        assertNotEquals(tone.core, tone.deep, "глубина темнее основы")
    }

    @Test fun equalizerIsWhiteInEveryState() {
        // Эквалайзер белый всегда: чёрная волна на светящейся сфере выглядела грязным пятном.
        val states = listOf("IDLE", "LISTENING", "THINKING", "SPEAKING", "ERROR", "неизвестно")
        for (state in states) assertEquals(0xFFFFFFFF, OrbPalette.of(state).ink, "штрихи белые: $state")
        // В покое фон — цвет оформления: он не влияет на цвет штрихов.
        assertEquals(0xFFFFFFFF, OrbPalette.idleFor(0xFFE8D9A0L).ink)
        assertEquals(0xFFFFFFFF, OrbPalette.idleFor(0xFF1E3A5FL).ink)
    }

    @Test fun watchKeepsItsOwnCalmColor() {
        // Часы не используют цвет темы: их покой остаётся мятным.
        assertEquals(0xFF7BD8C0, OrbPalette.of("IDLE").core)
    }
}
