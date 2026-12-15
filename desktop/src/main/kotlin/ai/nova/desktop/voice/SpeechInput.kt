package ai.nova.desktop.voice

import ai.nova.core.data.NovaJson
import ai.nova.core.util.Logger
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.vosk.LibVosk
import org.vosk.LogLevel
import org.vosk.Model
import org.vosk.Recognizer
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.util.zip.ZipInputStream
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.TargetDataLine

/**
 * Распознавание речи без интернета: микрофон → Vosk (та же русская модель, что на телефоне).
 * Модель вшита в установщик; если её нет (запуск из исходников) — скачивается один раз в папку данных.
 */
class SpeechInput(private val dataDir: File) {
    sealed interface ModelState {
        data object Ready : ModelState
        data object Missing : ModelState
        data class Downloading(val percent: Int) : ModelState
        data class Failed(val message: String) : ModelState
    }

    /** Выбранный микрофон (id из [AudioDevices]); пусто — устройство по умолчанию. */
    @Volatile var deviceId: String = ""

    @Volatile private var model: Model? = null
    @Volatile private var stopRequested = false
    /** Только один поток может держать микрофон: два одновременно — и Windows отдаёт «устройство занято». */
    private val captureLock = Any()

    private fun bundled(): File? = System.getProperty("compose.application.resources.dir")?.let { File(it, MODEL_DIR) }?.takeIf(::complete)
    private val downloaded: File get() = File(dataDir, MODEL_DIR)
    private fun complete(dir: File) = File(dir, "am/final.mdl").exists() && File(dir, "conf/model.conf").exists()

    fun modelDir(): File? = bundled() ?: downloaded.takeIf(::complete)

    /**
     * Есть ли чем слушать. Сохранённый микрофон мог отключиться (Bluetooth-гарнитура), но системный
     * при этом работает — поэтому пропавшее устройство не должно отключать голос целиком.
     */
    fun hasMicrophone(): Boolean {
        if (deviceId.isNotBlank() && AudioDevices.inputs().any { it.id == deviceId }) return true
        return runCatching { AudioSystem.isLineSupported(javax.sound.sampled.DataLine.Info(TargetDataLine::class.java, FORMAT)) }
            .getOrDefault(false)
    }

    /** Открывает микрофон; если сохранённый не отвечает — переключается на системный до конца сеанса. */
    private fun openMic(): CaptureLine {
        val opened = AudioDevices.openCapture(deviceId, FORMAT)
        if (opened.deviceId != deviceId) deviceId = opened.deviceId
        return opened.line
    }

