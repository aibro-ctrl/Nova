package ai.nova.core.health

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Проверка связи с часами: обе стороны должны понимать один и тот же ответ. */
class WearLinkTest {

    @Test
    fun `ответ часов переживает кодирование`() {
        val pong = WearLink.Pong(model = "Galaxy Watch5", steps = 3125, pulse = 68, sleepHours = 7.2)
        val decoded = WearLink.decode(WearLink.encode(pong))
        assertEquals(pong.model, decoded?.model)
        assertEquals(pong.steps, decoded?.steps)
        assertEquals(pong.pulse, decoded?.pulse)
        assertEquals(pong.sleepHours, decoded?.sleepHours)
    }

    @Test
    fun `подпись ответа перечисляет только непустые цифры`() {
        assertEquals("шаги 1200 · сон 7.0 ч", WearLink.Pong(steps = 1200, sleepHours = 7.0).describe())
        assertEquals("шаги 0", WearLink.Pong().describe())
    }

    @Test
    fun `битый ответ не роняет приложение`() {
        assertNull(WearLink.decode("не json".toByteArray()))
    }
}
