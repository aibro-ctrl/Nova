package ai.nova.desktop.voice

import ai.nova.core.data.NovaJson
import ai.nova.core.nlp.Gender
import ai.nova.core.util.Logger
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.SourceDataLine

/**
 * «Голос Нова» на компьютере — тот же офлайн-синтез русской речи, что на телефоне (sherpa-onnx + Piper VITS).
 * Не зависит от голосов Windows: русский звучит по-русски, даже если в системе только английские голоса.
 *
 * Два поколения голосов. Классические ([Family.PIPER]) приходят одним архивом из служебного релиза voices-v1.
 * Новые ([Family.NOVA]) собираются здесь же из закреплённых файлов: модель с HuggingFace, словарь
 * произношения mitrokun/espeak-ng-data, базовые файлы espeak из ресурсов приложения; `tokens.txt` и
 * метаданные sherpa-onnx дописываются при установке. Всё проверяется по sha256 — подменённый или
 * повреждённый файл не установится.
 */
class NovaVoice(private val dataDir: File) {
    enum class Family { PIPER, NOVA }

    /** Файл голоса или словаря на сервере: адрес закреплён за версией, сумма известна заранее. */
    data class RemoteFile(val url: String, val sha256: String, val bytes: Long, val name: String = url.substringAfterLast('/'))

    /**
     * Словарь произношения, на котором обучен голос. Версия живёт в пакете голоса, а не в общих
     * настройках: обновление словаря в каталоге не меняет произношение уже скачанных голосов.
     */
    data class VoiceDict(val version: String, val files: List<RemoteFile>, val note: String = "") {
        val bytes: Long get() = files.sumOf { it.bytes }
        val id: String get() = "dict-$version"
    }

    data class Voice(
        val id: String,
        val title: String,
        val subtitle: String,
        val family: Family,
        /** Для PIPER — один zip; для NOVA — .onnx и .onnx.json. */
        val files: List<RemoteFile>,
        /** Словарь произношения нового поколения: скачивается и остаётся в пакете голоса. */
        val dict: VoiceDict? = null,
    ) {
        /** Сколько скачать (без словаря — он качается один раз на версию и общий для голосов этой версии). */
        val bytes: Long get() = files.sumOf { it.bytes }
        val folder get() = "vits-piper-ru_RU-$id-medium"
        val modelFile get() = if (family == Family.PIPER) "ru_RU-$id-medium.onnx" else "model.onnx"
        /** Адрес и сумма первого файла — для совместимости с прежним каталогом. */
        val url get() = files.first().url
        val sha256 get() = files.first().sha256
    }

    sealed interface State {
        data object Missing : State
        data class Downloading(val percent: Int) : State
        data object Installing : State
        data object Ready : State
        data class Failed(val message: String) : State
    }

    /**
     * Каталог скачанных голосов. Объявлен до [states]: инициализаторы выполняются по порядку,
     * и если он окажется ниже, проверка готовности при старте увидит пустой путь и все голоса
     * будут выглядеть «не скачанными», пока их не скачают заново.
     */
    private val downloadedRoot = File(dataDir, "voices")

    private val states = VOICES.associate { it.id to MutableStateFlow<State>(if (isReady(it.id)) State.Ready else State.Missing) }
    fun state(id: String): StateFlow<State> = states[id] ?: states.getValue(DEFAULT)

    /** Выбранные колонки (id из [AudioDevices]); пусто — устройство по умолчанию. */
    @Volatile var outputDeviceId: String = ""

    @Volatile private var engine: OfflineTts? = null
    @Volatile private var loadedId: String? = null
    @Volatile private var line: SourceDataLine? = null
    @Volatile private var stopped = false
    private val lock = Any()

    private fun bundledRoot(): File? = System.getProperty("compose.application.resources.dir")?.let { File(it, "nova-voice") }

    fun voice(id: String): Voice = VOICES.firstOrNull { it.id == id } ?: VOICES.first { it.id == DEFAULT }

    /** Каталог с моделью: у классических — внутри распакованного архива, у новых — корень голоса. */
    fun dir(id: String): File? {
        val v = voice(id)
        return listOfNotNull(bundledRoot(), downloadedRoot)
            .map { base -> if (v.family == Family.PIPER) File(File(base, v.id), v.folder) else File(base, v.id) }
            .firstOrNull { complete(it, v) }
    }

