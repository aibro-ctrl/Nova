package ai.nova.app

import ai.nova.app.health.HealthAutoSync
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Тихая отправка здоровья на компьютер: не мешает аккаунту, не долбит сеть и не молчит,
 * когда компьютер рядом.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class HealthAutoSyncTest {

    private class Clock { var now = 0L }

    @Test
    fun withAccountNothingIsSentOverWifi() = runTest {
        var sent = 0
        val auto = HealthAutoSync(
            scope = this,
            signedIn = { true },
            enabled = { true },
            send = { sent++; "Принято записей: 2" },
            clock = { 0L },
        )
        auto.requestSoon()
        advanceUntilIdle()
        assertEquals(0, sent, "аккаунт уже возит здоровье — по сети второй раз не отправляем")
    }

    @Test
    fun disabledTransferDoesNothing() = runTest {
        var sent = 0
        val auto = HealthAutoSync(this, { false }, { false }, { sent++; null }, { 0L })
        auto.requestSoon()
        advanceUntilIdle()
        assertEquals(0, sent, "выключенная передача не должна искать компьютер")
    }

    @Test
    fun withoutAccountDataGoesToComputer() = runTest {
        var sent = 0
        val auto = HealthAutoSync(this, { false }, { true }, { sent++; "Принято записей: 2" }, { 0L })
        auto.requestSoon()
        advanceUntilIdle()
        assertEquals(1, sent)
    }

    @Test
    fun repeatedRequestsDoNotHammerTheNetwork() = runTest {
        val clock = Clock()
        var sent = 0
        val auto = HealthAutoSync(this, { false }, { true }, { sent++; null }, { clock.now })

        auto.requestSoon()
        advanceUntilIdle()
        assertEquals(1, sent)

        // Сеть «дёрнулась» через минуту — попытка откладывается до конца пятиминутного окна.
        clock.now = 60_000L
        auto.requestSoon()
        runCurrent()
        assertEquals(1, sent, "в пределах пяти минут сразу ничего не отправляем")

        advanceTimeBy(4 * 60_000L + 1)
        assertEquals(2, sent, "как только окно прошло, данные уходят")
    }
}
