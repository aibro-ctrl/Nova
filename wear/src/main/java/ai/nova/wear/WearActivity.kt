package ai.nova.wear

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Главный экран часов — это разговор с Новой. Ни кнопок, ни подписей: только фирменная сфера.
 *
 * Одно касание — говорю, второе — Нова замолкает и останавливается. Ответ приходит с телефона
 * и читается вслух; сфера при этом двигается, поэтому состояние видно без слов.
 * Шаги и пульс по-прежнему уходят телефону, но тихо, без экрана и без нажатий.
 */
/** Сколько знаков ещё читается по дуге вокруг сферы: дальше подсказка уходит в окно. */
private const val ARC_LIMIT = 34

/** Экраны часов: разговор и здоровье. */
private const val PAGES = 2
private const val HEALTH_PAGE = 1
private const val CHAT_PAGE = 0

class WearActivity : ComponentActivity() {

    private val health by lazy { WatchHealth(this) }
    private val sender by lazy { WatchSender(this) }
    private val voice by lazy { WatchVoice(this) }
    private val chat by lazy { WatchChat(this) }
    private var tts: TextToSpeech? = null

    private var mode by mutableStateOf(OrbMode.IDLE)
    private var level by mutableStateOf(0f)
    private var lastQuestion by mutableStateOf("")
    /** Строка под сферой: что случилось, если разговор не начался или ответ не пришёл. */
    private var notice by mutableStateOf("")
    /** Идёт проверка: повторное долгое нажатие не должно запускать вторую. */
    private var checking by mutableStateOf(false)

    /** Что часы собрали в последний раз — этим живёт экран здоровья. */
    private var sample by mutableStateOf<ai.nova.core.health.WearHealth.Sample?>(null)
    /** Чем закончилась отправка телефону: «отправлено», «телефон не подключён». */
    private var sampleStatus by mutableStateOf("")
    /** Идёт измерение: пульс читается несколько секунд, кнопку на это время не дёргаем. */
    private var measuring by mutableStateOf(false)

