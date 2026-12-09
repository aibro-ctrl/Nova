package ai.nova.app.health

import ai.nova.app.settings.HealthSource
import org.junit.Assert.assertEquals
import org.junit.Test

/** Кольца активности: источник «Часы» не смешивается с шагами телефона, а Health Connect важнее счётчика. */
class HealthControllerTest {

    @Test
    fun watchSourceUsesOnlyWatchSteps() {
        val report = HealthConnectSource.Report(stepsToday = true, stepsTodayCount = 900)
        assertEquals(
            300,
            HealthController.stepsForRings(HealthSource.WATCH, report, watchSteps = 300, allSteps = 1200),
        )
    }

    @Test
    fun healthConnectStepsWinOverPhoneCounter() {
        val report = HealthConnectSource.Report(stepsToday = true, stepsTodayCount = 900)
        assertEquals(
            900,
            HealthController.stepsForRings(HealthSource.AUTO, report, watchSteps = 300, allSteps = 1200),
        )
    }

    @Test
    fun phoneCounterIsFallback() {
        val report = HealthConnectSource.Report(stepsToday = false)
        assertEquals(
            1200,
            HealthController.stepsForRings(HealthSource.PHONE, report, watchSteps = 300, allSteps = 1200),
        )
    }
}