    /** Скачивает модель (~45 МБ) с сайта Vosk, если её нет ни в установщике, ни в папке данных. */
    fun ensureModel(progress: (Int) -> Unit): Boolean {
        if (modelDir() != null) return true
        stopRequested = false
        val tmp = File(dataDir, "$MODEL_DIR.zip.part")
        return runCatching {
            val conn = URI(MODEL_URL).toURL().openConnection() as HttpURLConnection
            conn.connectTimeout = 15_000; conn.readTimeout = 30_000
            if (conn.responseCode != 200) throw java.io.IOException("Сервер модели ответил ${conn.responseCode}")
            val total = conn.contentLengthLong
            conn.inputStream.use { input ->
                tmp.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    var read = 0L
                    while (true) {
                        if (stopRequested) throw InterruptedException("Скачивание отменено")
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n); read += n
                        if (total > 0) progress((read * 100 / total).toInt())
                    }
                }
            }
            val target = downloaded
            target.deleteRecursively()
            val root = dataDir.canonicalFile
            ZipInputStream(tmp.inputStream()).use { zip ->
                while (true) {
                    val e = zip.nextEntry ?: break
                    // В архиве всё лежит в папке модели; кладём содержимое в нашу папку и не даём выйти за её пределы.
                    val rel = e.name.substringAfter('/', "")
                    if (rel.isEmpty()) continue
                    val out = File(target, rel).canonicalFile
                    if (!out.path.startsWith(root.path)) continue
                    if (e.isDirectory) out.mkdirs() else { out.parentFile.mkdirs(); out.outputStream().use { zip.copyTo(it) } }
                }
            }
            tmp.delete()
            complete(target)
        }.onFailure { tmp.delete(); Logger.w(TAG, "Модель речи не скачалась", it) }.getOrDefault(false)
    }

    /** Загрузить модель в память заранее (1–3 с); true — готово к распознаванию. */
    fun prepare(): Boolean = loadModel() != null

    val loaded: Boolean get() = model != null

    /** Освободить память модели при выходе. */
    fun close() {
        stopRequested = true
        synchronized(this) { runCatching { model?.close() }; model = null }
    }

    @Synchronized
    private fun loadModel(): Model? {
        model?.let { return it }
        val dir = modelDir() ?: return null
        val started = System.currentTimeMillis()
        return runCatching {
            LibVosk.setLogLevel(LogLevel.WARNINGS)
            Model(dir.absolutePath).also {
                model = it
                Logger.i(TAG, "Модель речи загружена за ${System.currentTimeMillis() - started} мс")
            }
        }.onFailure { Logger.e(TAG, "Модель речи не загрузилась", it) }.getOrNull()
    }

    fun stop() { stopRequested = true }

    /**
     * Слушает одну фразу: заканчивает после паузы 0,9 с (если уже говорили), через 8 с тишины или по [stop].
     * [onPartial] — текст по ходу и уровень громкости 0…1. Возвращает распознанный текст (может быть пустым).
     */
    fun listen(onPartial: (String, Float) -> Unit): String = synchronized(captureLock) { listenLocked(onPartial) }

    private fun listenLocked(onPartial: (String, Float) -> Unit): String {
        val t0 = System.currentTimeMillis()
        val m = loadModel() ?: throw IllegalStateException("Модель речи не установлена")
        val tModel = System.currentTimeMillis()
        stopRequested = false
        val line = openMic()
        val tMic = System.currentTimeMillis()
        val text = StringBuilder()
        Recognizer(m, RATE.toFloat()).use { rec ->
            line.start()
            try {
                val buf = ByteArray(RATE / 10 * 2) // 100 мс
                var silentMs = 0
                var spoke = false
                var totalMs = 0
                var lastPartial = ""
                while (!stopRequested) {
                    val n = line.read(buf, 0, buf.size)
                    if (n <= 0) continue
                    totalMs += 100
                    val level = rms(buf, n)
                    val finished = rec.acceptWaveForm(buf, n)
                    val piece = if (finished) json(rec.result, "text") else ""
                    val partial = json(rec.partialResult, "partial")
                    if (piece.isNotEmpty()) text.append(piece).append(' ')
                    // Микрофон часто тихий: слова уже распознаны, а порог громкости не пройден.
                    // Раньше такая фраза ждала полные 30 секунд, хотя текст был готов через секунду.
                    // Речью считаем и заметный звук, и новый разобранный текст.
                    val speaking = speechDetected(level, piece, partial, lastPartial)
                    if (speaking) { spoke = true; silentMs = 0 } else silentMs += 100
                    lastPartial = partial
                    onPartial((text.toString() + partial).trim(), (level / 5000f).coerceIn(0f, 1f))
                    if (spoke && silentMs >= END_SILENCE_MS) break
                    if (!spoke && totalMs >= NO_SPEECH_MS) break
                    if (totalMs >= MAX_MS) break
                }
            } finally {
                runCatching { line.stop(); line.close() }
            }
            json(rec.finalResult, "text").takeIf { it.isNotEmpty() }?.let { text.append(it) }
        }
        val result = text.toString().trim()
        val tEnd = System.currentTimeMillis()
        Logger.i(
            TAG,
            "Распознавание за ${tEnd - t0} мс (модель ${tModel - t0} мс, микрофон ${tMic - tModel} мс, " +
                "речь ${tEnd - tMic} мс): «$result»",
        )
        return result
    }

    /**
     * Ожидание имени: микрофон и распознаватель открываются один раз и слушают непрерывно.
     *
     * Раньше каждая фраза открывала и закрывала поток заново — на это уходили сотни миллисекунд,
     * а в промежутке микрофон был закрыт, и сказанное имя терялось. Теперь поток живёт, пока не
     * найдено слово-активатор ([isWake]) или пока не попросили остановиться.
     *
     * @return распознанная фраза с именем или null, если остановились без совпадения
     */
    fun listenForWakeWord(isWake: (String) -> Boolean, onLevel: (Float) -> Unit = {}): String? =
        synchronized(captureLock) { listenForWakeWordLocked(isWake, onLevel) }

    private fun listenForWakeWordLocked(isWake: (String) -> Boolean, onLevel: (Float) -> Unit): String? {
        val m = loadModel() ?: throw IllegalStateException("Модель речи не установлена")
        stopRequested = false
        val line = openMic()
        Recognizer(m, RATE.toFloat()).use { rec ->
            line.start()
            try {
                val buf = ByteArray(RATE / 10 * 2) // 100 мс
                // Распознавание — самая дорогая часть ожидания по имени: в тишине Vosk зря жжёт
                // почти целое ядро. Кормим его только речью (и коротким хвостом после неё),
                // а долгую тишину пропускаем — тогда в покое ожидание почти не нагружает процессор.
                var quietMs = 0
                while (!stopRequested) {
                    val n = line.read(buf, 0, buf.size)
                    if (n <= 0) continue
                    val level = rms(buf, n)
                    onLevel((level / 5000f).coerceIn(0f, 1f))
                    if (level < WAKE_QUIET_LEVEL) {
                        quietMs += 100
                        // ~0,8 с хвоста после последнего слова, чтобы не оборвать его на полуслове.
                        if (quietMs > WAKE_HANGOVER_MS) continue
                    } else {
                        quietMs = 0
                    }
                    val finished = rec.acceptWaveForm(buf, n)
                    // Имя ловим уже в частичном результате: не ждём, пока распознаватель решит,
                    // что фраза закончилась. Иначе в шуме «Нова» отзывалась через много секунд.
                    val partial = json(rec.partialResult, "partial")
                    if (partial.isNotEmpty() && isWake(partial)) return partial
                    if (!finished) continue
                    val phrase = json(rec.result, "text")
                    if (phrase.isNotEmpty() && isWake(phrase)) return phrase
                }
                // Микрофон отпустили посреди фразы — последний кусок ещё может содержать имя.
                val tail = json(rec.finalResult, "text")
                return tail.takeIf { it.isNotEmpty() && isWake(it) }
            } finally {
                runCatching { line.stop(); line.close() }
            }
        }
    }

    /**
     * Диктовка: слушает долго и отдаёт каждый готовый кусок текста отдельно — его сразу вставляем
     * в чужое окно, чтобы человек видел текст по мере речи, а не в конце.
     *
     * Заканчивается повторным нажатием ([stop]), после [endSilenceMs] тишины (человек договорил)
     * или по [maxMs] — диктовка не может длиться бесконечно.
     */
    fun dictate(
        onPhrase: (String) -> Unit,
        onState: (level: Float, partial: String) -> Unit,
        endSilenceMs: Int = 2_400,
        maxMs: Int = 15 * 60_000,
    ) = synchronized(captureLock) { dictateLocked(onPhrase, onState, endSilenceMs, maxMs) }

    private fun dictateLocked(
        onPhrase: (String) -> Unit,
        onState: (level: Float, partial: String) -> Unit,
        endSilenceMs: Int,
        maxMs: Int,
    ) {
        val m = loadModel() ?: throw IllegalStateException("Модель речи не установлена")
        stopRequested = false
        val line = openMic()
        Recognizer(m, RATE.toFloat()).use { rec ->
            line.start()
            try {
                val buf = ByteArray(RATE / 10 * 2) // 100 мс
                var silentMs = 0
                var spoke = false
                var totalMs = 0
                var lastPartial = ""
                while (!stopRequested) {
                    val n = line.read(buf, 0, buf.size)
                    if (n <= 0) continue
                    totalMs += 100
                    val level = rms(buf, n)
                    if (level > SPEECH_LEVEL) { spoke = true; silentMs = 0 } else silentMs += 100
                    if (rec.acceptWaveForm(buf, n)) {
                        json(rec.result, "text").takeIf { it.isNotEmpty() }?.let { spoken ->
                            spoke = true; silentMs = 0
                            onPhrase(spoken)
                        }
                    }
                    val partial = json(rec.partialResult, "partial")
                    // Микрофон бывает тихим: слова уже распознаны, а порог громкости не пройден.
                    // Раньше такая диктовка обрывалась через восемь секунд — считаем речью любой разобранный текст.
                    if (partial.isNotEmpty() && partial != lastPartial) { spoke = true; silentMs = 0 }
                    lastPartial = partial
                    onState((level / 5000f).coerceIn(0f, 1f), partial)
                    if (spoke && silentMs >= endSilenceMs) break
                    if (!spoke && totalMs >= NO_SPEECH_MS) break
                    if (totalMs >= maxMs) break
                }
            } finally {
                runCatching { line.stop(); line.close() }
            }
            json(rec.finalResult, "text").takeIf { it.isNotEmpty() }?.let(onPhrase)
        }
    }

    private fun json(s: String?, key: String): String = Mojibake.repair(
        runCatching { NovaJson.parseToJsonElement(s ?: "").jsonObject[key]?.jsonPrimitive?.contentOrNull.orEmpty() }.getOrDefault("").trim(),
    )

    private fun rms(buf: ByteArray, n: Int): Float {
        var sum = 0.0
        var i = 0
        while (i + 1 < n) {
            val v = ((buf[i + 1].toInt() shl 8) or (buf[i].toInt() and 0xff)).toShort().toInt()
            sum += v.toDouble() * v; i += 2
        }
        return Math.sqrt(sum / maxOf(1, n / 2)).toFloat()
    }

    companion object {
        private const val TAG = "SpeechInput"
        const val MODEL_DIR = "vosk-model-ru"
        private const val MODEL_URL = "https://alphacephei.com/vosk/models/vosk-model-small-ru-0.22.zip"
        private const val RATE = 16000
        private val FORMAT = AudioFormat(RATE.toFloat(), 16, 1, true, false)
        private const val SPEECH_LEVEL = 700f

        /**
         * Считается ли кусок речи началом фразы. Тихий микрофон даёт [level] ниже порога, но Vosk
         * уже разбирает слова ([partial]/[piece]) — такую фразу нельзя ждать все [NO_SPEECH_MS].
         */
        internal fun speechDetected(level: Float, piece: String, partial: String, lastPartial: String): Boolean =
            level > SPEECH_LEVEL || piece.isNotEmpty() || (partial.isNotEmpty() && partial != lastPartial)
        /** Ниже этого уровня — тишина: такой звук не отдаём распознавателю, чтобы не жечь процессор. */
        private const val WAKE_QUIET_LEVEL = 250f
        /** Сколько ещё кормить распознаватель после последнего громкого куска (хвост слова). */
        private const val WAKE_HANGOVER_MS = 800
        /** Пауза после последнего слова: короткая, чтобы ответ начинался без ощущения «задумалась». */
        private const val END_SILENCE_MS = 900
        /** Сколько ждём первых слов: человек нажал сочетание и может собраться с мыслями. */
        private const val NO_SPEECH_MS = 10_000
        private const val MAX_MS = 30_000
    }
}