    private fun complete(d: File, v: Voice): Boolean {
        if (!File(d, v.modelFile).isFile || !File(d, "tokens.txt").isFile) return false
        val data = File(d, DATA)
        return when (v.family) {
            Family.PIPER -> data.isDirectory
            // У нового голоса словарь лежит в его пакете: без него он не заговорит.
            Family.NOVA -> BASE_FILES.all { File(data, it).isFile } && File(data, MARKER).isFile
        }
    }

    fun isReady(id: String): Boolean {
        val v = voice(id)
        if (File(File(downloadedRoot, v.id), INCOMPLETE).exists()) return false
        return dir(id) != null
    }

    /** Выбранный голос, а если его нет — любой готовый (обычно вшитый). */
    fun effective(id: String): String = if (isReady(id)) id else VOICES.firstOrNull { isReady(it.id) }?.id ?: id

    /** Голоса нужного рода — как в мобильной версии: имя «Джарвис» даёт мужской голос, «Нова» — женский. */
    fun forGender(gender: Gender): List<Voice> {
        val male = gender == Gender.MASCULINE
        return VOICES.filter { if (male) it.subtitle.startsWith("Мужской") else it.subtitle.startsWith("Женский") }
    }

    /** Лучший готовый голос этого рода; если ни один не скачан — первый из каталога. */
    fun defaultFor(gender: Gender): Voice {
        val list = forGender(gender)
        return list.firstOrNull { isReady(it.id) } ?: list.firstOrNull() ?: voice(DEFAULT)
    }

    fun anyReady(): Boolean = VOICES.any { isReady(it.id) }

    /**
     * Скачивание голоса (~65 МБ, словарь ~10 МБ) с проверкой sha256. Блокирующий вызов — из фонового потока.
     */
    fun download(id: String): Boolean {
        val v = voice(id)
        val state = states.getValue(v.id)
        if (isReady(v.id)) { state.value = State.Ready; return true }
        val target = File(downloadedRoot, v.id)
        return try {
            downloadedRoot.mkdirs()
            migrateDicts()
            val dict = v.dict
            val dictBytes = dict?.takeIf { !cacheReady(it) }?.bytes ?: 0L
            val total = v.bytes + dictBytes
            var done = 0L
            state.value = State.Downloading(0)
            fun progress(fileDone: Long) {
                state.value = State.Downloading(((done + fileDone).toFloat() / total * 100).toInt().coerceIn(0, 100))
            }
            if (dict != null && !cacheReady(dict)) {
                installCache(dict) { progress(it) }
                done += dictBytes
            }
            val parts = v.files.map { f -> f to File(downloadedRoot, "${v.id}.${f.name}.part") }
            for ((f, part) in parts) {
                fetch(f, part) { progress(it) }
                if (sha256(part) != f.sha256) throw Corrupt("файл ${f.name} повреждён — скачаю заново", part)
                done += f.bytes
            }
            state.value = State.Installing
            target.deleteRecursively(); target.mkdirs()
            File(target, INCOMPLETE).createNewFile()
            if (v.family == Family.PIPER) {
                unzip(parts.single().second, target)
            } else {
                installNova(v, parts.associate { it.first.name to it.second }, target)
                packageDict(v, target)
            }
            File(target, INCOMPLETE).delete()
            parts.forEach { it.second.delete() }
            if (!isReady(v.id)) error("голос не распаковался")
            state.value = State.Ready
            true
        } catch (e: Exception) {
            Logger.w(TAG, "Голос ${v.id} не скачан", e)
            if (e is Corrupt) e.file.delete()
            target.deleteRecursively()
            state.value = State.Failed(
                when (e) {
                    is java.net.UnknownHostException -> "нет интернета"
                    is java.net.SocketTimeoutException -> "сервер не отвечает"
                    else -> e.message ?: "ошибка загрузки"
                },
            )
            false
        }
    }

    /** Удалить скачанный голос (вшитый в установщик не удаляется). */
    fun delete(id: String) {
        synchronized(lock) { if (loadedId == id) { engine?.let { runCatching { it.release() } }; engine = null; loadedId = null } }
        File(downloadedRoot, id).deleteRecursively()
        states[id]?.value = if (isReady(id)) State.Ready else State.Missing
    }