    private var listenJob: Job? = null
    private var askJob: Job? = null
    private var resetJob: Job? = null

    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
        // Разрешение на микрофон выдали только что — ожидание имени можно включать.
        if (granted[Manifest.permission.RECORD_AUDIO] == true) WakeWordService.start(this)
    }

    private val micPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startListening() else flashError()
    }

    /** Разрешения спрашиваем один раз при открытии: микрофон, шаги, пульс и уведомление об ожидании. */
    private fun askPermissions() {
        val wanted = buildList {
            if (Build.VERSION.SDK_INT >= 29) add(Manifest.permission.ACTIVITY_RECOGNITION)
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
            add(Manifest.permission.BODY_SENSORS)
            add(Manifest.permission.RECORD_AUDIO)
        }.filter { ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }
        if (wanted.isNotEmpty()) permissions.launch(wanted.toTypedArray())
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        askPermissions()
        initTts()
        setContent {
            NovaWearTheme {
                WatchPager(
                    onPageChange = { page -> if (page == HEALTH_PAGE) refreshHealth() },
                    chat = {
                        WatchScreen(
                            mode = mode,
                            level = level,
                            notice = notice,
                            onTap = { onOrbTap() },
                            onLongPress = { showCheck() },
                        )
                    },
                    health = {
                        WatchHealthScreen(
                            sample = sample,
                            status = sampleStatus,
                            measuring = measuring,
                            onRefresh = { refreshHealth() },
                        )
                    },
                )
            }
        }
        // Ожидание имени включаем сами: приложение открыли — значит, человек им пользуется.
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            WakeWordService.start(this)
        }
        // Шаги и пульс уходят телефону при открытии — без отдельной кнопки и без экрана.
        refreshHealth()
    }

    /**
     * Долгое нажатие — проверка часов: что на них работает, а что нет.
     * Нужна, чтобы на новых часах и в эмуляторе было видно, где именно обрыв: микрофон,
     * распознавание, связь с телефоном или датчики.
     */
    private fun showCheck() {
        if (checking) return
        checking = true
        lifecycleScope.launch {
            val lines = buildList {
                add("Распознавание речи: " + if (voice.available()) "есть" else "нет (нужно Google-приложение)")
                add("Микрофон: " + if (micAllowed()) "разрешён" else "нет разрешения")
                add("Телефон: " + if (chat.phoneConnected()) "подключён" else "не подключён")
                val sensors = buildList {
                    if (health.hasSteps()) add("шаги")
                    if (health.hasPulse()) add("пульс")
                }.joinToString(" и ").ifEmpty { "нет" }
                add("Датчики: $sensors")
                add("Озвучка: " + if (tts != null) "есть" else "нет")
            }
            notice = lines.joinToString("\n")
            vibrate()
            checking = false
        }
    }

    /**
     * Снять показания и отправить телефону. Тихо: без нажатий и без экрана.
     * Результат остаётся в [sample] и [sampleStatus] — его показывает экран здоровья.
     */
    private fun refreshHealth() {
        if (measuring) return
        measuring = true
        lifecycleScope.launch {
            val fresh = runCatching { health.sample() }.getOrNull()
            if (fresh != null) sample = fresh
            sampleStatus = when {
                fresh == null -> "Датчики не ответили"
                else -> runCatching { sender.send(fresh) }.getOrElse { "Телефон не подключён" }
            }
            measuring = false
        }
    }

    private fun micAllowed(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    /** Одно касание сферы: начали говорить или остановили всё, что сейчас происходит. */
    private fun onOrbTap() {
        when (mode) {
            OrbMode.LISTENING -> stopEverything()
            OrbMode.SPEAKING -> stopEverything()
            OrbMode.THINKING -> {
                // Передумал: ответ уже не ждём, сфера возвращается в покой.
                askJob?.cancel()
                stopEverything()
            }
            OrbMode.IDLE, OrbMode.ERROR -> startListening()
        }
    }

    private fun startListening(attempt: Int = 1) {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            micPermission.launch(Manifest.permission.RECORD_AUDIO)
            return
        }
        // На часах без Google-приложения распознавания нет: молчать об этом нельзя, иначе выглядит как поломка.
        if (!voice.available()) {
            explain("На этих часах нет распознавания речи. Скажите Нове на телефоне.")
            return
        }
        // Пока говорим мы, ожидание имени не нужно: иначе часы услышат сами себя.
        WakeWordService.pause(this)
        stopSpeaking()
        resetJob?.cancel()
        listenJob?.cancel()
        lastQuestion = ""
        notice = ""
        level = 0f
        mode = OrbMode.LISTENING
        var partial = ""
        voice.listen(
            onPartial = { text -> partial = text },
            onResult = { text ->
                val said = (text ?: partial).trim()
                if (said.isEmpty()) flashError() else ask(said)
            },
            onError = { code ->
                // Ожидание имени держало распознаватель: он освобождается не мгновенно.
                // Пара попыток после короткой паузы лучше, чем «не расслышала» на ровном месте.
                if (code == SpeechRecognizer.ERROR_RECOGNIZER_BUSY && attempt < BUSY_RETRIES) {
                    lifecycleScope.launch {
                        delay(BUSY_RETRY_MS)
                        if (mode == OrbMode.LISTENING) startListening(attempt + 1)
                    }
                } else {
                    // Ошибку распознавания показываем словами: вибрация без объяснения выглядит как поломка.
                    explain(
                        when (code) {
                            SpeechRecognizer.ERROR_NO_MATCH -> "Не расслышала. Скажите ещё раз."
                            SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Не дождалась голоса. Попробуйте снова."
                            SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT ->
                                "Распознаванию нужна сеть или офлайн-модель в Google-приложении."
                            // Часть движков сообщает о тишине этим кодом, а не «не расслышала».
                            SpeechRecognizer.ERROR_SERVER_DISCONNECTED ->
                                "Распознавание оборвалось. Попробуйте ещё раз."
                            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Нет разрешения на микрофон: включите его в настройках часов."
                            else -> "Распознавание не сработало. Попробуйте ещё раз."
                        },
                    )
                }
            },
            onLevel = { value -> level = value },
        )
    }

    private fun ask(question: String) {
        lastQuestion = question
        mode = OrbMode.THINKING
        askJob = lifecycleScope.launch {
            val outcome = chat.ask(question)
            if (!outcome.ok) {
                // Текст объясняет причину: «телефон не подключён», «Нова не ответила».
                explain(outcome.text)
                return@launch
            }
            speak(outcome.text)
        }
    }

    private fun speak(text: String) {
        val engine = tts
        if (engine == null || text.isBlank()) {
            // Озвучки на часах нет — ответ показываем словами, а не только вибрацией.
            explain(text.ifBlank { "Ответ пришёл, но озвучки на этих часах нет." })
            return
        }
        mode = OrbMode.SPEAKING
        runCatching { engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, UTTERANCE) }
    }

    /** Ответ дочитан: сфера успокаивается и снова ждёт имени. */
    private fun goIdle() {
        mode = OrbMode.IDLE
        level = 0f
        // Подсказку держим, пока человек не начнёт заново: иначе причина исчезает через секунду.

        WakeWordService.resume(this)
    }

    private fun stopEverything() {
        runCatching { voice.stop() }
        stopSpeaking()
        askJob?.cancel()
        level = 0f
        goIdle()
    }

    private fun stopSpeaking() {
        runCatching { tts?.stop() }
    }

    /** Сказать, что случилось: строка под сферой, озвучка и короткая вибрация. */
    private fun explain(text: String) {
        notice = text
        vibrate()
        val engine = tts
        if (engine != null) runCatching { engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, UTTERANCE) }
        flashError()
    }

    /** Ошибка без слов: короткая вибрация, сфера на секунду меняет цвет. */
    private fun flashError() {
        vibrate()
        mode = OrbMode.ERROR
        resetJob?.cancel()
        // Красный держим подольше перекраски: цвет успевает прочитаться, а не мигнуть.
        resetJob = lifecycleScope.launch {
            delay(1600)
            if (mode == OrbMode.ERROR) goIdle()
        }
    }

    private fun vibrate() {
        val v = if (Build.VERSION.SDK_INT >= 31) {
            getSystemService(android.os.VibratorManager::class.java)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            getSystemService(android.os.Vibrator::class.java)
        } ?: return
        runCatching {
            if (Build.VERSION.SDK_INT >= 26) {
                v.vibrate(android.os.VibrationEffect.createOneShot(80, android.os.VibrationEffect.DEFAULT_AMPLITUDE))
            } else {
                @Suppress("DEPRECATION")
                v.vibrate(80)
            }
        }
    }

    private fun initTts() {
        tts = TextToSpeech(this) { status ->
            if (status == TextToSpeech.SUCCESS) {
                tts?.language = Locale("ru", "RU")
                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {
                        runOnUiThread { mode = OrbMode.SPEAKING }
                    }

                    override fun onDone(utteranceId: String?) {
                        runOnUiThread { goIdle() }
                    }

                    @Deprecated("Старый метод интерфейса: нужен для старых движков озвучки")
                    override fun onError(utteranceId: String?) {
                        runOnUiThread { flashError() }
                    }
                })
            } else {
                tts = null
            }
        }
    }

    override fun onPause() {
        // Ушли с экрана — микрофон выключаем, ожидание имени возвращаем.
        runCatching { voice.stop() }
        stopEverything()
        super.onPause()
    }

    override fun onDestroy() {
        runCatching { voice.stop() }
        runCatching { tts?.stop() }
        runCatching { tts?.shutdown() }
        tts = null
        super.onDestroy()
    }

    private companion object {
        const val UTTERANCE = "nova-watch"

        /** Сколько раз пробуем начать слушать, пока распознаватель занят ожиданием имени. */
        const val BUSY_RETRIES = 3
        const val BUSY_RETRY_MS = 400L
    }
}

