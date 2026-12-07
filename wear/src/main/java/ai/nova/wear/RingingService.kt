package ai.nova.wear

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.Ringtone
import android.media.RingtoneManager
import android.os.Build
import android.os.IBinder
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.core.app.NotificationCompat
import ai.nova.core.health.WearFind
import com.google.android.gms.wearable.Wearable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * Часы звонят и вибрируют, пока их не найдут.
 *
 * Звон не прекращается сам: тишина через минуту означала бы, что часы опять «пропали».
 * Выключается только подтверждением на часах — кнопкой на экране или в уведомлении.
 */
class RingingService : Service() {

    private var tone: Ringtone? = null
    private var vibrator: Vibrator? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopRinging(found = true)
            return START_NOT_STICKY
        }
        // Передний сервис — чтобы звон не прервался, но и без него звон лучше, чем тишина.
        runCatching { startForeground(NOTIFICATION_ID, notification()) }
        startSound()
        startVibration()
        return START_STICKY
    }

    private fun startSound() {
        if (tone?.isPlaying == true) return
        val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
            ?: return
        val sound = RingtoneManager.getRingtone(this, uri) ?: return
        sound.audioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        // На часах звонок должен повторяться: человек ищет их по звуку, а не по одному «пик».
        if (Build.VERSION.SDK_INT >= 28) sound.isLooping = true
        runCatching { sound.play() }
        tone = sound
    }

    private fun startVibration() {
        val v = if (Build.VERSION.SDK_INT >= 31) {
            (getSystemService(VibratorManager::class.java))?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            getSystemService(Vibrator::class.java)
        } ?: return
        val pattern = longArrayOf(0, 400, 250, 400, 900)
        runCatching {
            if (Build.VERSION.SDK_INT >= 26) {
                v.vibrate(VibrationEffect.createWaveform(pattern, 1))
            } else {
                @Suppress("DEPRECATION")
                v.vibrate(pattern, 1)
            }
        }
        vibrator = v
    }

    private fun notification() = NotificationCompat.Builder(this, CHANNEL)
        .setSmallIcon(android.R.drawable.ic_lock_silent_mode_off)
        .setContentTitle("Я здесь")
        .setContentText("Нажмите, когда найдёте часы")
        .setOngoing(true)
        .setSilent(true)
        .setCategory(NotificationCompat.CATEGORY_ALARM)
        .setPriority(NotificationCompat.PRIORITY_HIGH)
        .setContentIntent(
            PendingIntent.getActivity(
                this, 0,
                Intent(this, FindWatchActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            ),
        )
        .addAction(0, "Нашёл", stopIntent())
        .build()

    private fun stopIntent() = PendingIntent.getService(
        this, 1,
        Intent(this, RingingService::class.java).setAction(ACTION_STOP),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    /** Тихо: человек нашёл часы. Телефону сообщаем, что поиск окончен. */
    private fun stopRinging(found: Boolean) {
        runCatching { tone?.stop() }
        tone = null
        runCatching { vibrator?.cancel() }
        vibrator = null
        if (found) notifyFound()
        stopForegroundCompat()
        stopSelf()
    }

    private fun notifyFound() {
        scope.launch {
            runCatching {
                val nodes = Wearable.getNodeClient(this@RingingService).connectedNodes.await()
                nodes.forEach { node ->
                    runCatching {
                        Wearable.getMessageClient(this@RingingService)
                            .sendMessage(node.id, WearFind.STOP, ByteArray(0)).await()
                    }
                }
            }
        }
    }

    private fun stopForegroundCompat() {
        if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_REMOVE) else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
        runCatching { (getSystemService(NotificationManager::class.java))?.cancel(NOTIFICATION_ID) }
    }

    override fun onCreate() {
        super.onCreate()
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) {
            manager?.createNotificationChannel(
                NotificationChannel(CHANNEL, "Поиск часов", NotificationManager.IMPORTANCE_HIGH).apply {
                    setShowBadge(false)
                    setSound(null, null)
                },
            )
        }
    }

    override fun onDestroy() {
        runCatching { tone?.stop() }
        runCatching { vibrator?.cancel() }
        super.onDestroy()
    }

    private suspend fun <T> com.google.android.gms.tasks.Task<T>.await(): T = suspendCancellableCoroutine { cont ->
        addOnSuccessListener { if (cont.isActive) cont.resume(it) }
        addOnFailureListener { if (cont.isActive) cont.cancel(it) }
        addOnCanceledListener { if (cont.isActive) cont.cancel() }
    }

    companion object {
        private const val CHANNEL = "nova_find_watch"
        private const val NOTIFICATION_ID = 4211
        const val ACTION_STOP = "ai.nova.wear.FIND_STOP"

        /** Выключить звон: человек нашёл часы. */
        fun stop(context: Context) {
            context.startService(Intent(context, RingingService::class.java).setAction(ACTION_STOP))
        }
    }
}
