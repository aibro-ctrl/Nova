package ai.nova.core.auth

import ai.nova.core.util.TimeSource

/**
 * Защита входа от перебора пароля на самом устройстве.
 *
 * Сервер Supabase тоже ограничивает частоту запросов, но это видно только по ответу 429:
 * человек успевает десятки раз набрать пароль и не понимает, почему вход «сломался».
 * Здесь попытки считаются локально, а после нескольких неудач вход на время закрывается —
 * так проще и безопаснее: подбирать пароль вручную или скриптом через приложение не получится.
 *
 * Счётчик сбрасывается после успешного входа. Время хранится в миллисекундах от эпохи,
 * поэтому пауза переживает перезапуск приложения, если передать сохранённое значение
 * в [restore].
 */
class LoginThrottle(
    private val time: TimeSource,
    private val maxAttempts: Int = 5,
    private val windowMs: Long = 15 * 60_000,
    /** Паузы растут: 1 мин, 5 мин, 15 мин, дальше — 30 мин. */
    private val cooldownsMs: LongArray = longArrayOf(60_000, 5 * 60_000, 15 * 60_000, 30 * 60_000),
) {
    /** Моменты неудачных попыток, epoch millis. */
    private val failures = ArrayDeque<Long>()

    @Volatile
    private var lockedUntil: Long = 0
    private var strikes: Int = 0

    /** Сколько ещё нельзя пытаться войти, мс. 0 — можно. */
    fun lockRemainingMs(): Long {
        val left = lockedUntil - time.now().toEpochMilli()
        return if (left > 0) left else 0
    }

    fun locked(): Boolean = lockRemainingMs() > 0

    /** Сколько попыток осталось до паузы. */
    fun attemptsLeft(): Int {
        prune()
        return (maxAttempts - failures.size).coerceAtLeast(0)
    }

    /**
     * Записывает неудачную попытку. Когда попыток в окне стало слишком много, вход
     * закрывается на растущую паузу и возвращается её длительность, иначе 0.
     */
    @Synchronized
    fun registerFailure(): Long {
        val now = time.now().toEpochMilli()
        if (lockedUntil > now) return lockedUntil - now
        failures.addLast(now)
        prune()
        if (failures.size < maxAttempts) return 0
        failures.clear()
        strikes += 1
        val pause = cooldownsMs[(strikes - 1).coerceAtMost(cooldownsMs.lastIndex)]
        lockedUntil = now + pause
        return pause
    }

    @Synchronized
    fun registerSuccess() {
        failures.clear()
        strikes = 0
        lockedUntil = 0
    }

    /** Восстанавливает паузу после перезапуска приложения. */
    @Synchronized
    fun restore(untilEpochMs: Long) {
        if (untilEpochMs > time.now().toEpochMilli()) lockedUntil = untilEpochMs
    }

    fun lockedUntilEpochMs(): Long = lockedUntil

    private fun prune() {
        val cutoff = time.now().toEpochMilli() - windowMs
        while (failures.isNotEmpty() && failures.first() < cutoff) failures.removeFirst()
    }

    companion object {
        /** Пауза по умолчанию для экрана входа, если сервер ответил «слишком часто». */
        const val DEFAULT_COOLDOWN_MS = 60_000L
    }
}