    private fun load(id: String): OfflineTts? {
        if (loadedId == id) engine?.let { return it }
        engine?.let { runCatching { it.release() } }
        engine = null; loadedId = null
        val dir = dir(id) ?: return null
        val modelFile = File(dir, voice(id).modelFile)
        // Параметры звучания, с которыми модель обучали, — из её .onnx.json (как на телефоне).
        val inference = runCatching {
            NovaJson.parseToJsonElement(File(modelFile.path + ".json").readText()).jsonObject["inference"]?.jsonObject
        }.getOrNull()
        fun param(key: String, default: Double) = inference?.get(key)?.jsonPrimitive?.doubleOrNull ?: default
        val vits = OfflineTtsVitsModelConfig.builder()
            .setModel(modelFile.absolutePath)
            .setTokens(File(dir, "tokens.txt").absolutePath)
            .setDataDir(File(dir, DATA).absolutePath)
            .setNoiseScale(param("noise_scale", 0.667).toFloat())
            .setNoiseScaleW(param("noise_w", 0.8).toFloat())
            .setLengthScale(param("length_scale", 1.0).toFloat().coerceIn(0.5f, 2f))
            .build()
        val model = OfflineTtsModelConfig.builder().setVits(vits).setNumThreads(2).setDebug(false).setProvider("cpu").build()
        val config = OfflineTtsConfig.builder().setModel(model).build()
        return runCatching { OfflineTts(config) }
            .onFailure { Logger.e(TAG, "Голос $id не загрузился", it) }
            .getOrNull()
            ?.also { engine = it; loadedId = id }
    }

    /** Заранее загрузить модель (1–2 с), чтобы первая фраза прозвучала сразу. */
    fun warmUp(id: String) { synchronized(lock) { load(effective(id)) } }

    /**
     * Произносит текст и ждёт окончания (или [stop]). [speed] 0.5…2. false — голос не готов, нужно другое озвучивание.
     * Следующая фраза синтезируется, пока играет текущая.
     */
    fun speak(text: String, id: String, speed: Float): Boolean {
        synchronized(lock) { return speakLocked(text, id, speed) }
    }

    private fun speakLocked(text: String, id: String, speed: Float): Boolean {
        if (text.isBlank()) return true
        stopped = false
        val tts = load(effective(id)) ?: return false
        val rate = tts.sampleRate
        val parts = split(text)
        val queue = ArrayBlockingQueue<ShortArray>(2)
        val end = ShortArray(0)
        val producer = Thread({
            try {
                for (s in parts) {
                    if (stopped) break
                    // Знак ударения не подставляем: espeak-ng модели его не понимает (см. tokens.txt).
                    val audio = runCatching { tts.generate(s, 0, speed.coerceIn(0.5f, 2f)) }.getOrNull() ?: continue
                    val pcm = toPcm(audio.samples)
                    while (!stopped && !queue.offer(pcm, 100, TimeUnit.MILLISECONDS)) Unit
                }
            } finally {
                while (!queue.offer(end, 100, TimeUnit.MILLISECONDS)) { if (stopped) { queue.clear() } }
            }
        }, "nova-voice-synth").apply { isDaemon = true; start() }
        val format = AudioFormat(rate.toFloat(), 16, 1, true, false)
        val out = try {
            AudioDevices.openPlayback(outputDeviceId, format).also { it.start() }
        } catch (e: Exception) {
            Logger.w(TAG, "Нет устройства для звука", e)
            stopped = true; producer.join(2000)
            return false
        }
        line = out
        try {
            while (true) {
                val pcm = queue.poll(200, TimeUnit.MILLISECONDS) ?: if (stopped) break else continue
                if (pcm === end || stopped) break
                val bytes = ByteArray(pcm.size * 2)
                for (i in pcm.indices) { bytes[2 * i] = pcm[i].toInt().toByte(); bytes[2 * i + 1] = (pcm[i].toInt() shr 8).toByte() }
                var off = 0
                while (off < bytes.size && !stopped) {
                    val n = out.write(bytes, off, minOf(4096, bytes.size - off))
                    if (n <= 0) break
                    off += n
                }
            }
            if (!stopped) out.drain()
        } finally {
            runCatching { out.stop(); out.close() }
            line = null
            stopped = true
            producer.join(2000)
        }
        return true
    }

