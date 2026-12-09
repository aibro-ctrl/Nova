package ai.nova.core.auth

import ai.nova.core.util.FixedTimeSource
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LoginThrottleTest {
    private val time = FixedTimeSource(Instant.parse("2026-12-10T10:00:00Z"))

    @Test fun `few wrong passwords do not lock`() {
        val throttle = LoginThrottle(time)
        repeat(4) { assertEquals(0, throttle.registerFailure()) }
        assertFalse(throttle.locked())
        assertEquals(1, throttle.attemptsLeft())
    }

    @Test fun `fifth wrong password locks for a minute`() {
        val throttle = LoginThrottle(time)
        repeat(4) { throttle.registerFailure() }
        assertEquals(60_000, throttle.registerFailure())
        assertTrue(throttle.locked())
        assertEquals(60_000, throttle.lockRemainingMs())

        time.advanceMillis(59_000)
        assertTrue(throttle.locked())
        time.advanceMillis(1_001)
        assertFalse(throttle.locked())
    }

    @Test fun `repeated lockouts grow`() {
        val throttle = LoginThrottle(time)
        repeat(5) { throttle.registerFailure() }
        time.advanceMillis(61_000)
        repeat(4) { throttle.registerFailure() }
        assertEquals(5 * 60_000, throttle.registerFailure())
    }

    @Test fun `success resets counters`() {
        val throttle = LoginThrottle(time)
        repeat(4) { throttle.registerFailure() }
        throttle.registerSuccess()
        assertEquals(5, throttle.attemptsLeft())
        repeat(4) { assertEquals(0, throttle.registerFailure()) }
        assertFalse(throttle.locked())
    }

    @Test fun `restore keeps a saved pause`() {
        val throttle = LoginThrottle(time)
        throttle.restore(time.now().toEpochMilli() + 30_000)
        assertEquals(30_000, throttle.lockRemainingMs())
    }
}
