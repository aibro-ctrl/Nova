package ai.nova.desktop.llm

import ai.nova.core.ai.AIConfig
import ai.nova.core.ai.AIProvider
import ai.nova.core.ai.AIProviderFactory
import ai.nova.core.ai.AIProviderType
import ai.nova.core.ai.AIRequest
import ai.nova.core.ai.AIResponse
import ai.nova.core.ai.ChatMessage
import ai.nova.core.ai.LocalChat
import ai.nova.core.util.Logger
import io.ktor.client.HttpClient
import io.ktor.client.engine.java.Java
import io.ktor.client.plugins.HttpTimeout
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.net.ServerSocket
import java.net.URI
import java.net.http.HttpClient as JdkHttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration

/**
 * Локальная модель на компьютере — как на телефоне: llama.cpp держит GGUF-файл и отвечает
 * через тот же OpenAI-совместимый интерфейс, что облачные провайдеры. Ни ключей, ни интернета.
 *
 * Сервер запускается отдельным процессом [llama-server] на свободном порту только по запросу
 * (включили модель в настройках) и останавливается вместе с программой.
 */
class LocalLlm(private val root: File) {
    sealed interface State {
        /** Модель не выбрана или не включена. */
        data object Off : State
        /** Скачиваем, проверяем или запускаем: [title] — что именно, для строки в настройках. */
        data class Working(val title: String, val done: Long, val total: Long) : State
        data class Ready(val model: LocalModel, val port: Int) : State
        data class Failed(val message: String) : State
    }

    private val _state = MutableStateFlow<State>(State.Off)
    val state: StateFlow<State> = _state

    private val binDir = File(root, "llama-${LlamaRuntime.TAG}")
    private val modelsDir = File(root, "models")
    private val logFile = File(root, "llama-server.log")
    /** PID запущенного сервера: если программу закрыли аварийно, при следующем старте уберём сироту. */
    private val pidFile = File(root, "llama-server.pid")

    @Volatile private var process: Process? = null
    @Volatile private var port: Int = 0
    @Volatile private var running: LocalModel? = null
    @Volatile private var cached: Pair<String, AIProvider>? = null
    /** Когда модель последний раз отвечала: по простою сервер выгружается и возвращает память. */
    @Volatile private var lastUsed: Long = 0L
    @Volatile private var idleThread: Thread? = null

    init { killStaleServer() }

    /** Отдельный клиент: загрузка модели и первый ответ идут дольше обычного таймаута API. */
    private val http = HttpClient(Java) {
        install(HttpTimeout) { requestTimeoutMillis = 300_000; connectTimeoutMillis = 10_000 }
        expectSuccess = false
    }

    val ready: Boolean get() = _state.value is State.Ready
    /** Модель скачана и может отвечать (сервер уже поднят). */
    fun isReady(): Boolean = ready

    /** Свой файл берём там, где он лежит у человека, скачанный — из папки данных Нова. */
    fun modelFile(model: LocalModel): File =
        if (model.fromDisk) File(model.localPath) else File(modelsDir, model.fileName)

    fun modelDownloaded(model: LocalModel): Boolean = modelFile(model).let { file ->
        if (!file.isFile) return false
        // У своей модели размер мог не совпасть с заявленным — ей верим по факту наличия файла.
        model.size <= 0 || model.fromDisk || file.length() == model.size
    }

    /** Сборка llama.cpp уже распакована и запускается на этой машине. */
    fun binaryInstalled(): Boolean = executable() != null

    /** Почему локальная модель недоступна на этой системе (null — доступна). */
    fun unsupported(): String? {
        if (LlamaRuntime.forThisMachine() != null) return null
        return "Для этой системы готовой сборки нет — локальная модель работает в Windows и на macOS (Apple Silicon)."
    }

    private fun executable(): File? {
        val build = LlamaRuntime.forThisMachine() ?: return null
        val exe = File(binDir, build.exe)
        return exe.takeIf { it.isFile }
    }