/**
 * Два экрана часов: разговор и здоровье. Листаются вбок свайпом, а точки внизу — те же экраны
 * по нажатию: на маленьком экране свайп не всегда очевиден, кнопка-точка подсказывает, что рядом есть второй экран.
 */
@Composable
private fun WatchPager(
    onPageChange: (Int) -> Unit,
    chat: @Composable () -> Unit,
    health: @Composable () -> Unit,
) {
    val pager = rememberPagerState { PAGES }
    val scope = rememberCoroutineScope()
    LaunchedEffect(pager) {
        snapshotFlow { pager.settledPage }.collect(onPageChange)
    }
    Box(Modifier.fillMaxSize()) {
        HorizontalPager(state = pager, modifier = Modifier.fillMaxSize()) { page ->
            when (page) {
                HEALTH_PAGE -> health()
                else -> chat()
            }
        }
        PageDots(
            count = PAGES,
            current = pager.currentPage,
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 4.dp),
            onSelect = { page -> scope.launch { pager.animateScrollToPage(page) } },
        )
    }
}

/** Точки-переключатели: две маленькие, но с площадкой под палец и подсказкой для озвучки. */
@Composable
private fun PageDots(count: Int, current: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.Center) {
        repeat(count) { page ->
            val active = page == current
            Box(
                modifier = Modifier
                    .size(width = 24.dp, height = 20.dp)
                    .clickable { onSelect(page) }
                    .semantics { contentDescription = if (page == HEALTH_PAGE) "Здоровье" else "Разговор" },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier
                        .size(if (active) 6.dp else 4.dp)
                        .clip(CircleShape)
                        .background(if (active) Color(0xFF7BD8C0) else Color(0xFF57635F)),
                )
            }
        }
    }
}