    /** Только синтез, без звука: для проверки голоса (тесты на Windows без звуковой карты). */
    internal fun synthesize(text: String, id: String): Pair<FloatArray, Int>? = synchronized(lock) {
        val tts = load(effective(id)) ?: return@synchronized null
        val audio = tts.generate(text, 0, 1f)
        audio.samples to audio.sampleRate
    }

    /** Замолчать сейчас же. */
    fun stop() {
        stopped = true
        line?.let { runCatching { it.stop(); it.flush() } }
    }

    fun release() {
        stop()
        synchronized(lock) { engine?.let { runCatching { it.release() } }; engine = null; loadedId = null }
    }

    private fun toPcm(samples: FloatArray): ShortArray =
        ShortArray(samples.size) { i -> (samples[i].coerceIn(-1f, 1f) * Short.MAX_VALUE).toInt().toShort() }

    // --- Словарь произношения -------------------------------------------------

    /** Скачанный словарь версии: качается один раз, дальше раскладывается по пакетам голосов. */
    private fun cacheDir(version: String): File = File(File(downloadedRoot, CACHE), version)

    private fun cacheReady(dict: VoiceDict): Boolean {
        val dir = cacheDir(dict.version)
        if (File(dir, INCOMPLETE).exists()) return false
        val data = File(dir, DATA)
        return dict.files.all { File(data, it.name).isFile } && BASE_FILES.all { File(data, it).isFile } &&
            File(data, MARKER).readTextOrVersion() == dict.version
    }

    private fun File.readTextOrVersion(): String? = runCatching { if (isFile) readText().trim() else null }.getOrNull()

    /** Словарь версии в общий кэш: файлы mitrokun/espeak-ng-data плюс базовые файлы espeak из ресурсов. */
    private fun installCache(dict: VoiceDict, progress: (Long) -> Unit) {
        val dir = cacheDir(dict.version)
        val data = File(dir, DATA)
        dir.deleteRecursively(); data.mkdirs()
        File(dir, INCOMPLETE).createNewFile()
        var done = 0L
        for (f in dict.files) {
            val part = File(downloadedRoot, "dict.${f.name}.part")
            fetch(f, part) { progress(done + it) }
            if (sha256(part) != f.sha256) throw Corrupt("словарь ${f.name} повреждён — скачаю заново", part)
            if (!part.renameTo(File(data, f.name))) { part.copyTo(File(data, f.name), overwrite = true); part.delete() }
            done += f.bytes
        }
        copyBaseFiles(data)
        File(data, MARKER).writeText(dict.version)
        File(dir, INCOMPLETE).delete()
        if (!cacheReady(dict)) error("словарь произношения не установился")
    }

    /** Копия словаря в пакет голоса: голос остаётся со своим словарём, даже если кэш потом исчезнет. */
    private fun packageDict(v: Voice, target: File) {
        val dict = v.dict ?: return
        val from = File(cacheDir(dict.version), DATA)
        val to = File(target, DATA)
        to.deleteRecursively(); to.mkdirs()
        for (name in dict.files.map { it.name } + BASE_FILES) {
            val src = File(from, name)
            val dst = File(to, name)
            dst.parentFile?.mkdirs()
            if (src.isDirectory) src.copyRecursively(dst, overwrite = true) else src.copyTo(dst, overwrite = true)
        }
        File(to, MARKER).writeText(dict.version)
    }

    /**
     * Словари прошлых версий: раньше словарь второго поколения был один на все голоса и лежал отдельно.
     * Переносим его в кэш и раскладываем в пакеты уже скачанных голосов, иначе после обновления человек
     * остался бы без голоса и качал бы 65 МБ заново.
     */
    fun migrateDicts() {
        downloadedRoot.mkdirs()
        for (v in VOICES) {
            val dict = v.dict ?: continue
            val d = listOfNotNull(bundledRoot(), downloadedRoot)
                .map { base -> if (v.family == Family.PIPER) File(File(base, v.id), v.folder) else File(base, v.id) }
                .firstOrNull { File(it, v.modelFile).isFile && File(it, "tokens.txt").isFile }
                ?: continue
            if (v.family != Family.NOVA || File(d, MARKER).isFile) continue
            if (!cacheReady(dict)) continue
            packageDict(v, d)
            Logger.i(TAG, "Словарь ${dict.version} разложен в пакет голоса ${v.id}")
        }
        for (v in VOICES) if (isReady(v.id)) states[v.id]?.value = State.Ready
    }

