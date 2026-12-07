package ai.nova.app.voice

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SystemSttLatchTest {
    @Test
    fun `одиночный сбой не переключает на офлайн`() {
        val latch = SystemSttLatch()
        latch.failed()
        assertFalse(latch.broken)
    }

    @Test
    fun `два сбоя подряд переключают на офлайн`() {
        val latch = SystemSttLatch()
        latch.failed()
        latch.failed()
        assertTrue(latch.broken)
    }

    @Test
    fun `удачный разбор возвращает системное распознавание`() {
        val latch = SystemSttLatch()
        repeat(3) { latch.failed() }
        assertTrue(latch.broken)
        latch.succeeded()
        assertFalse(latch.broken)
    }

    @Test
    fun `сбои считаются подряд, а не за всё время`() {
        val latch = SystemSttLatch()
        latch.failed()
        latch.succeeded()
        latch.failed()
        assertFalse(latch.broken)
    }
}
