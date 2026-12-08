package ai.nova.core.health

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant

/** Кольца с телефона приходят на часы в том же виде, в каком ушли. */
class WearRingsTest {
    @Test fun stateSurvivesTheWire() {
        val rings = ActivityRings.of(3_125)
        val at = Instant.ofEpochMilli(1_700_000_000_000)
        val decoded = WearRings.decode(WearRings.encode(WearRings.of(rings, at)))
        assertEquals(WearRings.State(steps = 3_125, activeMinutes = 28, calories = 94, distanceMeters = 2_188, at = at), decoded)
    }

    @Test fun brokenPayloadIsIgnored() {
        assertNull(WearRings.decode("не json".toByteArray()))
    }
}