    /**
     * Голос второго поколения из сырых файлов Piper: модель с метаданными sherpa-onnx, `tokens.txt`
     * из карты фонем (как делает конвертер sherpa-onnx; многосимвольные английские дифтонги пропускаем —
     * sherpa читает по одному символу на строку, а русскому словарю они не нужны).
     */
    private fun installNova(v: Voice, parts: Map<String, File>, target: File) {
        val jsonPart = parts.entries.first { it.key.endsWith(".onnx.json") }.value
        val onnxPart = parts.entries.first { it.key.endsWith(".onnx") }.value
        val json = NovaJson.parseToJsonElement(jsonPart.readText()).jsonObject
        val model = File(target, v.modelFile)
        if (!onnxPart.renameTo(model)) { onnxPart.copyTo(model, overwrite = true); onnxPart.delete() }
        val sampleRate = json["audio"]?.jsonObject?.get("sample_rate")?.jsonPrimitive?.intOrNull ?: 22_050
        val espeakVoice = json["espeak"]?.jsonObject?.get("voice")?.jsonPrimitive?.contentOrNull ?: "ru"
        OnnxMetadata.append(model, OnnxMetadata.piper(sampleRate, espeakVoice))
        jsonPart.copyTo(File(target, "${v.modelFile}.json"), overwrite = true)
        val map = json["phoneme_id_map"]?.jsonObject ?: return
        File(target, "tokens.txt").bufferedWriter().use { w ->
            for ((sym, idsEl) in map) {
                if (sym.codePointCount(0, sym.length) != 1) continue
                for (id in idsEl.jsonArray) w.write("$sym ${id.jsonPrimitive.int}\n")
            }
        }
    }

    private fun copyBaseFiles(data: File) {
        for (asset in BASE_FILES) {
            val out = File(data, asset)
            out.parentFile?.mkdirs()
            val input = NovaVoice::class.java.getResourceAsStream("/$ESPEAK_BASE/$asset")
                ?: error("в ресурсах нет $ESPEAK_BASE/$asset")
            input.use { i -> FileOutputStream(out).use { o -> i.copyTo(o, BUFFER) } }
        }
    }

    // --- Сеть и файлы ---------------------------------------------------------

    /** Обрыв при загрузке: качать заново, а не докачивать битое. */
    private class Corrupt(message: String, val file: File) : Exception(message)