    /** Скачать сборку llama.cpp; [onProgress] — (скачано, всего). */
    suspend fun installBinary(onProgress: (Long, Long) -> Unit = { _, _ -> }) {
        val build = LlamaRuntime.forThisMachine() ?: error(unsupported() ?: "нет готовой сборки llama.cpp")
        if (executable() != null) return
        val asset = File(root, build.asset)
        Downloader.fetch(listOf(LlamaRuntime.url(build.asset)), asset, build.sha256, onProgress = onProgress)
        _state.value = State.Working("Распаковываю llama.cpp", 0, 0)
        withContext(Dispatchers.IO) {
            val tmp = File(root, "llama-unpack")
            tmp.deleteRecursively()
            Downloader.extract(asset, tmp, build.archive)
            // В архивах llama.cpp файлы лежат и в корне, и во вложенной папке — ищем исполняемый файл.
            val exe = tmp.walkTopDown().firstOrNull { it.isFile && it.name == build.exe }
                ?: throw IllegalStateException("В архиве нет ${build.exe}")
            binDir.deleteRecursively()
            binDir.mkdirs()
            // Рядом с сервером — его библиотеки (.dll / .dylib), поэтому копируем всю папку.
            exe.parentFile.copyRecursively(binDir, overwrite = true)
            tmp.deleteRecursively()
            asset.delete()
            executable()?.setExecutable(true)
        }
        Logger.i("LocalLlm", "llama.cpp готов: ${executable()?.absolutePath}")
    }

    /** Скачать модель (если её ещё нет). */
    suspend fun installModel(model: LocalModel, onProgress: (Long, Long) -> Unit = { _, _ -> }) {
        if (modelDownloaded(model)) return
        if (model.fromDisk) throw IllegalStateException("Файл модели не найден: ${model.localPath}")
        Downloader.fetch(model.urls, modelFile(model), model.sha256, model.size) { done, total ->
            _state.value = State.Working("Скачиваю ${model.title}", done, total)
            onProgress(done, total)
        }
    }

    /**
     * Включить модель: скачать недостающее и запустить сервер.
     * Возвращает null при успехе или текст ошибки для настроек.
     */
    suspend fun start(model: LocalModel): String? {
        unsupported()?.let { return it }
        if (running == model && ready) return null
        stopServer()
        return try {
            installBinary { done, total -> _state.value = State.Working("Скачиваю llama.cpp", done, total) }
            installModel(model)
            _state.value = State.Working("Запускаю ${model.title}", 0, 0)
            launch(model)
            _state.value = State.Ready(model, port)
            Logger.i("LocalLlm", "Локальная модель ${model.title} отвечает на 127.0.0.1:$port")
            null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            stopServer()
            val message = e.message?.takeIf { it.isNotBlank() } ?: "не удалось запустить модель"
            Logger.w("LocalLlm", "Локальная модель не запустилась", e)
            _state.value = State.Failed(message)
            message
        }
    }

    /** Скачать всё для модели, не включая её (сервер не запускается). Возвращает текст ошибки или null. */
    suspend fun download(model: LocalModel): String? {
        unsupported()?.let { return it }
        return try {
            _state.value = State.Working("Скачиваю llama.cpp", 0, 0)
            installBinary { done, total -> _state.value = State.Working("Скачиваю llama.cpp", done, total) }
            _state.value = State.Working("Скачиваю ${model.title}", 0, 0)
            installModel(model)
            // Если другая модель уже работает, её состояние не трогаем.
            if (!ready) _state.value = State.Off
            null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val message = e.message?.takeIf { it.isNotBlank() } ?: "не удалось скачать модель"
            Logger.w("LocalLlm", "Модель не скачалась", e)
            _state.value = State.Failed(message)
            message
        }
    }

    /** Удалить файл модели с диска (освободить место). */
    /** Удалить файл модели с диска. Свой файл человека не трогаем — его убирает он сам. */
    fun delete(model: LocalModel) {
        if (running == model) stopServer()
        if (!model.fromDisk) modelFile(model).delete()
        if (!ready) _state.value = State.Off
    }

