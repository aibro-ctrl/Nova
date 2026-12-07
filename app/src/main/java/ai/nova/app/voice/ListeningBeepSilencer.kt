package ai.nova.app.voice

import android.content.Context
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import ai.nova.core.util.Logger

/**
 * Тишина на время слушания. Сервис распознавания Google играет служебный «дзынь» при старте
 * и при неудаче, причём в поток уведомлений (USAGE_NOTIFICATION_EVENT) и без права выключить его
 * из запроса. Пока в настройках выключен «Звук микрофона», гасим на время слушания именно этот поток
 * и возвращаем прежнюю громкость сразу после — просьба «тихо» должна выполняться.
 */
internal object ListeningBeepSilencer {
    private const val TAG = "BeepSilencer"
    private const val PREFS = "nova_ducker"
    private const val KEY_SAVED = "beep_saved_notification"

    private val lock = Any()
    private var holders = 0
    private var saved = -1
    private val handler by lazy { Handler(Looper.getMainLooper()) }

    fun mute(context: Context) {
        synchronized(lock) {
            holders++
            if (saved >= 0) return
            val am = context.getSystemService(AudioManager::class.java) ?: return
            val current = runCatching { am.getStreamVolume(AudioManager.STREAM_NOTIFICATION) }.getOrNull() ?: return
            if (current <= 0) return
            saved = current
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putInt(KEY_SAVED, current).apply()
            runCatching { am.setStreamVolume(AudioManager.STREAM_NOTIFICATION, 0, 0) }
                .onFailure { Logger.w(TAG, "не удалось приглушить поток уведомлений: ${it.message}") }
        }
    }

    /**
     * Возврат громкости с задержкой: последний звук распознавателя приходит уже после конца сессии.
     * Вызывать можно сколько угодно раз — вернём ровно один раз, когда опустеет счётчик.
     */
    fun restoreLater(context: Context, delayMs: Long = 1500L) {
        synchronized(lock) {
            holders--
            if (holders > 0) return
            holders = 0
            val app = context.applicationContext
            handler.postDelayed({ restore(app) }, delayMs)
        }
    }

    private fun restore(context: Context) {
        synchronized(lock) {
            val prev = saved
            saved = -1
            if (prev < 0) return
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY_SAVED).apply()
            setNotificationVolume(context, prev)
        }
    }

    /** Приложение закрыли во время слушания — громкость осталась нулевой, возвращаем при запуске. */
    fun restoreStale(context: Context) {
        synchronized(lock) {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val prev = prefs.getInt(KEY_SAVED, -1)
            if (prev < 0) return
            prefs.edit().remove(KEY_SAVED).apply()
            setNotificationVolume(context, prev)
        }
    }

    private fun setNotificationVolume(context: Context, volume: Int) {
        val am = context.getSystemService(AudioManager::class.java) ?: return
        // Человек сам успел поменять громкость — его выбор важнее, не возвращаем.
        val now = runCatching { am.getStreamVolume(AudioManager.STREAM_NOTIFICATION) }.getOrNull()
        if (now == 0) runCatching { am.setStreamVolume(AudioManager.STREAM_NOTIFICATION, volume, 0) }
    }
}
