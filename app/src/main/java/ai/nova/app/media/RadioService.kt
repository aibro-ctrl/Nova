package ai.nova.app.media

import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.net.wifi.WifiManager
import android.os.Build
import android.os.PowerManager
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import ai.nova.app.R
import ai.nova.app.reminders.Notifications
import ai.nova.core.skills.RadioCatalog
import ai.nova.core.skills.RadioStation
import ai.nova.core.util.Logger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Интернет-радио Нова: поток играет в фоне с уведомлением «Пауза / Стоп / Следующая».
 * Медиасессия принимает кнопки гарнитуры и голосовые «пауза», «продолжи», «следующая».
 */
class RadioService : Service() {
    private var player: MediaPlayer? = null
    private var session: MediaSession? = null
    private var station: RadioStation? = null
    /** Играет песню из каталога, а не станцию: «дальше» не переключает станции, уведомление подписано иначе. */
    private var music = false
    private var focus: AudioFocusRequest? = null
    /** Пока поток играет, процессор и Wi-Fi не засыпают вместе с экраном — иначе радио обрывается через несколько минут. */
    private var wifiLock: WifiManager.WifiLock? = null
    /** Пауза из-за звонка или навигатора: когда звук вернут — продолжаем. */
    private var resumeOnGain = false
    private val attrs: AudioAttributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()