    private suspend fun launch(model: LocalModel) {
        val exe = executable() ?: throw IllegalStateException("Сборка llama.cpp не найдена")
        val file = modelFile(model)
        if (!file.isFile) throw IllegalStateException("Файл модели не найден: ${file.name}")
        val free = ServerSocket(0).use { it.localPort }
        val cores = Runtime.getRuntime().availableProcessors()
        val threads = cores.coerceIn(2, 8)
        // Генерация быстрее на физических ядрах, а разбор длинного промпта — на всех потоках.
        val batchThreads = cores.coerceIn(2, 16)
        val command = listOf(
            exe.absolutePath,
            "-m", file.absolutePath,
            // 8К контекста: промпт и история уже обрезаются, но облачный запас max_tokens
            // (1024) складывался с промптом и упирался в 4096 — сервер отвечал «request exceeds
            // context size», и модель молчала. 8К покрывает промпт, историю и ответ с запасом.
            "-c", "8192",
            // Один слот: разобранный системный промпт остаётся в кэше и не считается заново
            // на каждой реплике. Для личного помощника параллельные ответы не нужны.
            "--parallel", "1",
            "-t", threads.toString(),
            "-tb", batchThreads.toString(),
            "--host", "127.0.0.1",
            "--port", free.toString(),
        )
        Logger.i("LocalLlm", "Запускаю: ${command.joinToString(" ")}")
        root.mkdirs()
        // Журнал сервера не должен расти бесконечно: перед каждым запуском начинаем заново.
        if (logFile.length() > 1L shl 20) logFile.delete()
        val pb = ProcessBuilder(command)
            .directory(exe.parentFile)
            .redirectErrorStream(true)
            .redirectOutput(ProcessBuilder.Redirect.appendTo(logFile))
        val p = pb.start()
        process = p
        port = free
        lastUsed = System.currentTimeMillis()
        runCatching { pidFile.writeText(p.pid().toString()) }
        if (!awaitHealthy(p, free)) {
            val tail = logFile.takeIf { it.isFile }?.readLines()?.takeLast(6)?.joinToString("\n").orEmpty()
            p.destroyForcibly()
            process = null
            throw IllegalStateException(
                if (tail.isBlank()) "Модель не запустилась (нет ответа от сервера)" else "Модель не запустилась: $tail",
            )
        }
        running = model
        startIdleWatch()
    }

    /**
     * Убирает сервер, оставшийся от прошлого запуска, который был закрыт аварийно.
     * Без этого каждый перезапуск после сбоя оставлял бы ещё один llama-server на ~1 ГБ.
     */
    private fun killStaleServer() {
        val pid = runCatching { pidFile.readText().trim().toLong() }.getOrNull()
        runCatching { pidFile.delete() }
        if (pid == null || pid <= 0) return
        runCatching {
            ProcessHandle.of(pid).ifPresent { h ->
                val cmd = h.info().commandLine().orElse("")
                // Убиваем, только если это действительно наш llama-server (PID мог достаться другому процессу).
                if (h.isAlive && cmd.contains("llama-server", ignoreCase = true)) {
                    Logger.i("LocalLlm", "Останавливаю сервер от прошлого запуска (pid $pid)")
                    h.descendants().forEach { runCatching { it.destroy() } }
                    h.destroy()
                    runCatching { h.onExit().get(3, java.util.concurrent.TimeUnit.SECONDS) }
                    if (h.isAlive) {
                        h.descendants().forEach { runCatching { it.destroyForcibly() } }
                        h.destroyForcibly()
                    }
                }
            }
        }.onFailure { Logger.w("LocalLlm", "Не удалось убрать сервер от прошлого запуска", it) }
    }

    /** Раз в полминуты проверяем простой: если модель долго не нужна, выгружаем её и отдаём память ОС. */
    private fun startIdleWatch() {
        if (idleThread?.isAlive == true) return
        idleThread = Thread({
            while (true) {
                Thread.sleep(IDLE_CHECK_MS)
                if (process == null) break
                if (System.currentTimeMillis() - lastUsed > IDLE_STOP_MS) {
                    Logger.i("LocalLlm", "Модель простаивает ${IDLE_STOP_MS / 60_000} мин — освобождаю память")
                    stopServer()
                    _state.value = State.Off
                    break
                }
            }
        }, "llama-idle").apply { isDaemon = true; start() }
    }

