package ai.nova.app.media

import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.hardware.camera2.CameraManager
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import ai.nova.app.R
import ai.nova.app.reminders.Notifications
import ai.nova.core.util.Logger

/**
 * Громкий сигнал: сработал таймер Нова или «Нова, где ты?». Звучит через поток будильника
 * (слышно и в беззвучном режиме), до касания «Стоп» или минуту.
 *
 * При поиске телефона включает фонарик ровным светом (без мигания): частое переключение
 * заставляло системные уведомления прыгать, и попасть в «Стоп» было почти невозможно.
 */
class RingService : Service() {
    private var player: MediaPlayer? = null
    private val handler = Handler(Looper.getMainLooper())
    private var restoreVolume: Int? = null
    /** Горящий фонарик поиска телефона: id камеры, чтобы погасить его при остановке. */
    private var torchCamera: String? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) { stopAll(); return START_NOT_STICKY }
        val title = intent?.getStringExtra(EXTRA_TITLE) ?: "Нова"
        val text = intent?.getStringExtra(EXTRA_TEXT).orEmpty()
        val loud = intent?.getBooleanExtra(EXTRA_LOUD, false) == true
        val alarmId = intent?.getStringExtra(EXTRA_ALARM_ID)
        val flashTorch = intent?.getBooleanExtra(EXTRA_FLASH, false) == true
        // Повторный запуск того же поиска (например, событие пришло и по Realtime, и при синхронизации)
        // не должен заново дёргать уведомление и фонарик.
        if (flashTorch && startedAt > 0) return START_NOT_STICKY
        val stop = PendingIntent.getService(this, 0, Intent(this, RingService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val snooze = alarmId?.let { id ->
            PendingIntent.getBroadcast(
                this, id.hashCode(),
                Intent(this, ai.nova.app.reminders.AlarmReceiver::class.java)
                    .setAction(ai.nova.app.reminders.NovaAlarms.ACTION_SNOOZE)
                    .putExtra(ai.nova.app.reminders.NovaAlarms.EXTRA_ID, id),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        }
        val n = NotificationCompat.Builder(this, Notifications.CHANNEL_ALARMS)
            .setSmallIcon(R.drawable.ic_stat_nova)
            .setContentTitle(title)
            .setContentText(text.ifBlank { "Коснитесь, чтобы остановить" })
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(stop)
            .setDeleteIntent(stop)
            .addAction(0, "Стоп", stop)
            .apply { if (snooze != null) addAction(0, "Ещё 5 минут", snooze) }
            .build()
        try {
            ServiceCompat.startForeground(this, Notifications.RING_ID, n, if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK else 0)
        } catch (e: Exception) {
            Logger.w(TAG, "Не удалось показать сигнал", e)
            Notifications.notifySafely(this, Notifications.RING_ID, n)
        }
        // Сначала снимаем старые задачи, потом зажигаем фонарик — иначе он погаснет сразу.
        handler.removeCallbacksAndMessages(null)
        startedAt = SystemClock.elapsedRealtime()
        play(loud)
        // Фонарик — только для «Нова, где ты?»: будильник не должен светить в глаза.
        if (flashTorch) torchOn()
        // Будильник звенит до «Стоп» (или пять минут), таймер — полторы: успеть подойти и выключить.
        handler.postDelayed({ stopAll() }, if (loud) 5 * 60_000L else 90_000L)
        return START_NOT_STICKY
    }

    private fun play(loud: Boolean) {
        player?.release()
        val audio = getSystemService(AudioManager::class.java)
        if (loud && audio != null) {
            // Повторный вызов не должен запомнить уже выкрученную на максимум громкость.
            if (restoreVolume == null) restoreVolume = audio.getStreamVolume(AudioManager.STREAM_ALARM)
            runCatching { audio.setStreamVolume(AudioManager.STREAM_ALARM, audio.getStreamMaxVolume(AudioManager.STREAM_ALARM), 0) }
        }
        val uri = RingtoneManager.getActualDefaultRingtoneUri(this, RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
        player = runCatching {
            MediaPlayer().apply {
                setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                setDataSource(this@RingService, uri)
                isLooping = true
                prepare()
                start()
            }
        }.onFailure { Logger.w(TAG, "Сигнал не проигрывается", it) }.getOrNull()
    }

    /**
     * Ровный фонарик на время поиска телефона. Светит до «Стоп» или [TORCH_TIMEOUT_MS],
     * а потом гаснет сам — чтобы телефон не грелся, если его ищут долго.
     */
    private fun torchOn() {
        val cm = getSystemService(CameraManager::class.java) ?: return
        val id = runCatching {
            cm.cameraIdList.firstOrNull {
                cm.getCameraCharacteristics(it).get(android.hardware.camera2.CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            }
        }.getOrNull() ?: return
        torchCamera = id
        runCatching { cm.setTorchMode(id, true) }
        handler.postDelayed({ torchOff() }, TORCH_TIMEOUT_MS)
    }

    private fun torchOff() {
        val id = torchCamera ?: return
        torchCamera = null
        runCatching { getSystemService(CameraManager::class.java)?.setTorchMode(id, false) }
    }

    private fun stopAll() {
        handler.removeCallbacksAndMessages(null)
        torchOff()
        player?.let { runCatching { it.stop() }; it.release() }
        player = null
        restoreVolume?.let { v -> runCatching { getSystemService(AudioManager::class.java)?.setStreamVolume(AudioManager.STREAM_ALARM, v, 0) } }
        restoreVolume = null
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        Notifications.cancel(this, Notifications.RING_ID)
        startedAt = 0L
        ai.nova.app.reminders.NovaAlarms(this).clearRinging()
        stopSelf()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        torchOff()
        player?.release()
        player = null
        // Систему могли остановить без «Стоп» — громкость будильника всё равно возвращаем.
        restoreVolume?.let { v -> runCatching { getSystemService(AudioManager::class.java)?.setStreamVolume(AudioManager.STREAM_ALARM, v, 0) } }
        restoreVolume = null
        startedAt = 0L
        ai.nova.app.reminders.NovaAlarms(this).clearRinging()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "Ring"
        private const val ACTION_STOP = "ai.nova.ring.STOP"
        const val EXTRA_TITLE = "title"
        const val EXTRA_TEXT = "text"
        const val EXTRA_LOUD = "loud"
        /** id будильника Нова: к сигналу добавляется кнопка «Ещё 5 минут». */
        const val EXTRA_ALARM_ID = "alarm_id"
        /** Мигать фонариком: только «Нова, где ты?», не будильники. */
        const val EXTRA_FLASH = "flash"
        /** Сколько горит фонарик поиска: дольше — только греет телефон. */
        private const val TORCH_TIMEOUT_MS = 90_000L

        /** Сигнал звенит прямо сейчас — по нему «стоп» и «выключи будильник» глушат звук. */
        @Volatile
        private var startedAt = 0L

        fun isRinging(): Boolean = startedAt > 0 && SystemClock.elapsedRealtime() - startedAt < 10 * 60_000L

        fun start(context: Context, title: String, text: String, loud: Boolean, snoozeAlarmId: String? = null, flash: Boolean = false): Boolean = runCatching {
            ContextCompat.startForegroundService(
                context,
                Intent(context, RingService::class.java).putExtra(EXTRA_TITLE, title).putExtra(EXTRA_TEXT, text)
                    .putExtra(EXTRA_LOUD, loud).putExtra(EXTRA_FLASH, flash)
                    .apply { if (snoozeAlarmId != null) putExtra(EXTRA_ALARM_ID, snoozeAlarmId) },
            )
        }.onFailure { Logger.w(TAG, "Сигнал не запустился", it) }.isSuccess

        fun stop(context: Context) {
            runCatching { context.startService(Intent(context, RingService::class.java).setAction(ACTION_STOP)) }
        }
    }
}