    /**
     * Качает файл, продолжая с места обрыва: сервер отдаёт остаток по Range,
     * поэтому прерванная загрузка не начинается с нуля.
     */
    private fun fetch(v: RemoteFile, out: File, progress: (Long) -> Unit) {
        var done = if (out.isFile) out.length() else 0L
        if (done > v.bytes) { out.delete(); done = 0 }
        if (done == v.bytes && done > 0) return
        var conn = open(v.url, done)
        repeat(5) {
            if (conn.responseCode in 300..399) {
                val next = conn.getHeaderField("Location") ?: error("редирект без адреса")
                conn.disconnect()
                conn = open(URL(URL(v.url), next).toString(), done)
            }
        }
        if (conn.responseCode == 416) { out.delete(); done = 0; conn.disconnect(); conn = open(v.url) }
        if (conn.responseCode !in 200..299) error("HTTP ${conn.responseCode}")
        // Сервер проигнорировал Range — начинаем файл заново.
        val append = done > 0 && conn.responseCode == 206
        if (!append) done = 0
        var read = done
        var last = read
        conn.inputStream.use { input ->
            FileOutputStream(out, append).use { output ->
                val buf = ByteArray(BUFFER)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    output.write(buf, 0, n)
                    read += n
                    if (v.bytes <= 0 || read - last >= v.bytes / 100) { last = read; progress(read) }
                }
            }
        }
        conn.disconnect()
    }

    private fun open(url: String, from: Long = 0): HttpURLConnection = (URI(url).toURL().openConnection() as HttpURLConnection).apply {
        connectTimeout = 20_000
        readTimeout = 60_000
        instanceFollowRedirects = true
        setRequestProperty("User-Agent", "NovaAssistant")
        if (from > 0) setRequestProperty("Range", "bytes=$from-")
        connect()
    }

    private fun sha256(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { input ->
            val buf = ByteArray(BUFFER)
            while (true) { val n = input.read(buf); if (n < 0) break; md.update(buf, 0, n) }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private fun unzip(zip: File, target: File) {
        val base = target.canonicalPath + File.separator
        ZipInputStream(zip.inputStream().buffered(BUFFER)).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                val out = File(target, e.name)
                // Защита от zip slip: только внутри папки голоса.
                if (!out.canonicalPath.startsWith(base)) error("некорректный архив")
                if (e.isDirectory) out.mkdirs() else {
                    out.parentFile?.mkdirs()
                    FileOutputStream(out).use { z.copyTo(it, BUFFER) }
                }
            }
        }
    }

    companion object {
        private const val TAG = "NovaVoice"
        private const val REPO = "Lucky2356/loli_ai"
        private const val RELEASE = "voices-v1"
        private const val INCOMPLETE = ".incomplete"
        private const val BUFFER = 64 * 1024
        private const val ESPEAK_BASE = "espeak-base"
        /** Каталог со словарём внутри пакета голоса и внутри кэша версии. */
        private const val DATA = "espeak-ng-data"
        /** Файл-метка версии словаря: по нему видно, что голос остался на своём словаре. */
        private const val MARKER = ".nova-dict"
        private const val CACHE = "dict-cache"
        /** Базовые файлы espeak, которых нет в репозитории mitrokun: лежат в ресурсах приложения. */
        private val BASE_FILES = listOf("intonations", "en_dict", "lang/zle/ru")

        /** Словарь произношения: закреплённый коммит mitrokun/espeak-ng-data — файлы в репозитории меняются еженедельно. */
        const val NOVA_DICT_VERSION = "342474b"
        private const val DICT_BASE = "https://raw.githubusercontent.com/mitrokun/espeak-ng-data/342474b9fb6291085e10648ac0f9b84dcf68f028/espeak-ng-data"

        val NOVA_DICT_V1 = VoiceDict(
            NOVA_DICT_VERSION,
            listOf(
                RemoteFile("$DICT_BASE/ru_dict", "61f53c8d9f8d418688a5278fb2aa7def1bd96ba9c4695500ad93a0363e6a8391", 9_023_052),
                RemoteFile("$DICT_BASE/phondata", "74f2f4f74e2e4fa2ff0848c9b183eb0cc105fac45634d2813e61e08a92872d1f", 554_740),
                RemoteFile("$DICT_BASE/phontab", "1bca6ff15224faf125a3545d7c991cca512150ba936eb2f92cecf23951d5f101", 61_740),
                RemoteFile("$DICT_BASE/phonindex", "5b11175c3e8a0063dbf9ce2fb7f72e8a525b0d53223193b1485e606d9e0e4ad7", 48_226),
                RemoteFile("$DICT_BASE/phondata-manifest", "d692a0f9fa209dfd1e82baf5a096046074bdbd7992732d0c8130401dd3dcc22a", 21_866),
            ),
            note = "ударения через U+0301, мягкие и йотированные согласные",
        )

        /** Модели второго поколения: закреплённый коммит rraaww/ru_piper (Apache-2.0). */
        private const val HF = "https://huggingface.co/rraaww/ru_piper/resolve/ba4a8c784ff536f71e4dd48bd6815092fb02cd65"
        private const val JSON_166 = "dd8369fc866268211807d119215033a4189113bc7384df34075e03c8bed1bb01"
        private const val JSON_161 = "67f1ea8d21a2ddcb7cf60a4f60f8e35a613cc33f0378dff093a7aa8c2b85c13e"
        private fun nova(id: String, title: String, subtitle: String, file: String, onnxSha: String, onnxBytes: Long, jsonSha: String, jsonBytes: Long) = Voice(
            id, title, subtitle, Family.NOVA,
            listOf(RemoteFile("$HF/$file.onnx", onnxSha, onnxBytes), RemoteFile("$HF/$file.onnx.json", jsonSha, jsonBytes)),
            dict = NOVA_DICT_V1,
        )
        private fun piper(id: String, title: String, subtitle: String, sha: String, bytes: Long) = Voice(
            id, title, subtitle, Family.PIPER,
            listOf(RemoteFile("https://github.com/$REPO/releases/download/$RELEASE/loli-voice-ru-$id.zip", sha, bytes)),
        )

        /**
         * Голос по умолчанию — женский, как на телефоне: при первом запуске ассистента зовут «Нова»,
         * и он говорит о себе в женском роде. «Алёна» — лучший по замеру на телефоне.
         * Если новый голос ещё не скачан, [effective] возьмёт вшитый классический.
         */
        const val DEFAULT = "alena"

        /**
         * Сначала второе поколение (словарь с ударениями и мягкими согласными), затем классические голоса Piper.
         * Порядок внутри семейства — по качеству на замере; у новых указано, на скольких записях обучена модель.
         */
        val VOICES = listOf(
            nova("alena", "Алёна", "Женский, спокойный", "ru_RU-sova200-medium", "f8f16aa1f69ea7086d5fb65b3028ec17542099475f8103f30c0b0a6fb8b8ac2f", 63_516_201, JSON_166, 5074),
            nova("katya", "Катя", "Женский, низкий", "ru_RU-kat580-medium", "7d5de54a44bd6df461d1abf3a3c2ca9f31ad1eda7207112b29b399a4487205dc", 63_516_201, JSON_166, 5074),
            nova("liza", "Лиза", "Женский, высокий", "ru_RU-april682-medium", "e30fded29ef13aac1fffc4587e1c86c8401395ece7a0030494c94b572604ed79", 63_516_201, JSON_166, 5074),
            nova("anton", "Антон", "Мужской, ровный", "ru_RU-sushkov_v4-medium", "5f0a226b4069a7c70fcbc01db9eb24ae5a791915e5d4b4e0af610d4c2e76e9b6", 63_516_050, "51233e4c28e81a105070c1282e1b65e1753193881aebf7cfddfa35696b31769b", 4897),
            nova("gleb", "Глеб", "Мужской, низкий", "ru_RU-nara426-medium", "a312f04cab83449fad0b92a8ec4b50271be264dc28568f34a58a86431b691a09", 63_516_201, JSON_166, 5074),
            nova("igor", "Игорь", "Мужской, мягкий", "ru_RU-igm3804-medium", "083551f346303f76872eb5f1d324683ee6aa4e948f6cc28526a6c35aa60abb63", 63_516_201, JSON_161, 4896),
            piper("irina", "Ирина", "Женский", "7f8b6410559edad2dcfab7fa4813f0c4a09b12748edbe584397b6b5fc62a9782", 67_404_557),
            piper("denis", "Денис", "Мужской", "8bcfc5cea11b0d943d03f6b4d4da0eacf8b5ec2af5c35ff021a03c65b16c2138", 67_424_164),
            piper("dmitri", "Дмитрий", "Мужской", "bc5dedfdd158fed88391db3645fe13a4e93eebfb6bb2ab238b13ce9bd52bc52d", 67_424_225),
            piper("ruslan", "Руслан", "Мужской", "ac37cb0ce13b7ad0d4f11075262d51c312d9b0956f0f9014adad078deff84120", 67_425_668),
            piper("vera", "Вера", "Женский, мягкий", "0377eed609a475c7e7bdc3bb5e2385afface9f11faed13f66b808424eb271d4c", 67_434_356),
        )

        /** Делит текст на фразы, как на телефоне: первая звучит почти сразу. */
        fun split(text: String): List<String> {
            val parts = text.replace(Regex("""\s+"""), " ").trim()
                .split(Regex("""(?<=[.!?…:;])\s+|\n+"""))
                .flatMap { s -> if (s.length > 220) s.split(Regex("""(?<=,)\s+""")) else listOf(s) }
                .map { it.trim() }.filter { it.any(Char::isLetterOrDigit) }
            return parts.ifEmpty { listOf(text.trim()) }
        }
    }
}
