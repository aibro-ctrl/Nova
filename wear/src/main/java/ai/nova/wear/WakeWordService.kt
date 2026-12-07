package ai.nova.wear

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.speech.SpeechRecognizer
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Ожидание имени «Нова» без касания экрана.
 *
 * Часы слушают короткими сессиями и по услышанному имени открывают разговор. Работает,
 * пока включён переключатель на главном экране; микрофон живёт только в этой службе.
 *
 * Почему так, а не «слушать всегда»: непрерывный микрофон на часах съедает батарею за часы,
 * поэтому ожидание включается человеком и выключается одним касанием.
 */
class WakeWordService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var voice: WatchVoice? = null
    private var loop: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
        startForeground(NOTIFICATION_ID, notification())
        voice = WatchVoice(this)
        listening = true
        loop = scope.launch { waitForName() }
    }

    /** Слушаем фразу за фразой: система закрывает сессию по тишине, мы начинаем следующую. */
    private suspend fun waitForName() {
        val v = voice ?: return
        if (!v.available()) {
            stopSelf()
            return
        }
        while (listening) {
            val heard = oneTurn(v)
            if (heard && listening) {
                greet()
                delay(1_500)
            } else {
                // Пауза между сессиями: без неё служба распознавания не успевает освободиться.
                delay(350)
            }
        }
    }

    /** Одна сессия слушания: вернули true, если в ней прозвучало имя. */
    private suspend fun oneTurn(v: WatchVoice): Boolean {
        val answer = kotlinx.coroutines.CompletableDeferred<Boolean>()
        v.listen(
            onPartial = { text ->
                if (!answer.isCompleted && WakeWords.said(text)) {
                    v.stop()
                    answer.complete(true)
                }
            },
            onResult = { text ->
                if (!answer.isCompleted) answer.complete(text != null && WakeWords.said(text))
            },
            onError = {
                if (!answer.isCompleted) answer.complete(false)
            },
        )
        return kotlinx.coroutines.withTimeoutOrNull(15_000) { answer.await() } ?: false
    }

    /** Услышали имя: разбудили человека и открыли Нову — она сразу слушает, говорить можно без пауз. */
    private fun greet() {
        vibrate()
        runCatching {
            startActivity(
                Intent(this, WearActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            )
        }
    }

    private fun vibrate() {
        val v = if (Build.VERSION.SDK_INT >= 31) {
            getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            getSystemService(Vibrator::class.java)
        } ?: return
        runCatching {
            if (Build.VERSION.SDK_INT >= 26) {
                v.vibrate(VibrationEffect.createOneShot(120, VibrationEffect.DEFAULT_AMPLITUDE))
            } else {
                @Suppress("DEPRECATION")
                v.vibrate(120)
            }
        }
    }

    private fun notification() = NotificationCompat.Builder(this, CHANNEL)
        .setSmallIcon(android.R.drawable.ic_btn_speak_now)
        .setContentTitle("Жду «Нова»")
        .setContentText("Скажите имя — открою разговор")
        .setOngoing(true)
        .setSilent(true)
        .addAction(0, "Выключить", stopIntent())
        .build()

    private fun stopIntent() = PendingIntent.getService(
        this, 2,
        Intent(this, WakeWordService::class.java).setAction(ACTION_STOP),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            getSystemService(NotificationManager::class.java)?.createNotificationChannel(
                NotificationChannel(CHANNEL, "Ожидание «Нова»", NotificationManager.IMPORTANCE_LOW).apply {
                    setShowBadge(false)
                    setSound(null, null)
                },
            )
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    override fun onDestroy() {
        listening = false
        loop?.cancel()
        runCatching { voice?.stop() }
        voice = null
        runCatching { (getSystemService(NotificationManager::class.java))?.cancel(NOTIFICATION_ID) }
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "nova_wake_word"
        private const val NOTIFICATION_ID = 4212
        const val ACTION_STOP = "ai.nova.wear.WAKE_STOP"

        /** Служба сейчас работает: главный экран показывает это состоянием переключателя. */
        @Volatile
        var listening: Boolean = false
            private set

        /** Ожидание имени включено самим человеком: выключенное не поднимаем обратно. */
        private fun enabled(context: Context): Boolean =
            context.getSharedPreferences("nova_wear", Context.MODE_PRIVATE).getBoolean("wake", true)

        fun start(context: Context) {
            if (!enabled(context)) return
            runCatching { context.startForegroundService(Intent(context, WakeWordService::class.java)) }
        }

        /** На время разговора микрофон нужен самой Нове — ожидание имени уступает. */
        fun pause(context: Context) {
            if (!listening) return
            listening = false
            runCatching { context.stopService(Intent(context, WakeWordService::class.java)) }
        }

        fun resume(context: Context) {
            if (!listening) start(context)
        }

        fun stop(context: Context) {
            listening = false
            context.getSharedPreferences("nova_wear", Context.MODE_PRIVATE).edit().putBoolean("wake", false).apply()
            runCatching { context.startService(Intent(context, WakeWordService::class.java).setAction(ACTION_STOP)) }
            runCatching { context.stopService(Intent(context, WakeWordService::class.java)) }
        }
    }
}

/** Какие слова считаем обращением к Нове. */
object WakeWords {
    private val names = listOf("нова", "новa", "джарвис", "jarvis", "nova")

    /** В услышанном тексте есть имя. Частичные результаты приходят обрывками — сверяем по вхождению. */
    fun said(text: String): Boolean {
        val n = text.lowercase()
        return names.any { n.contains(it) }
    }
}