/**
 * Экран здоровья: что часы собирают и куда это уходит.
 *
 * Показываем ровно те показатели, которые часы умеют читать сами, и строку о том, что с ними
 * происходит дальше. Сон приходит с телефона — поэтому здесь он честно «—», а не выдуманное число.
 */
@Composable
private fun WatchHealthScreen(
    sample: ai.nova.core.health.WearHealth.Sample?,
    status: String,
    measuring: Boolean,
    onRefresh: () -> Unit,
) {
    val c = MaterialTheme.colorScheme
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(start = 26.dp, end = 26.dp, top = 30.dp, bottom = 26.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("Здоровье", style = MaterialTheme.typography.titleSmall, color = Color(0xFF7BD8C0))
        Spacer(Modifier.height(6.dp))
        Metric("Шаги", sample?.steps?.takeIf { it > 0 }?.toString() ?: "—", c.onSurface)
        Metric("Пульс", sample?.pulse?.takeIf { it > 0 }?.let { "$it" } ?: "—", c.onSurface)
        // Сон часы не измеряют: его считает телефон, поэтому так и подписано.
        Metric(
            "Сон",
            sample?.sleepHours?.takeIf { it > 0.0 }?.let { String.format(Locale.US, "%.1f ч", it) } ?: "с телефона",
            c.onSurfaceVariant,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            if (measuring) "Меряю…" else status.ifBlank { "Данных пока нет" },
            style = MaterialTheme.typography.bodySmall.copy(fontSize = 9.sp, lineHeight = 11.sp),
            color = c.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(8.dp))
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(14.dp))
                .background(Color(0xFF1B2624))
                .clickable(enabled = !measuring) { onRefresh() }
                .padding(horizontal = 14.dp, vertical = 6.dp),
        ) {
            Text(
                "Обновить",
                style = MaterialTheme.typography.labelMedium,
                color = if (measuring) c.onSurfaceVariant else Color(0xFF7BD8C0),
            )
        }
    }
}

/** Строка показателя: подпись слева, значение справа — так цифры видно, не читая подписи. */
@Composable
private fun Metric(title: String, value: String, valueColor: Color) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.bodyMedium, color = valueColor)
    }
}

/**
 * Весь экран — одна сфера: касание в любом месте запускает или останавливает разговор.
 *
 * Подсказка не ложится поверх сферы: короткая идёт дугой вокруг неё, длинная — отдельным окном.
 * По дуге фраза из нескольких строк не читается, поэтому её видно окном, которое можно листать.
 */
