package ai.nova.core.health

import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull

/** Передача здоровья на компьютер: данные, отпечаток изменений и код в виде QR. */
class HealthTransferTest {

    private val entries = listOf(
        HabitEntry("steps-2026-12-06", Vitals.STEPS, "Шаги", 4321.0, Instant.parse("2026-12-06T15:00:00Z")),
        HabitEntry("pulse-1", Vitals.PULSE, "Пульс", 68.0, Instant.parse("2026-12-06T15:05:00Z")),
    )

    @Test fun entriesSurviveTransfer() {
        val back = HealthTransfer.decode(HealthTransfer.encode(entries))
        assertEquals(entries.size, back.size)
        assertEquals(entries.first().id, back.first().id)
        assertEquals(entries.first().amount, back.first().amount)
        assertEquals(entries.first().at, back.first().at)
    }

    @Test fun brokenPayloadIsIgnored() {
        assertEquals(emptyList(), HealthTransfer.decode("не json"))
        assertEquals(emptyList(), HealthTransfer.decode("""{"version":1}"""))
        assertEquals(emptyList(), HealthTransfer.decode("[1,2,3]"))
    }

    @Test fun fingerprintChangesWithData() {
        val same = entries.map { it.copy() }
        assertEquals(HealthTransfer.fingerprint(entries), HealthTransfer.fingerprint(same.reversed()))
        val changed = entries.mapIndexed { i, e -> if (i == 0) e.copy(amount = 5000.0) else e }
        assertNotEquals(HealthTransfer.fingerprint(entries), HealthTransfer.fingerprint(changed))
    }

    @Test fun qrCarriesOnlyTheCode() {
        val text = HealthTransfer.qrText("123456")
        assertEquals("nova://health/123456", text)
        assertEquals("123456", HealthTransfer.codeFromQr(text))
        assertEquals("123456", HealthTransfer.codeFromQr("nova://health/123456\n"))
    }

    @Test fun foreignQrIsRejected() {
        assertNull(HealthTransfer.codeFromQr("nova://link/ABCD2345"))
        assertNull(HealthTransfer.codeFromQr("https://example.com/123456"))
        assertNull(HealthTransfer.codeFromQr("nova://health/12"))
    }
}
