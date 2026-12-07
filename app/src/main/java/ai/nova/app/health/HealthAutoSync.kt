package ai.nova.app.health

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Тихая отправка здоровья на компьютер по домашней сети.
 *
 * Вызывается, когда телефон появился в сети (человек пришёл домой, включил Wi-Fi), при запуске
 * приложения и после записи новых данных. Если человек вошёл в аккаунт, здоровье и так уезжает
 * зашифрованной синхронизацией — тогда по сети ничего не отправляем, чтобы не было двух копий.
 */
class HealthAutoSync(
    private val scope: CoroutineScope,
    private val signedIn: () -> Boolean,
    private val enabled: () -> Boolean,
    private val send: suspend () -> String?,
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    private var pending: Job? = null

    /** Не чаще одной попытки в [MIN_GAP_MS]: сеть может «дёргаться» несколько раз подряд. */
    private var lastAttempt = 0L

    fun requestSoon() {
        if (pending?.isActive == true) return
        val wait = (lastAttempt + MIN_GAP_MS - clock()).coerceAtLeast(0)
        pending = scope.launch {
            if (wait > 0) delay(wait)
            lastAttempt = clock()
            if (signedIn() || !enabled()) return@launch
            runCatching { send() }
        }
    }

    private companion object {
        /** Пять минут: за это время сеть успевает устояться, а батарея не тратится на поиски. */
        const val MIN_GAP_MS = 5 * 60 * 1000L
    }
}