    private suspend fun awaitHealthy(p: Process, port: Int): Boolean {
        val client = JdkHttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build()
        val deadline = System.currentTimeMillis() + 180_000
        while (System.currentTimeMillis() < deadline) {
            if (!p.isAlive) return false
            val ok = runCatching {
                val r = client.send(
                    HttpRequest.newBuilder(URI("http://127.0.0.1:$port/health")).timeout(Duration.ofSeconds(3)).GET().build(),
                    HttpResponse.BodyHandlers.discarding(),
                )
                r.statusCode() == 200
            }.getOrDefault(false)
            if (ok) return true
            delay(400)
        }
        return false
    }

    /** Остановить сервер: память возвращается системе сразу, а не при выходе из программы. */
    fun stop() {
        stopServer()
        _state.value = State.Off
    }

    private fun stopServer() {
        cached = null
        running = null
        runCatching { pidFile.delete() }
        val p = process
        process = null
        if (p == null) return
        runCatching {
            // На Windows llama-server запускает дочерние потоки внутри себя — гасим всё дерево.
            p.descendants().forEach { it.destroy() }
            p.destroy()
            if (!p.waitFor(5, java.util.concurrent.TimeUnit.SECONDS)) {
                p.descendants().forEach { it.destroyForcibly() }
                p.destroyForcibly()
            }
        }.onFailure { Logger.w("LocalLlm", "Не получилось остановить llama-server", it) }
    }

    /**
     * Прогреть сервер перед первым вопросом: тот же системный промпт уже разобран llama.cpp,
     * и настоящий ответ начинает печататься без паузы на чтение характера и правил.
     * Вызывается, пока человек говорит; ошибки прогрева на ответ не влияют.
     */
    suspend fun warmUp(system: String) {
        if (!ready) return
        val p = provider() ?: return
        runCatching {
            p.complete(
                AIRequest(
                    system = clean(system, SYSTEM_CHARS),
                    messages = listOf(ChatMessage(ChatMessage.Role.USER, "Привет")),
                    jsonMode = false,
                    maxTokens = 8,
                ),
            )
            lastUsed = System.currentTimeMillis()
        }.onFailure { Logger.w("LocalLlm", "Прогрев модели не удался", it) }
    }

    /** Провайдер для готового локального сервера; null — модель не запущена. */
    fun provider(): AIProvider? {
        val st = _state.value as? State.Ready ?: return null
        lastUsed = System.currentTimeMillis()
        val key = "${st.port}|${st.model.fileName}"
        cached?.takeIf { it.first == key }?.let { return it.second }
        val cfg = AIConfig(AIProviderType.CUSTOM, "http://127.0.0.1:${st.port}/v1", st.model.fileName, apiKey = "", embeddingsEnabled = false)
        val provider = runCatching { AIProviderFactory.create(http, cfg) }.getOrNull() ?: return null
        val wrapped = TrimmedProvider(provider)
        cached = key to wrapped
        return wrapped
    }