@Composable
private fun WatchScreen(mode: OrbMode, level: Float, notice: String, onTap: () -> Unit, onLongPress: () -> Unit) {
    val asCard = notice.isNotBlank() && (notice.length > ARC_LIMIT || notice.contains('\n'))
    Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    // Касание — разговор, долгое нажатие — проверка часов: так видно, что именно не работает.
                    detectTapGestures(
                        onTap = { onTap() },
                        onLongPress = { onLongPress() },
                    )
                }
                .background(Color.Transparent),
            contentAlignment = Alignment.Center,
        ) {
            // С окном сфера уходит выше и становится меньше: текст читается, а разговор остаётся узнаваемым.
            NovaOrb(
                mode = mode,
                level = level,
                size = if (asCard) 116.dp else 176.dp,
                modifier = if (asCard) Modifier.align(Alignment.TopCenter).padding(top = 18.dp) else Modifier.align(Alignment.Center),
            )
            if (notice.isNotBlank() && !asCard) {
                ArcText(
                    text = notice,
                    radius = 100.dp,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            if (asCard) {
                NoticeCard(
                    text = notice,
                    modifier = Modifier.align(Alignment.BottomCenter).padding(start = 8.dp, end = 8.dp, bottom = 22.dp),
                )
            }
        }
    }
}

/**
 * Текст по дуге вокруг сферы: каждая буква стоит на окружности и повёрнута по касательной,
 * поэтому строка повторяет окружность и не наезжает на сферу. Так читаются короткие подсказки.
 */
@Composable
private fun ArcText(text: String, radius: Dp, modifier: Modifier = Modifier) {
    val measurer = rememberTextMeasurer()
    val style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp, fontWeight = FontWeight.Medium)
    val color = Color(0xFF9DB5AE)
    val glyphs = remember(text, style) { text.map { ch -> measurer.measure(AnnotatedString(ch.toString()), style) } }
    Canvas(modifier.semantics { contentDescription = text }) {
        val r = radius.toPx()
        if (r <= 0f || glyphs.isEmpty()) return@Canvas
        // Ширина буквы в радианах: дуга равна ширине, делённой на радиус.
        val steps = glyphs.map { it.size.width.toFloat() / r }
        // Строку ведём от левого верха окружности через верх к правому верху: так фраза читается.
        var angle = -PI.toFloat() / 2f - steps.sum() / 2f
        glyphs.forEachIndexed { index, glyph ->
            angle += steps[index] / 2f
            val x = center.x + r * cos(angle)
            val y = center.y + r * sin(angle)
            rotate(degrees = angle * 180f / PI.toFloat() + 90f, pivot = Offset(x, y)) {
                drawText(
                    textLayoutResult = glyph,
                    color = color,
                    topLeft = Offset(x - glyph.size.width / 2f, y - glyph.size.height / 2f),
                )
            }
            angle += steps[index] / 2f
        }
    }
}

/** Окно с читаемым текстом: длинную подсказку не втискиваем на экран, а даём пролистать. */
@Composable
private fun NoticeCard(text: String, modifier: Modifier = Modifier) {
    Surface(color = Color(0xF016211F), shape = RoundedCornerShape(18.dp), modifier = modifier) {
        Text(
            text,
            style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp, lineHeight = 14.sp),
            color = Color(0xFFD3E5E0),
            textAlign = TextAlign.Center,
            modifier = Modifier
                .heightIn(max = 132.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 9.dp),
        )
    }
}

@Composable
internal fun NovaWearTheme(content: @Composable () -> Unit) {
    val colors = androidx.compose.material3.darkColorScheme(
        primary = Color(0xFF7BD8C0),
        onPrimary = Color(0xFF06251E),
        background = Color(0xFF0C1412),
        surface = Color(0xFF121C1A),
        onSurface = Color(0xFFE6F1EE),
        surfaceVariant = Color(0xFF1B2624),
        outline = Color(0xFF57635F),
    )
    MaterialTheme(colorScheme = colors, content = content)
}