    /** Что делать при потере и возврате звука (звонок, навигатор). */
    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS -> { resumeOnGain = false; pause() }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> if (player?.isPlaying == true) { resumeOnGain = true; pause() }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> player?.let { runCatching { it.setVolume(0.3f, 0.3f) } }
            AudioManager.AUDIOFOCUS_GAIN -> {
                player?.let { runCatching { it.setVolume(1f, 1f) } }
                if (resumeOnGain) {
                    resumeOnGain = false
                    player?.let { p -> runCatching { p.start() }.onSuccess { holdWifi(); state(PlaybackState.STATE_PLAYING); station?.let { foreground(it, playing = true) } } }
                }
            }
        }
    }

    /** Один запрос фокуса на всё время работы: новый на каждую станцию отнимал фокус у самого себя. */
    @androidx.annotation.RequiresApi(26)
    private fun focusRequest(): AudioFocusRequest = focus ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setAudioAttributes(attrs)
        .setOnAudioFocusChangeListener(focusListener)
        .build().also { focus = it }

    private fun requestFocus() {
        val am = getSystemService(AudioManager::class.java) ?: return
        if (Build.VERSION.SDK_INT >= 26) am.requestAudioFocus(focusRequest())
        else @Suppress("DEPRECATION") am.requestAudioFocus(focusListener, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN)
    }

    private fun abandonFocus() {
        val am = getSystemService(AudioManager::class.java) ?: return
        if (Build.VERSION.SDK_INT >= 26) focus?.let { am.abandonAudioFocusRequest(it) }
        else @Suppress("DEPRECATION") am.abandonAudioFocus(focusListener)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        session = MediaSession(this, "NovaRadio").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() { station?.let { play(it) } }
                override fun onPause() = pause()
                override fun onStop() = stopAll()
                override fun onSkipToNext() = next()
            })
            isActive = true
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> { stopAll(); return START_NOT_STICKY }
            ACTION_PAUSE -> { if (player?.isPlaying == true) pause() else station?.let { play(it) }; return START_NOT_STICKY }
            // «Продолжи музыку»: тот же поток с того же места (у станции — с живого эфира).
            ACTION_RESUME -> {
                val s = station
                if (s != null) {
                    if (player == null) play(s)
                    else {
                        requestFocus(); holdWifi()
                        player?.let { runCatching { it.start() } }
                        state(PlaybackState.STATE_PLAYING)
                        foreground(s, playing = true)
                    }
                }
                return START_NOT_STICKY
            }
            ACTION_NEXT -> { next(); return START_NOT_STICKY }
        }
        music = intent?.getBooleanExtra(EXTRA_MUSIC, false) ?: music
        val name = intent?.getStringExtra(EXTRA_NAME)
        val url = intent?.getStringExtra(EXTRA_URL)
        if (name == null || url == null) { if (player == null) stopSelf(); return START_NOT_STICKY }
        play(RadioStation(name, url))
        return START_NOT_STICKY
    }

    private fun play(s: RadioStation) {
        station = s
        current = s
        foreground(s, playing = true)
        player?.release()
        resumeOnGain = false
        requestFocus()
        holdWifi()
        player = MediaPlayer().apply {
            setAudioAttributes(attrs)
            runCatching { setWakeMode(this@RadioService, PowerManager.PARTIAL_WAKE_LOCK) }
            setOnPreparedListener { mp ->
                mp.start()
                state(PlaybackState.STATE_PLAYING)
                pendingResult?.complete(true)
            }
            setOnErrorListener { _, what, extra ->
                Logger.w(TAG, "Поток не играет: $what/$extra")
                pendingResult?.complete(false)
                stopAll()
                true
            }
            runCatching {
                setDataSource(s.url)
                prepareAsync()
            }.onFailure { pendingResult?.complete(false); stopAll() }
        }
        state(PlaybackState.STATE_BUFFERING)
    }

    private fun holdWifi() {
        if (wifiLock?.isHeld == true) return
        wifiLock = runCatching {
            applicationContext.getSystemService(WifiManager::class.java)
                ?.let { manager ->
                    // HIGH_PERF устарел в Android 10: там для радио есть LOW_LATENCY.
                    val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                    } else {
                        @Suppress("DEPRECATION")
                        WifiManager.WIFI_MODE_FULL_HIGH_PERF
                    }
                    manager.createWifiLock(mode, "nova:radio")?.apply { setReferenceCounted(false); acquire() }
                }
        }.getOrNull()
    }

    private fun releaseWifi() {
        runCatching { wifiLock?.takeIf { it.isHeld }?.release() }
        wifiLock = null
    }

    private fun pause() {
        player?.let { runCatching { it.pause() } }
        releaseWifi()
        state(PlaybackState.STATE_PAUSED)
        station?.let { foreground(it, playing = false) }
    }

    private fun next() {
        // У песни нет «следующей станции»: встроенный плеер играет один фрагмент.
        if (music) return
        val list = RadioCatalog.POPULAR.map { it.second }
        val i = list.indexOfFirst { it.url == station?.url }
        play(list[(i + 1).mod(list.size)])
    }

    private fun state(s: Int) {
        playing = s == PlaybackState.STATE_PLAYING || s == PlaybackState.STATE_BUFFERING
        session?.setPlaybackState(
            PlaybackState.Builder().setState(s, PlaybackState.PLAYBACK_POSITION_UNKNOWN, 1f)
                .setActions(PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_STOP or PlaybackState.ACTION_SKIP_TO_NEXT)
                .build(),
        )
    }

    private fun action(a: String) = PendingIntent.getService(this, a.hashCode(), Intent(this, RadioService::class.java).setAction(a), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun foreground(s: RadioStation, playing: Boolean) {
        val n = NotificationCompat.Builder(this, Notifications.CHANNEL_MEDIA)
            .setSmallIcon(R.drawable.ic_stat_nova)
            .setContentTitle(s.name)
            .setContentText(if (playing) if (music) "Нова · музыка" else "Радио · Нова" else "Пауза")
            .setOngoing(playing)
            .setSilent(true)
            .addAction(0, if (playing) "Пауза" else "Играть", action(ACTION_PAUSE))
            .apply { if (!music) addAction(0, "Следующая", action(ACTION_NEXT)) }
            .addAction(0, "Стоп", action(ACTION_STOP))
            .setDeleteIntent(action(ACTION_STOP))
            .build()
        try {
            ServiceCompat.startForeground(this, Notifications.RADIO_ID, n, if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK else 0)
        } catch (e: Exception) {
            Logger.w(TAG, "Радио не может работать в фоне", e)
        }
    }

    private fun stopAll() {
        releaseWifi()
        player?.let { runCatching { it.stop() }; it.release() }
        player = null
        current = null
        abandonFocus()
        resumeOnGain = false
        state(PlaybackState.STATE_STOPPED)
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        releaseWifi()
        playing = false
        abandonFocus()
        player?.release()
        player = null
        current = null
        session?.release()
        session = null
        super.onDestroy()
    }

    companion object {
        private const val TAG = "Radio"
        private const val ACTION_STOP = "ai.nova.radio.STOP"
        private const val ACTION_PAUSE = "ai.nova.radio.PAUSE"
        private const val ACTION_NEXT = "ai.nova.radio.NEXT"
        private const val ACTION_RESUME = "ai.nova.radio.RESUME"
        private const val EXTRA_NAME = "name"
        private const val EXTRA_URL = "url"
        private const val EXTRA_MUSIC = "music"

        @Volatile var current: RadioStation? = null
            private set
        /** Звук сейчас идёт (станция выбрана и не на паузе). На паузе [current] остаётся, а «дальше» не должно переключать станцию. */
        @Volatile var playing: Boolean = false
            private set
        @Volatile private var pendingResult: CompletableDeferred<Boolean>? = null

        /** Запускает станцию и ждёт, пока поток начнёт играть (до 12 секунд). */
        suspend fun play(context: Context, station: RadioStation, music: Boolean = false): Boolean {
            val result = CompletableDeferred<Boolean>()
            pendingResult = result
            val ok = runCatching {
                ContextCompat.startForegroundService(
                    context,
                    Intent(context, RadioService::class.java)
                        .putExtra(EXTRA_NAME, station.name)
                        .putExtra(EXTRA_URL, station.url)
                        .putExtra(EXTRA_MUSIC, music),
                )
            }.isSuccess
            if (!ok) return false
            return withTimeoutOrNull(12_000) { result.await() } ?: (current?.url == station.url)
        }

        /** Продолжить музыку, которую Нова поставила на паузу. false — ставить нечего. */
        fun resume(context: Context): Boolean {
            if (current == null) return false
            if (playing) return true
            val ok = runCatching {
                ContextCompat.startForegroundService(context, Intent(context, RadioService::class.java).setAction(ACTION_RESUME))
            }.isSuccess
            return ok
        }

        fun stop(context: Context): Boolean {
            val was = current != null
            if (was) runCatching { context.startService(Intent(context, RadioService::class.java).setAction(ACTION_STOP)) }
            return was
        }
    }
}
