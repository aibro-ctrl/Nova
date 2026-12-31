package ai.nova.app.reminders

import android.content.Context

/**
 * «Настойчивые» напоминания («напомни выпить таблетку пока не отмечу»): после срабатывания повторяются
 * с заданным интервалом (по умолчанию [INTERVAL_MINUTES] минут), пока не нажато «Готово», но не больше
 * [MAX_REPEATS] раз. Хранятся только на этом телефоне (в базе и на сервере этого признака нет),
 * текста напоминания здесь нет — только id, счётчик и интервал.
 */
class NagStore(context: Context) {
    private val prefs = context.getSharedPreferences("nova_nags", Context.MODE_PRIVATE)

    fun mark(id: String, intervalMinutes: Int = INTERVAL_MINUTES.toInt()) = prefs.edit()
        .putInt(id, 0)
        .putInt(intervalKey(id), intervalMinutes.coerceIn(1, 24 * 60))
        .apply()

    /** Сколько повторов уже было; null — напоминание не настойчивое. */
    fun repeats(id: String): Int? = if (prefs.contains(id)) prefs.getInt(id, 0) else null

    /** Интервал повтора в минутах; для старых записей без него — [INTERVAL_MINUTES]. */
    fun intervalMinutes(id: String): Int = prefs.getInt(intervalKey(id), INTERVAL_MINUTES.toInt()).coerceIn(1, 24 * 60)

    fun bump(id: String): Int = ((repeats(id) ?: 0) + 1).also { prefs.edit().putInt(id, it).apply() }

    fun clear(id: String) = prefs.edit().remove(id).remove(intervalKey(id)).apply()

    /** «Критично»: будильник с полным экраном и звуком, пока не нажато «Готово». */
    fun markCritical(id: String) = prefs.edit().putBoolean(key(id), true).apply()

    fun isCritical(id: String): Boolean = prefs.getBoolean(key(id), false)

    fun clearCritical(id: String) = prefs.edit().remove(key(id)).apply()

    private fun key(id: String) = "critical:$id"
    private fun intervalKey(id: String) = "every:$id"

    companion object {
        const val INTERVAL_MINUTES = 10L
        const val MAX_REPEATS = 6
    }
}