    /**
     * Тот же провайдер, но с обрезанным промптом: движок иногда идёт в модель напрямую
     * (разбор команды, запасной ответ), и без этого в неё уходят все сообщения разговора.
     * 3–4 тысячи токенов на процессоре — это те самые десятки секунд ожидания.
     */
    private inner class TrimmedProvider(private val base: AIProvider) : AIProvider {
        override val type: AIProviderType get() = base.type
        override val model: String get() = base.model
        override val supportsTools: Boolean get() = base.supportsTools
        override val supportsVision: Boolean get() = base.supportsVision
        override suspend fun listModels(): List<ai.nova.core.ai.ModelInfo> = base.listModels()

        override suspend fun complete(request: AIRequest): AIResponse {
            // Любой запрос продлевает жизнь сервера: пока модель нужна, память не освобождаем.
            lastUsed = System.currentTimeMillis()
            val system = trimSystem(request.system)
            val dialog = LocalChat.normalizeHistory(request.messages)
            val last = dialog.lastOrNull()
            var budget = HISTORY_CHARS - (last?.content?.length ?: 0).coerceAtMost(LAST_CHARS)
            // Двух последних обменов достаточно для «а почему он?» и «продолжай»:
            // длинная история удлиняет чтение промпта и заставляет модель повторяться.
            val earlier = dialog.dropLast(1).takeLast(4).reversed()
                .takeWhile { m -> budget -= m.content.length; budget > 0 }.reversed()
            val messages = LocalChat.normalizeHistory(earlier + listOfNotNull(last)).map { m ->
                ChatMessage(m.role, clean(m.content, if (m === last) LAST_CHARS else EARLIER_CHARS))
            }
            return base.complete(request.copy(system = system, messages = messages))
        }

        /** Сохраняет начало (правила) и конец (форма ответа и характер) длинного промпта. */
        private fun trimSystem(s: String): String {
            if (s.length <= SYSTEM_CHARS) return clean(s, SYSTEM_CHARS)
            val head = s.take(SYSTEM_CHARS * 2 / 3)
            val tail = s.takeLast(SYSTEM_CHARS / 3)
            return clean(head + "\n" + tail, SYSTEM_CHARS)
        }
    }

    /**
     * Офлайн-модель для движка Нова — тот же контракт, что [OfflineLlm] на телефоне:
     * свободные вопросы, разбор команд и навыки (сказки, пересказ) без облака.
     */
    val chat: LocalChat = object : LocalChat {
        override val available: Boolean get() = ready

        override suspend fun reply(system: String, history: List<ChatMessage>, maxTokens: Int, onChunk: ((String) -> Unit)?): String? {
            val p = provider() ?: return null
            // Промпт режем так же, как на телефоне: иначе на длинном разговоре в модель уходят
            // тысячи токенов, и один ответ на процессоре занимает десятки секунд.
            val trimmedSystem = clean(system, SYSTEM_CHARS)
            val room = if (trimmedSystem.length > 2000) SHORT_HISTORY_CHARS else HISTORY_CHARS
            // Шаблон Gemma требует строгого чередования user/assistant: склеиваем подряд идущие
            // реплики одной роли и начинаем с человека, иначе модель отвечает ошибкой шаблона.
            val dialog = LocalChat.normalizeHistory(history)
            val last = dialog.lastOrNull()
            var budget = room - (last?.content?.length ?: 0).coerceAtMost(LAST_CHARS)
            val earlier = dialog.dropLast(1).takeLast(4).reversed()
                .takeWhile { m -> budget -= m.content.length; budget > 0 }.reversed()
            val messages = LocalChat.normalizeHistory(earlier + listOfNotNull(last)).map { m ->
                ChatMessage(m.role, clean(m.content, if (m === last) LAST_CHARS else EARLIER_CHARS))
            }
            val text = p.complete(
                AIRequest(system = trimmedSystem, messages = messages, jsonMode = false, maxTokens = maxTokens.coerceIn(16, MAX_ANSWER_TOKENS)),
            ).text.trim()
            if (text.isEmpty()) return null
            onChunk?.invoke(text)
            return text
        }
    }

    private companion object {
        const val SYSTEM_CHARS = 3200
        const val HISTORY_CHARS = 1000
        const val LAST_CHARS = 650
        const val EARLIER_CHARS = 2000
        const val SHORT_HISTORY_CHARS = 300
        /** Лимит ответа как на телефоне: длинная генерация на процессоре — это секунды ожидания. */
        const val MAX_ANSWER_TOKENS = 600

        /** Простой, после которого сервер выгружается и возвращает ~1 ГБ памяти системе. */
        const val IDLE_STOP_MS = 3 * 60_000L
        const val IDLE_CHECK_MS = 30_000L

        /** Убирает суррогаты и режет строку: длина в символах, а не в токенах — как на телефоне. */
        fun clean(s: String, max: Int): String =
            buildString { s.forEach { ch -> if (!Character.isSurrogate(ch)) append(ch) } }
                .replace("<|", "< |").replace("|>", "| >").take(max)
    }

    fun close() {
        stopServer()
        _state.value = State.Off
        runCatching { http.close() }
    }
}
