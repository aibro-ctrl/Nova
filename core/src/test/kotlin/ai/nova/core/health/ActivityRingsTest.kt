package ai.nova.core.health

import org.junit.Assert.assertEquals
import org.junit.Test

/** Кольца активности считаются из шагов: ничего внешнего для этого не нужно. */
class ActivityRingsTest {
    @Test fun emptyDayGivesZeroRings() {
        assertEquals(ActivityRings.Rings(), ActivityRings.of(0))
    }

    @Test fun ringsGrowWithSteps() {
        val rings = ActivityRings.of(2_200)
        assertEquals(2_200, rings.steps)
        assertEquals(20, rings.activeMinutes)
        assertEquals(66, rings.calories)
        assertEquals(1_540, rings.distanceMeters)
    }

    @Test fun negativeStepsCountAsZero() {
        assertEquals(ActivityRings.Rings(), ActivityRings.of(-50))
    }

    @Test fun progressIsClamped() {
        val rings = ActivityRings.Rings(steps = 9_000)
        assertEquals(1f, rings.progress(rings.steps, ActivityRings.STEPS_GOAL))
        assertEquals(0.5f, rings.progress(3_000, ActivityRings.STEPS_GOAL))
        assertEquals(0f, rings.progress(3_000, 0))
    }
}
