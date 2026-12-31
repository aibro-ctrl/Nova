package ai.nova.app

import ai.nova.core.skills.agendaExtras
import android.content.Context
import ai.nova.app.data.DatabaseFactory
import ai.nova.app.device.AndroidDeviceController
import ai.nova.app.reminders.AlarmReminderScheduler
import ai.nova.app.security.KeystoreSecretStore
import ai.nova.app.security.KeystoreSessionStore
import ai.nova.app.settings.SettingsRepository
import ai.nova.app.sync.NetworkMonitor
import ai.nova.app.sync.SyncScheduler
import ai.nova.app.voice.AndroidSpeechRecognizerProvider
import ai.nova.app.voice.AndroidTtsProvider
import ai.nova.app.voice.VoiceController
import ai.nova.app.voice.VoskEngine
import ai.nova.app.voice.VoskModelManager
import ai.nova.app.voice.VoskSpeechProvider
import ai.nova.core.ai.AIConfig
import ai.nova.core.ai.AIRequest
import ai.nova.core.ai.ChatMessage
import ai.nova.core.ai.AIProvider
import ai.nova.core.ai.AIProviderFactory
import ai.nova.core.ai.AIProviderType
import ai.nova.core.ai.EmbeddingProvider
import ai.nova.core.assistant.ActionExecutor
import ai.nova.core.assistant.AssistantEngine
import ai.nova.core.assistant.AssistantSettings
import ai.nova.core.assistant.TargetResolver
import ai.nova.core.auth.AuthManager
import ai.nova.core.auth.AuthState
import ai.nova.core.auth.SupabaseAuthClient
import ai.nova.core.data.LocalStore
import ai.nova.core.remote.PostgrestRemote
import ai.nova.core.remote.SupabaseConfig
import ai.nova.core.search.SearchService
import ai.nova.core.sync.SyncEngine
import ai.nova.core.translate.GoogleTranslate
import ai.nova.core.translate.PhotoText
import ai.nova.core.util.Logger
import ai.nova.core.util.SystemTimeSource
import io.ktor.client.HttpClient
import io.ktor.client.engine.android.Android
import io.ktor.client.plugins.HttpTimeout
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Ручное внедрение зависимостей: один объект собирает все слои.
 * UI → VoiceController/ViewModel → AssistantEngine (core) → репозитории (core) → SQLCipher / Supabase.
 */
class AppContainer(private val context: Context) {
    /** Сбой в фоновой корутине пишется в журнал и не роняет приложение (раньше любое необработанное исключение завершало процесс). */
    private val backgroundErrors = kotlinx.coroutines.CoroutineExceptionHandler { _, e ->
        if (e !is kotlinx.coroutines.CancellationException) ai.nova.core.util.Logger.e("App", "Необработанный сбой в фоне", e)
    }
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + backgroundErrors)
    val time = SystemTimeSource()

    val secrets = KeystoreSecretStore(context)
    val settings = SettingsRepository(context, appScope)
    /** Отправка в Telegram от имени владельца: через «Ответить» уведомления или само приложение Telegram. */
    val telegram by lazy { ai.nova.app.telegram.TelegramSender() }
    /** Что Нова сделала: журнал действий, только на этом телефоне. */
    val journal = ai.nova.app.diagnostics.ActionJournal(context)

    /** Факты из открытых источников для ответов на любые вопросы: без ключей и настроек. */
    val research: ai.nova.core.skills.ResearchService by lazy { ai.nova.core.skills.ResearchService(http) }

    /** Интернет-исследование: несколько запросов, независимые страницы и ссылки под ответом. */
    val webResearch: ai.nova.core.web.ResearchManager by lazy { ai.nova.core.web.ResearchManager(http) }

    private val googleTranslate by lazy { GoogleTranslate(http) }

    /** Клиент создаётся при первом запросе: его загрузка на старте съедала секунды и приводила к ANR. */
    val http: HttpClient by lazy {
        HttpClient(Android) {
            expectSuccess = false
            install(HttpTimeout) {
                // Было 90 секунд: при медленной сети «думаю» висело полторы минуты, и система убивала приложение.
                connectTimeoutMillis = 10_000
                requestTimeoutMillis = 30_000
                socketTimeoutMillis = 30_000
            }
        }
    }

    /** БД открывается лениво и заранее прогревается в фоне (ключ SQLCipher — тяжёлая операция). */
    val store: LocalStore by lazy { LocalStore(DatabaseFactory.create(context, secrets), time) }

    // --- Supabase ---
    fun supabaseConfig(): SupabaseConfig {
        val s = settings.settings.value
        // Значения из сборки; если её собрали без gradle-свойств (CI, старый APK),
        // берём общий публичный сервер — иначе вход по QR и синхронизация молча не настраиваются.
        val builtInUrl = BuildConfig.SUPABASE_URL.ifBlank { DEFAULT_SUPABASE_URL }
        val builtInKey = BuildConfig.SUPABASE_ANON_KEY.ifBlank { DEFAULT_SUPABASE_ANON_KEY }
        val url = s.supabaseUrlOverride.ifBlank { builtInUrl }
        val key = secrets.get(KeystoreSecretStore.SUPABASE_ANON_OVERRIDE)?.takeIf { s.supabaseUrlOverride.isNotBlank() } ?: builtInKey
        return SupabaseConfig(url, key)
    }

    val auth = AuthManager(
        clientProvider = { supabaseConfig().takeIf { it.isConfigured }?.let { SupabaseAuthClient(http, it) } },
        store = KeystoreSessionStore(secrets),
        time = time,
        onLockChanged = { until -> appScope.launch { settings.setLoginLockedUntil(until) } },
    )

    init {
        // Пауза после неверных паролей хранится в настройках: перезапуск её не снимает.
        appScope.launch { auth.throttle.restore(settings.current().loginLockedUntil) }
    }

    /**
     * Ключ шифрования данных аккаунта: в базе только шифротекст, ключ живёт на устройствах.
     * На Android он дополнительно зашифрован ключом из Android Keystore.
     */
    val dataKeys = ai.nova.core.crypto.DataKeyStore(
        cache = object : ai.nova.core.crypto.DataKeyStore.KeyCache {
            override fun get(accountId: String): ByteArray? = secrets.get(KeystoreSecretStore.dataKey(accountId))
                ?.let { runCatching { java.util.Base64.getDecoder().decode(it) }.getOrNull() }

            override fun put(accountId: String, key: ByteArray?) =
                secrets.put(KeystoreSecretStore.dataKey(accountId), key?.let { java.util.Base64.getEncoder().encodeToString(it) })
        },
        keys = { ai.nova.core.crypto.AccountKeyStore(http, supabaseConfig()) { force -> auth.accessToken(force) } },
    )

    /** Пароль нужен только чтобы развернуть ключ: на устройстве он не сохраняется. */
    suspend fun unlockEncryption(password: String): Boolean {
        val id = auth.userId ?: return false
        // Сначала убеждаемся, что пароль верный: ключ заворачивается в него, и опечатка
        // сделала бы облачную копию нечитаемой на других устройствах.
        if (!auth.verifyPassword(password)) return false
        val created = runCatching { dataKeys.unlock(id, password) }.getOrNull() ?: return false
        // Ключ появился впервые: старые записи в базе лежат открытым текстом — отправляем их заново.
        if (created) runCatching { store.markAllDirty() }
        // Пароль введён вручную — это явный вход: устройство снова попадает в список аккаунта.
        deviceIdentity()?.let { me -> runCatching { deviceRegistry.register(me) } }
        return true
    }

    /** Подхватить ключ, сохранённый на этом телефоне, — вход без пароля после перезапуска. */
    fun restoreEncryption() {
        auth.userId?.let { dataKeys.restore(it) }
    }

    /**
     * Подтвердить код компьютера, показанный на экране Windows: телефон уже вошёл в аккаунт
     * и выдаёт компьютеру одноразовый вход. Свои токены телефон никуда не передаёт.
     *
     * Если в QR есть секрет компьютера, телефон передаёт ему и ключ шифрования —
     * иначе компьютер попросит пароль. Сервер видит только шифротекст ключа.
     */
    suspend fun linkComputer(scanned: String) {
        val parsed = ai.nova.core.auth.DeviceLinkCodes.parseQr(scanned)
            ?: throw ai.nova.core.auth.AuthException.Server("Это не код Нова")
        val (code, pairingSecret) = parsed
        val client = supabaseConfig().takeIf { it.isConfigured }
            ?.let { ai.nova.core.auth.DeviceLinkClient(http, it) }
            ?: throw ai.nova.core.auth.AuthException.NotConfigured()
        val keyBlob = pairingSecret?.let { secret ->
            dataKeys.key()?.let { key ->
                ai.nova.core.crypto.AccountCrypto.encrypt(key, ai.nova.core.crypto.AccountCrypto.pairingKey(secret))
            }
        }
        // Токен берём лениво: при 401 сервер просит телефон обновить сессию, и запрос повторяется.
        client.confirm(code, { force -> auth.accessToken(force) }, keyBlob)
    }

    /** Отключить синхронизацию на этом устройстве; записи остаются и работают локально. */
    suspend fun disconnectSync() {
        syncScheduler.cancelAll()
        auth.signOut()
    }

    // --- Устройства аккаунта ---

    /** Список устройств, которые синхронизируются с этим аккаунтом, и время их последней связи. */
    val deviceRegistry: ai.nova.core.sync.RemoteDeviceRegistry
        get() = ai.nova.core.sync.RemoteDeviceRegistry(PostgrestRemote(http, supabaseConfig()) { force -> auth.accessToken(force) })

    /** Команды с других устройств: компьютер просит телефон отозваться — «найди телефон». */
    val phoneCommands: ai.nova.core.sync.PhoneCommands
        get() = ai.nova.core.sync.PhoneCommands({ PostgrestRemote(http, supabaseConfig()) { force -> auth.accessToken(force) } })

    /** Выполнить команды, пришедшие с других устройств. Возвращает число выполненных. */
    suspend fun runPhoneCommands(): Int {
        if (auth.userId == null) return 0
        return phoneCommandsMutex.withLock {
            var done = 0
            val handled = handledPhoneCommands()
            for (command in phoneCommands.pending()) {
                // Локальная отметка: если сервер не принял подтверждение (нет сети или старая отметка
                // времени), телефон не должен звонить по той же команде на каждой синхронизации.
                if (command.isRing && command.id !in handled) {
                    val started = ai.nova.app.media.RingService.start(
                        context,
                        "Я здесь!",
                        listOf(command.note.ifBlank { "Нова ищет телефон" }, "Коснитесь, чтобы остановить.").joinToString(". "),
                        loud = true,
                        flash = true,
                    )
                    if (started) {
                        markPhoneCommandHandled(command.id)
                        handled += command.id
                    }
                } else if (command.isFindWatch) {
                    // «Найди часы» с компьютера: телефон просит часы подать голос по Wearable-каналу.
                    appScope.launch {
                        runCatching { watchFinder.find() }
                            .onFailure { ai.nova.core.util.Logger.w("PhoneCommands", "Не удалось найти часы", it) }
                    }
                }
                if (phoneCommands.consume(command)) done++
            }
            done
        }
    }

    /** Не даёт Realtime и синхронизации одновременно выполнить одну и ту же команду. */
    private val phoneCommandsMutex = Mutex()

    private fun phoneCommandPrefs() = context.getSharedPreferences("nova_phone_commands", Context.MODE_PRIVATE)

    private fun handledPhoneCommands(): MutableSet<String> =
        phoneCommandPrefs().getString(KEY_HANDLED_PHONE_COMMANDS, "").orEmpty()
            .split('\n').filter { it.isNotBlank() }.toMutableSet()

    private fun markPhoneCommandHandled(id: String) {
        val ids = handledPhoneCommands()
        ids += id
        while (ids.size > KEEP_HANDLED_PHONE_COMMANDS) ids.remove(ids.first())
        phoneCommandPrefs().edit().putString(KEY_HANDLED_PHONE_COMMANDS, ids.joinToString("\n")).apply()
    }

    /**
     * Мгновенные команды с других устройств по Supabase Realtime. Работает, пока жив процесс
     * (в том числе во время фонового прослушивания); отдельного постоянного сервиса нет.
     */
    private val realtimeCommands: ai.nova.core.sync.RealtimeCommands by lazy {
        ai.nova.core.sync.RealtimeCommands(
            config = { supabaseConfig() },
            token = { force -> auth.accessToken(force) },
            userId = { auth.userId },
            onEvent = { runCatching { runPhoneCommands() }.onFailure { ai.nova.core.util.Logger.w("Realtime", "Команда не выполнена", it) } },
        )
    }

    /** Постоянный id телефона и понятное имя — так устройство видно в списке на других устройствах. */
    fun deviceIdentity(): ai.nova.core.sync.DeviceIdentity? {
        val account = auth.userId ?: return null
        // id свой у каждого аккаунта: строка прежнего аккаунта новому недоступна (RLS),
        // и регистрация того же id под другим аккаунтом упёрлась бы в 403.
        val key = KeystoreSecretStore.deviceId(account)
        val id = secrets.get(key)
            ?: java.util.UUID.randomUUID().toString().also { secrets.put(key, it) }
        return ai.nova.core.sync.DeviceIdentity(id, deviceName(), "android")
    }

    private fun deviceName(): String {
        val make = android.os.Build.MANUFACTURER.orEmpty().replaceFirstChar { it.uppercase() }
        val model = android.os.Build.MODEL.orEmpty()
        return listOf(make, model).filter { it.isNotBlank() }.joinToString(" ")
            .ifBlank { "Телефон" }
            .take(60)
    }

    /** Синхронизация, которая знает об устройствах: отвязанное устройство выходит из аккаунта. */
    val deviceSync: ai.nova.core.sync.DeviceSync by lazy {
        ai.nova.core.sync.DeviceSync(
            engine = syncEngine,
            devices = { deviceRegistry },
            identity = { deviceIdentity() },
            onRevoked = {
                syncScheduler.cancelAll()
                dataKeys.forget()
                auth.signOut()
            },
        )
    }

    suspend fun syncNow(): ai.nova.core.sync.SyncReport = deviceSync.sync()

        /** Устройства для показа: отвязанные в списке не нужны. */
    suspend fun syncedDevices(): List<ai.nova.core.sync.SyncDevice> =
        runCatching { deviceRegistry.list().filter { !it.revoked } }.getOrDefault(emptyList())

    /** Отвязать устройство: при следующем обмене оно выйдет из аккаунта и забудет ключ. */
    suspend fun unlinkDevice(id: String): Boolean = runCatching { deviceRegistry.revoke(id) }.isSuccess

    /** Удалить данные аккаунта из облака (локальные записи остаются) и выйти. */
    suspend fun deleteCloudData(): Result<Unit> = runCatching {
        val id = auth.userId ?: error("Нет входа в аккаунт")
        ai.nova.core.remote.CloudWipe(http, supabaseConfig()) { force -> auth.accessToken(force) }.wipe(id)
        disconnectSync()
    }

    /** Резервная копия в зашифрованный файл и восстановление из него. */
    val backup: ai.nova.core.backup.BackupService by lazy {
        ai.nova.core.backup.BackupService(store, ai.nova.app.backup.AppBackupExtras(geo, settings), BuildConfig.VERSION_NAME)
    }

    val syncScheduler = SyncScheduler(context)
    val syncEngine: SyncEngine by lazy { SyncEngine(
        local = store,
        remote = object : ai.nova.core.remote.RemoteDataSource {
            // Конфигурация может меняться в настройках — создаём клиент на каждый вызов.
            // Строки уходят в базу зашифрованными: без ключа синхронизация не отправляет ничего.
            private fun remote() = ai.nova.core.crypto.EncryptedRemote(
                PostgrestRemote(http, supabaseConfig()) { force -> auth.accessToken(force) },
            ) { dataKeys.key() }
            override suspend fun upsert(table: String, rows: List<kotlinx.serialization.json.JsonObject>) = remote().upsert(table, rows)
            override suspend fun fetchChanges(table: String, since: java.time.Instant?, afterId: String?, limit: Int) = remote().fetchChanges(table, since, afterId, limit)
            override suspend fun fetchSingle(table: String) = remote().fetchSingle(table)
        },
        profile = settings,
        userId = { auth.userId },
        // История чата уходит на сервер открытым текстом — только если пользователь сам включил.
        // Здоровье едет, только пока в настройках разрешено делиться им с компьютером.
        tableEnabled = { key ->
            when (key) {
                "conversation_messages" -> settings.settings.value.syncChat
                // Здоровье едет строками «заметок» под своим ключом: тумблер всё равно его выключает.
                "health" -> settings.settings.value.healthShare
                else -> true
            }
        },
    ) }
    /**
     * Здоровье уходит на компьютер по домашней сети само, когда телефон оказался рядом с ним.
     * Если человек вошёл в аккаунт, тот же путь не нужен: здоровье едет зашифрованной синхронизацией.
     *
     * Объявлено до [network]: сетевой колбэк приходит из системного потока сразу после регистрации,
     * и обращение к ещё не созданному полю уронило бы приложение.
     */
    val healthAuto: ai.nova.app.health.HealthAutoSync = ai.nova.app.health.HealthAutoSync(
        scope = appScope,
        signedIn = { auth.userId != null },
        enabled = { settings.settings.value.healthLan },
        send = {
            // Сначала свежие шаги/сон/пульс, потом отпечаток и отправка на компьютер.
            runCatching { refreshHealth() }
            healthSend.autoSend()
        },
    )

    val network = NetworkMonitor(
        context,
        onOnline = { if (auth.state.value is AuthState.SignedIn) syncScheduler.requestSoon(1) },
        // Смена сети (в том числе «пришли домой») — повод отправить здоровье на компьютер, если аккаунта нет.
        onNetwork = { healthAuto.requestSoon() },
    )

    /** Google Таблица: записи уезжают в лист через веб-приложение Apps Script (без OAuth). */
    val sheetsSync: ai.nova.core.sync.SheetsSyncEngine by lazy {
        ai.nova.core.sync.SheetsSyncEngine(
            store = store,
            http = http,
            config = {
                val s = settings.current()
                val id = ai.nova.core.sync.SheetsSync.spreadsheetId(s.sheetsId)
                val url = s.sheetsWebAppUrl.trim()
                val token = secrets.get(KeystoreSecretStore.SHEETS_TOKEN)?.trim().orEmpty()
                if (id == null || url.isEmpty() || token.isEmpty()) {
                    null
                } else {
                    ai.nova.core.sync.SheetsSyncEngine.Config(id, url, token)
                }
            },
            includeChat = { settings.current().syncChat },
            onSynced = { settings.setSheetsLastSyncAt(it.toEpochMilli()) },
        )
    }
    val sheetsScheduler = ai.nova.app.sync.SheetsScheduler(context)

    /** Дублирование напоминаний в календарь телефона: без OAuth, через CalendarContract. */
    val calendarMirror: ai.nova.app.calendar.CalendarMirror by lazy {
        ai.nova.app.calendar.CalendarMirror(context, store, settings)
    }

    // --- AI ---
    /** Все включённые провайдеры в порядке приоритета (ключи — из Keystore). */
    fun aiConfigs(): List<AIConfig> {
        val s = settings.settings.value
        return s.activeProviders.map { p -> aiConfig(p.type) }
    }

    fun aiConfig(type: AIProviderType): AIConfig {
        val p = settings.settings.value.provider(type)
        return AIConfig(
            type = type,
            endpoint = p.endpoint,
            model = p.model,
            apiKey = secrets.get(KeystoreSecretStore.aiKey(type.id)).orEmpty(),
            embeddingsEnabled = settings.settings.value.embeddingsEnabled,
        )
    }

    /** Списки моделей, загруженные с серверов провайдеров (на время работы приложения). */
    val modelCache = mutableMapOf<AIProviderType, List<ai.nova.core.ai.ModelInfo>>()

    fun aiConfigured(): Boolean = aiConfigs().any { it.isComplete } || cloudActive()

    /** «Облако Нова» доступно: сервер настроен в сборке, пользователь вошёл и не выключил облако. */
    fun cloudActive(): Boolean = settings.settings.value.novaCloud && auth.state.value is AuthState.SignedIn && supabaseConfig().isConfigured

    /** Облако Нова идёт первым (без ключа пользователя), затем провайдеры пользователя. */
    /**
     * Распознать текст с фотографии. Сначала читаем на устройстве (Tesseract, русский + английский):
     * это работает без интернета и ключей, а фото никуда не уходит. Если на устройстве не вышло —
     * пробуем облачную модель, которая видит изображения, и только потом честно сообщаем об ошибке.
     */
    suspend fun readPhotoText(jpeg: ByteArray): Result<String> {
        return try {
        val local = runCatching { onDeviceText(jpeg) }.getOrNull()
        if (!local.isNullOrBlank()) return Result.success(local)
        val reply = aiProvider().complete(
            AIRequest(
                system = "Ты распознаёшь текст на фотографиях и возвращаешь только сам текст.",
                messages = listOf(
                    ChatMessage(
                        ChatMessage.Role.USER,
                        "Выпиши весь текст с фотографии, сохраняя порядок строк и переносы. Договоры, чеки, " +
                            "вывески, экраны — всё подряд. Не добавляй пояснений и не переводи. " +
                            "Если текста нет, ответь: Текст не найден.",
                    ),
                ),
                jsonMode = false,
                maxTokens = 1500,
                imageJpeg = jpeg,
            ),
        )
        val text = reply.text.trim().trim('"')
        if (text.isBlank() || text.equals("Текст не найден", ignoreCase = true) || text.equals("Текст не найден.", ignoreCase = true)) {
            Result.failure(IllegalStateException("На фото не нашлось текста. Снимите ближе и ровнее."))
        } else {
            Result.success(text)
        }
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: ai.nova.core.ai.AIException.NotConfigured) {
        Result.failure(IllegalStateException("Не удалось прочитать текст. Снимите ближе, ровнее и при хорошем свете — либо подключите модель, которая видит изображения."))
    } catch (e: Exception) {
        Result.failure(e)
    }
    }

    private val tessReady by lazy { ensureTessData() }

    /** Копирует русскую и английскую модели Tesseract в файлы приложения при первом чтении. */
    private fun ensureTessData(): String {
        val root = java.io.File(context.filesDir, "ocr")
        val tessdata = java.io.File(root, "tessdata").apply { mkdirs() }
        listOf("rus.traineddata", "eng.traineddata").forEach { name ->
            val out = java.io.File(tessdata, name)
            if (!out.exists() || out.length() == 0L) {
                runCatching {
                    context.assets.open("tessdata/$name").use { input -> out.outputStream().use { input.copyTo(it) } }
                }.onFailure { ai.nova.core.util.Logger.w("OCR", "Не удалось распаковать $name", it) }
            }
        }
        return root.absolutePath
    }

    /** OCR на устройстве: Tesseract читает русский и английский, уменьшаем снимок и учитываем поворот EXIF. */
    private suspend fun onDeviceText(jpeg: ByteArray): String? = kotlinx.coroutines.withContext(Dispatchers.IO) {
        val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, bounds)
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 2200) sample *= 2
        val decoded = android.graphics.BitmapFactory.decodeByteArray(
            jpeg, 0, jpeg.size,
            android.graphics.BitmapFactory.Options().apply { inSampleSize = sample },
        ) ?: return@withContext null
        val rotated = runCatching { rotateByExif(jpeg, decoded) }.getOrDefault(decoded)
        val bitmap = runCatching { cropMainContent(rotated) }.getOrDefault(rotated)
        try {
            // Читаем русский и английский отдельными прогонами: «rus+eng» на английском фото
            // иногда переводил латиницу в кириллическую кашу, и перевод получался бессмысленным.
            val candidates = listOf("rus", "eng", "rus+eng").mapNotNull { language ->
                val base = com.googlecode.tesseract.android.TessBaseAPI()
                try {
                    if (!base.init(tessReady, language)) return@mapNotNull null
                    base.setPageSegMode(com.googlecode.tesseract.android.TessBaseAPI.PageSegMode.PSM_AUTO)
                    base.setImage(bitmap)
                    val lines = readOcrLines(base, bitmap.width, bitmap.height)
                    val text = PhotoText.composeOcr(lines, bitmap.width, bitmap.height)
                    if (text.count { ch -> ch.isLetterOrDigit() } < 2) return@mapNotNull null
                    val confidence = runCatching { base.meanConfidence() }.getOrDefault(0)
                    PhotoText.OcrCandidate(language, text, confidence)
                } catch (e: Exception) {
                    ai.nova.core.util.Logger.w("OCR", "Tesseract ($language) не прочитал фото", e)
                    null
                } finally {
                    runCatching { base.recycle() }
                }
            }
            PhotoText.chooseOcr(candidates)
        } finally {
            if (rotated !== decoded) runCatching { rotated.recycle() }
            if (bitmap !== rotated) runCatching { bitmap.recycle() }
            runCatching { decoded.recycle() }
        }
    }

    /** Строки Tesseract с координатами и уверенностью — нужны, чтобы отсеять мусор и собрать абзацы. */
    private fun readOcrLines(
        base: com.googlecode.tesseract.android.TessBaseAPI,
        width: Int,
        height: Int,
    ): List<PhotoText.OcrLine> {
        val out = ArrayList<PhotoText.OcrLine>()
        // getUTF8Text запускает распознавание страницы; без него итератор строк пуст.
        val raw = runCatching { base.getUTF8Text() }.getOrNull()?.trim().orEmpty()
        try {
            val it = base.resultIterator
            if (it != null) {
                try {
                    it.begin()
                    while (true) {
                        val text = it.getUTF8Text(com.googlecode.tesseract.android.TessBaseAPI.PageIteratorLevel.RIL_TEXTLINE)?.trim().orEmpty()
                        if (text.isNotEmpty()) {
                            val rect = it.getBoundingRect(com.googlecode.tesseract.android.TessBaseAPI.PageIteratorLevel.RIL_TEXTLINE)
                            val confidence = it.confidence(com.googlecode.tesseract.android.TessBaseAPI.PageIteratorLevel.RIL_TEXTLINE).toInt()
                            if (rect != null && rect.width() > 0 && rect.height() > 0) {
                                out += PhotoText.OcrLine(text, rect.left, rect.top, rect.right, rect.bottom, confidence)
                            }
                        }
                        if (!it.next(com.googlecode.tesseract.android.TessBaseAPI.PageIteratorLevel.RIL_TEXTLINE)) break
                    }
                } finally {
                    runCatching { it.delete() }
                }
            }
        } catch (e: Exception) {
            ai.nova.core.util.Logger.w("OCR", "Не удалось разобрать строки Tesseract", e)
        }
        if (out.isEmpty() && raw.isNotEmpty()) {
            // Запасной путь, если итератор строк недоступен: обычный текст без координат.
            val conf = runCatching { base.meanConfidence() }.getOrDefault(0)
            val inset = minOf(4, width / 10)
            raw.lines().filter { it.isNotBlank() }.forEachIndexed { i, line ->
                out += PhotoText.OcrLine(line.trim(), inset, i * 20, maxOf(width - inset, inset), i * 20 + 18, conf)
            }
        }
        return out
    }

    /**
     * Оставляет в снимке основную светлую область: тёмная боковая панель интерфейса
     * с обрывками строк не попадает в распознавание.
     */
    private fun cropMainContent(bitmap: android.graphics.Bitmap): android.graphics.Bitmap {
        val w = bitmap.width
        val h = bitmap.height
        if (w < 80 || h < 80) return bitmap
        val stepX = maxOf(1, w / 180)
        val stepY = maxOf(1, h / 120)
        val xs = ArrayList<Int>()
        val luma = ArrayList<Int>()
        var x = 0
        while (x < w) {
            var sum = 0
            var count = 0
            var y = 0
            while (y < h) {
                val p = bitmap.getPixel(x, y)
                val r = (p shr 16) and 0xFF
                val g = (p shr 8) and 0xFF
                val b = p and 0xFF
                sum += (r * 299 + g * 587 + b * 114) / 1000
                count++
                y += stepY
            }
            xs += x
            luma += if (count > 0) sum / count else 0
            x += stepX
        }
        val range = PhotoText.mainContentColumns(luma.toIntArray()) ?: return bitmap
        val left = xs[range.first]
        val right = minOf(w, xs[range.last] + stepX)
        if (right - left < w * 0.2) return bitmap
        val cropped = android.graphics.Bitmap.createBitmap(bitmap, left, 0, right - left, h)
        return cropped
    }

    private fun rotateByExif(jpeg: ByteArray, bitmap: android.graphics.Bitmap): android.graphics.Bitmap {
        val tmp = java.io.File(context.cacheDir, "ocr-${System.nanoTime()}.jpg")
        return try {
            tmp.writeBytes(jpeg)
            val exif = android.media.ExifInterface(tmp.absolutePath)
            val degrees = when (exif.getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, android.media.ExifInterface.ORIENTATION_NORMAL)) {
                android.media.ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                android.media.ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                android.media.ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
            if (degrees == 0f) bitmap else {
                val matrix = android.graphics.Matrix().apply { postRotate(degrees) }
                android.graphics.Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
            }
        } finally {
            tmp.delete()
        }
    }

    /**
     * Перевести распознанный с фото текст на русский.
     * Сначала Google Перевод (без ключей и настройки), затем подключённая AI-модель как запасной путь.
     */
    suspend fun translatePhotoText(text: String): Result<String> {
        val clean = text.trim()
        if (clean.isEmpty()) return Result.failure(IllegalStateException("Нечего переводить."))
        // Если подключена AI-модель, она переводит естественнее и понимает контекст;
        // без модели — Google Перевод, но с восстановленными абзацами и правкой терминов.
        val provider = runCatching { translationAiProvider() }.getOrNull()
        if (provider != null) {
            try {
                val out = provider.complete(
                    AIRequest(
                        system = "Ты профессиональный переводчик новостей и документов. Переведи текст на естественный русский язык, " +
                            "не буквально, сохрани абзацы и переносы строк. Аббревиатуры раскрывай по смыслу (AG — генеральный прокурор, " +
                            "FBI — ФБР, CIA — ЦРУ). Ответь только переводом.",
                        messages = listOf(ChatMessage(ChatMessage.Role.USER, clean.take(4000))),
                        jsonMode = false,
                        maxTokens = 2500,
                    ),
                ).text.trim().trim('"', '«', '»')
                if (out.isNotEmpty()) return Result.success(out)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                ai.nova.core.util.Logger.w("Translate", "AI-перевод не получился: ${e.message}")
            }
        }
        val prepared = PhotoText.prepareForTranslation(clean)
        val google = runCatching { googleTranslate.toRussian(prepared) }.getOrNull()
        if (!google.isNullOrBlank()) return Result.success(google)
        return Result.failure(IllegalStateException("Не удалось перевести текст. Проверьте интернет и попробуйте ещё раз."))
    }

    /** Сохранить распознанный текст заметкой: пригодится, чтобы не перепечатывать документ. */
    suspend fun savePhotoText(text: String): Boolean = runCatching {
        store.notes.create(ai.nova.core.model.NoteKind.NOTE, "Текст с фото", text, listOf("фото", "текст"))
        true
    }.getOrDefault(false)

    /**
     * Дни рождения из контактов с кешем на 10 минут: домашний экран не должен заново читать
     * телефонную книгу каждый раз, когда человек возвращается на главную.
     */
    private var contactBirthdaysCache: Pair<Long, List<Pair<String, java.time.MonthDay>>>? = null

    suspend fun contactBirthdaysCached(): List<Pair<String, java.time.MonthDay>> {
        val now = System.currentTimeMillis()
        contactBirthdaysCache?.takeIf { now - it.first < 10 * 60_000L }?.let { return it.second }
        val value = runCatching { skillHost.contactBirthdays() }.getOrDefault(emptyList())
        contactBirthdaysCache = now to value
        return value
    }

    private suspend fun aiProvider(): AIProvider = aiProvider(includeUserConfigs = false)

    /**
     * Провайдер для явного перевода. Человек прямо просит перевести фразу, поэтому настроенный
     * ключ пользователя используем даже при выключенном общем тумблере AI. Без ключа цепочка
     * пуста, и перевод остаётся на офлайн-словаре.
     */
    private suspend fun translationAiProvider(): AIProvider = aiProvider(includeUserConfigs = true)

    private suspend fun aiProvider(includeUserConfigs: Boolean): AIProvider {
        val cloud = if (cloudActive()) auth.accessToken()?.let { token ->
            AIConfig(AIProviderType.NOVA_CLOUD, supabaseConfig().url.trimEnd('/') + "/functions/v1/ai-proxy", "auto", token, embeddingsEnabled = false)
        } else null
        val user = if (includeUserConfigs || settings.settings.value.useAI) aiConfigs() else emptyList()
        return AIProviderFactory.createChain(http, listOfNotNull(cloud) + user)
    }
    private fun embeddingProvider(): EmbeddingProvider? =
        if (network.online.value && settings.settings.value.useAI) AIProviderFactory.createEmbeddings(http, aiConfigs()) else null

    // --- Ассистент ---
    val reminderScheduler = AlarmReminderScheduler(context)
    /** Какие напоминания «настойчивые» (повторяются, пока не нажато «Готово»). */
    val nags = ai.nova.app.reminders.NagStore(context)
    val search: SearchService by lazy { SearchService(store.notes, store.tasks, store.reminders, store.memories, store.embeddings) { embeddingProvider() } }
    private val resolver by lazy { TargetResolver(search, store.notes, store.tasks, store.reminders, store.memories) }
    /** Команды телефону (таймер, будильник, приложения, звонки…); запасной таймер — напоминание Нова. */
    val launcher = ai.nova.app.device.BackgroundLauncher(context)
    val systemAccess = ai.nova.app.device.SystemAccess(context)
    val updates = ai.nova.app.update.UpdateManager(context, systemAccess)
    val appLock = ai.nova.app.security.AppLock(context)
    val appAccess = ai.nova.app.device.AppAccess(context) { settings.settings.value }
    val permissions = ai.nova.app.device.PermissionBroker(context)
    /** Свои таймеры и напоминания по месту. */
    val timers = ai.nova.app.reminders.NovaTimers(context)
    /** Свои будильники: их можно перечислить, выключить и отложить голосом. */
    val alarms = ai.nova.app.reminders.NovaAlarms(context)
    val geo = ai.nova.app.reminders.GeoReminders(context)
    /** Дыхание и медитация голосом; «я за рулём» — сообщения вслух. */
    val relaxation = ai.nova.app.health.Relaxation(appScope) { speech.speak(it) }
    val driving = ai.nova.app.health.DrivingMode(context, appScope) { speech.speak(it) }
    /** Где телефон — для ближайших мест и геозон. */
    private val locator = ai.nova.app.device.Locator(context)
    /** Название и адрес по координатам (OpenStreetMap): вид места ищут сами карты. */
    private val streetPlaces by lazy { ai.nova.app.device.StreetPlaces(http) }
    /** Поиск часов: просит приложение Нова на часах подать голос. */
    private val watchFinder by lazy { ai.nova.app.health.WatchFinder(context) }

    val device = AndroidDeviceController(context, launcher, appAccess, permissions, fallbackReminder = { text, at ->
        val r = store.reminders.create(text, at, null, time.zone().id)
        reminderScheduler.schedule(r)
    }, timers = timers, alarms = alarms, relaxation = relaxation, driving = driving,
        // Карты из настроек: «в 2ГИС», «в Google» — иначе открываем те, что назначены системой для geo:.
        mapsApp = { ai.nova.core.assistant.MapsApp.fromId(settings.settings.value.mapsApp) },
        // Где искать в интернете: Android не сообщает поисковик браузера, поэтому выбор хранит Нова.
        searchEngine = { ai.nova.core.assistant.SearchEngine.fromId(settings.settings.value.searchEngine) },
        // «Мой город»: маршрут ищется в нём; пусто — как раньше, по последнему городу карт.
        city = { settings.settings.value.city.takeIf { it.isNotBlank() } },
        // «Я дома», «это моя работа»: маршрут до сохранённого места строится по координатам.
        places = { geo.places() },
        // Ближайшее место ищем сами: карты по слову показывают список, а маршрут строят по точке.
        streetPlaces = streetPlaces,
        here = {
            val at = locator.current()
            at?.let { it.latitude to it.longitude }
        },
        // «Где часы», «найди часы»: часы звенят, пока их не найдут.
        watchFinder = watchFinder,
        // Голосовая отправка в Telegram от имени владельца: пользователю, группе или каналу.
        telegram = telegram)
    /** Связь с «Финансовым помощником»: траты уходят туда, ответы о деньгах — оттуда. */
    val finance = ai.nova.app.device.FinanceBridge(context, appScope)
    /** Траты, которые заодно уходят в помощник. Сама Нова пишет их так же, как раньше. */
    val expenses: ai.nova.core.domain.ExpenseRepository by lazy { ai.nova.core.finance.FinanceLinkedExpenses(store.expenses, finance) }
    /** Погода, курсы, новости, сообщения, экран, радио, игры, сказки… */
    val skillHost = ai.nova.app.device.AndroidSkillHost(
        context, permissions, launcher, timers, geo,
        onUserName = { n -> appScope.launch { settings.setUserName(n.orEmpty()) } },
        onCity = { c -> appScope.launch { settings.setCity(c.orEmpty()) } },
        onBirthday = { b -> appScope.launch { settings.setBirthday(b?.iso().orEmpty()) } },
        onAgeYears = { years -> appScope.launch { settings.setAgeYears(years ?: 0) } },
        sizes = {
            val v = settings.settings.value
            ai.nova.core.shopping.BodySizes.of(v.shoeSize, v.topSize, v.bottomSize)
        },
        onShoeSize = { v -> appScope.launch { settings.setShoeSize(v) } },
        onTopSize = { v -> appScope.launch { settings.setTopSize(v) } },
        onBottomSize = { v -> appScope.launch { settings.setBottomSize(v) } },
        finance = finance,
        financePendingSince = { since -> store.expenses.all().filter { it.createdAt.isAfter(since) && finance.known(it.id) } },
        saveNoteTo = { title, content ->
            runCatching {
                store.notes.create(ai.nova.core.model.NoteKind.NOTE, title.take(120), content, listOf("поиск"))
                true
            }.getOrDefault(false)
        },
        // Музыкальное приложение — одна настройка на всё приложение: и голос, и экран «Действия».
        musicAppSetting = { ai.nova.core.skills.MusicApp.entries.firstOrNull { it.name == settings.settings.value.musicApp } },
        onMusicApp = { app -> appScope.launch { settings.setMusicApp(app.name) } },
        http = http,
        selectedMarketplaces = { shoppingMarketplaces() },
        saveToShoppingList = { product ->
            runCatching {
                store.shopping.addProduct(ai.nova.core.model.ShoppingItem.DEFAULT_LIST, product) != null
            }.getOrDefault(false)
        },
        screenAiConsent = { settings.settings.value.screenAiConsent },
        cloudAiConfigured = { cloudActive() || (settings.settings.value.useAI && aiConfigs().any { it.isComplete }) },
        productWatches = store.productWatches,
    )
    /** Площадки для покупок: выбранные в настройках, иначе обе. */
    fun shoppingMarketplaces(): Set<ai.nova.core.shopping.Marketplace> {
        val ids = settings.settings.value.shoppingMarketplaces.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        if (ids.isEmpty()) return ai.nova.core.shopping.Marketplace.entries.toSet()
        return ai.nova.core.shopping.Marketplace.entries.filter { it.id in ids }.toSet()
    }
    val skills: ai.nova.core.skills.Skills by lazy {
        // Память покупок — общая память Нова (категория «покупки»), а не отдельное хранилище.
        val memory = if (settings.settings.value.shoppingMemory) store.memories else null
        ai.nova.core.skills.Skills(skillHost, http, time, memory)
    }
    /** Каталог моделей Hugging Face: свежие Qwen без обновления приложения. */
    val modelCatalog = ai.nova.app.llm.ModelCatalog()
    /** Офлайн-модель для разговора (~1 ГБ, скачивается по кнопке). */
    val offlineLlm: ai.nova.app.llm.OfflineLlm by lazy {
        ai.nova.app.llm.OfflineLlm(context, appScope, modelCatalog) {
            val s = settings.settings.value
            ai.nova.core.ai.LocalChat.systemPrompt(
                s.assistantName,
                s.userName.takeIf { n -> n.isNotBlank() },
                ai.nova.core.assistant.Persona.of(s.persona).personality.localPromptFor(s.assistantGenderValue),
                userGender = ai.nova.core.nlp.Gender.ofWire(s.gender),
                assistantGender = s.assistantGender,
            )
        }
    }
    private val keyguard = context.getSystemService(android.app.KeyguardManager::class.java)

    /** Телефон заблокирован (экран блокировки показан). */
    fun isLocked(): Boolean = keyguard?.isKeyguardLocked == true

    /** Правила для заблокированного экрана; если пользователь запретил Нова на блокировке — всё закрыто. */
    /** Включён «Вход по отпечатку», а приложение ещё не разблокировано — чужой с открытым телефоном не должен видеть записи. */
    fun appLocked(): Boolean {
        val s = settings.settings.value
        return s.appLock && !appLock.unlocked.value && appLock.deviceSecure()
    }

    fun lockPolicy(): ai.nova.core.assistant.LockPolicy? {
        // Телефон разблокирован, но Нова под паролем: записывать и управлять телефоном можно, смотреть и менять записи — нет.
        if (!isLocked() && appLocked()) return ai.nova.core.assistant.LockPolicy(create = true, basicDevice = true, calls = true, view = false, edit = false, apps = true)
        if (!isLocked()) return null
        val s = settings.settings.value
        return if (s.lockScreenEnabled) s.lockPolicy
        else ai.nova.core.assistant.LockPolicy(create = false, basicDevice = false, calls = false, view = false, edit = false, apps = false)
    }

    val executor: ai.nova.core.assistant.ActionExecutor by lazy {
        ActionExecutor(
            store.notes, expenses, store.tasks, store.reminders, store.memories, search, resolver, reminderScheduler, time, device,
            lockPolicy = { lockPolicy() }, shopping = store.shopping, routines = store.routines, secrets = store.secrets,
            userFacts = {
                // Профиль (имя, город, день рождения) и сохранённые места; на блокировке их не показываем.
                val st = assistantSettings()
                if (st.locked) emptyList() else listOfNotNull(
                    *profile(st).facts().toTypedArray(),
                    runCatching { geo.places().joinToString(", ") { p -> p.name } }.getOrNull()
                        ?.takeIf { it.isNotBlank() }?.let { "Места: $it" },
                )
            },
            agendaExtras = { date -> skills.agendaExtras(date, assistantSettings()) },
            contactBirthdays = { if (assistantSettings().locked) emptyList() else skillHost.contactBirthdays() },
            onPersistentReminder = { id, minutes -> nags.mark(id, minutes) },
            onCriticalReminder = { nags.mark(it); nags.markCritical(it) },
            onReminderCancelled = { nags.clear(it); nags.clearCritical(it) },
            videoPlatform = { ai.nova.core.assistant.VideoPlatform.fromId(settings.settings.value.videoPlatform) },
            onVideoPlatform = { platform -> appScope.launch { settings.setVideoPlatform(platform.id) } },
            onPlanCreated = { plan -> engine.notePlan(plan) },
        )
    }

    val engine: AssistantEngine get() = engineLazy.value
    private val engineLazy = lazy { AssistantEngine(
        notes = store.notes, tasks = store.tasks, reminders = store.reminders, memories = store.memories,
        conversations = store.conversations, search = search, executor = executor, time = time,
        settings = { assistantSettings() },
        aiProvider = { aiProvider() },
        translationAiProvider = { translationAiProvider() },
        routines = { store.routines.all() }, shoppingItems = { store.shopping.all() },
        skills = skills,
        onNotUnderstood = { ai.nova.app.diagnostics.Diagnostics.rememberUnknown(context, it) },
        onExecuted = { actions, reply -> journal.log(actions, reply) },
        localChat = offlineLlm,
        research = research,
        web = webResearch,
        habits = health,
        onHealthRefresh = { runCatching { refreshHealth() } },
        daySpend = ::daySpend,
        onPersona = { p -> appScope.launch { settings.setPersona(p.wire) } },
        // «Нова, выключись»: гасим ползунок «Слышать Нову без нажатия» и отпускаем микрофон.
        // Дальше Нова отвечает только на нажатие сферы — состояние переживает перезапуск.
        onWakeWordOff = {
            ai.nova.app.voice.WakeWordService.stop(context)
            appScope.launch { settings.setWakeWord(false) }
        },
        expensesBetween = { a, b -> store.expenses.between(a, b) },
        agent = agentCore,
        cooking = store.cooking,
        // «Отправь всё на компьютер», «синхронизируйся»: обмен с привязанными устройствами
        // запускается сразу и никогда не уходит модели — иначе фраза получала «мало памяти».
        syncDevices = {
            if (auth.userId == null) {
                ai.nova.core.assistant.SyncCommands.Result.NoAccount
            } else {
                try {
                    deviceSync.sync().let { report ->
                        ai.nova.core.assistant.SyncCommands.Result.Done(report).also {
                            // Напоминания и календарь могли измениться на компьютере.
                            if (report.ok && report.pulled > 0) appScope.launch { rescheduleReminders() }
                        }
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    ai.nova.core.assistant.SyncCommands.Result.Failed(e.message ?: "нет связи")
                }
            }
        },
    ) }

    /** Ядро агента: реестр навыков, инструменты и постоянный контекст задач. */
    val agentCore: ai.nova.core.agent.AgentCore by lazy { ai.nova.core.agent.AgentCore(store.agent, time) }

    /** Напоминания, которые сработали и ждут «Готово»: для «Моего дня». */
    val pending: ai.nova.app.reminders.PendingStore by lazy { ai.nova.app.reminders.PendingStore(context.applicationContext) }

    /** Шаги с телефона (системный счётчик): только по согласию, только локально. */
    val stepSync: ai.nova.app.health.StepSync by lazy { ai.nova.app.health.StepSync(context.applicationContext, store.habits, time) }
    /** Отправка здоровья на компьютер по домашней сети: без аккаунта, только по кнопке. */
    val healthSend: ai.nova.app.health.HealthSender by lazy { ai.nova.app.health.HealthSender(context.applicationContext, store.habits) }

    /** Связанные часы: кто подключён и отвечает ли (проверка в «Настройках → Здоровье»). */
    val watchLink: ai.nova.app.health.WatchLink by lazy { ai.nova.app.health.WatchLink(context.applicationContext) }

    /** Health Connect: шаги, сон, пульс и вес, которые уже собрали другие приложения и часы. */
    val healthConnect: ai.nova.app.health.HealthConnectSource by lazy {
        ai.nova.app.health.HealthConnectSource(context.applicationContext, store.habits, time)
    }

    /** Вся логика здоровья: источники, журнал, отправка на компьютер и обновление виджета. */
    private val healthController by lazy {
        ai.nova.app.health.HealthController(
            context = context.applicationContext,
            settings = settings,
            store = store,
            time = time,
            stepSync = stepSync,
            watchLink = watchLink,
            healthConnect = healthConnect,
            healthAuto = healthAuto,
        )
    }

    /** Обновить шаги, сон и пульс, если человек разрешил. Молча: не вышло — значит, не вышло. */
    suspend fun refreshHealth() = healthController.refresh()

    /** Положить присланные с часов цифры в журнал здоровья — одним источником «часы». */
    suspend fun storeWatchSample(sample: ai.nova.core.health.WearHealth.Sample) = healthController.storeWatchSample(sample)

    /** Итог последнего чтения Health Connect — показываем в «Здоровье», чтобы пустой экран не выглядел поломкой. */
    val lastHealthReport: ai.nova.app.health.HealthConnectSource.Report get() = healthController.lastReport

    /** Сегодняшние кольца активности: шаги, минуты активности, калории и расстояние. */
    val lastHealthDay: ai.nova.core.health.ActivityRings.Rings get() = healthController.lastDay

    /** Здоровье и привычки: «Мой день» знает, сколько напоминаний сегодня пропущено. */
    val health: ai.nova.core.health.Habits by lazy {
        ai.nova.core.health.Habits(store.habits, time, { missedToday() }, beforeHealthRead = { refreshHealth() })
    }

    init {
        // Настройка «Уведомления Нова» гейтит информационные пуши: траты из банков, сводки, результаты.
        appScope.launch {
            settings.settings.collect { ai.nova.app.reminders.Notifications.infoEnabled = it.notificationsEnabled }
        }
        // Отслеживание товаров проверяется раз в сутки: «следи за часами Samsung не дороже 5000».
        runCatching { ai.nova.app.reminders.ProductWatchScheduler.schedule(context) }
        // Шаги обновляем на старте: настройки к этому моменту прочитаны.
        appScope.launch {
            settings.loaded.first { it }
            refreshHealth()
            // Профиль добираем из памяти один раз: дальше он живёт в настройках и не дублируется.
            adoptProfileFromMemory()
        }
        // И каждый раз, когда приложение снова выходит на экран: счётчик читаем только пока оно живо.
        runCatching {
            androidx.lifecycle.ProcessLifecycleOwner.get().lifecycle.addObserver(
                androidx.lifecycle.LifecycleEventObserver { _, event ->
                    if (event == androidx.lifecycle.Lifecycle.Event.ON_START) appScope.launch { refreshHealth() }
                },
            )
        }
    }

    /** Сколько сегодняшних напоминаний сработало, но так и осталось без «Готово». */
    private suspend fun missedToday(): Int = pending.countToday(time.today(), time.zone())

    /** «Потрачено: …» за день (без доходов) — для итогов дня и вечерней сводки. */
    private suspend fun daySpend(day: java.time.LocalDate): String? =
        store.expenses.between(day, day).filter { it.category != ai.nova.core.nlp.ExpenseCategories.INCOME }.takeIf { it.isNotEmpty() }
            ?.let { list -> "Потрачено: " + list.groupBy { it.currency }.entries.joinToString(", ") { (cur, items) -> ai.nova.core.nlp.Money.format(items.sumOf { it.amountMinor }, cur) } + "." }

    /** Текст вечерней сводки: те же «итоги дня», что и по голосовой команде. */
    suspend fun eveningSummary(): String {
        refreshHealth()
        val zone = time.zone()
        val today = time.today()
        val blocks = settings.current().briefBlocks
        val done = store.tasks.all().count { it.completedAt?.atZone(zone)?.toLocalDate() == today }
        val summary = health.daySummaryText(done, daySpend(today), blocks)
        if (!ai.nova.core.health.BriefBlocks.on(blocks, ai.nova.core.health.BriefBlocks.IDEAS)) return summary
        val ideas = store.notes.all().count {
            it.kind == ai.nova.core.model.NoteKind.IDEA && it.createdAt.atZone(zone).toLocalDate() == today
        }
        val ideasLine = if (ideas > 0) "Идей записано: $ideas." else ""
        return listOf(summary, ideasLine).filter { it.isNotBlank() }.joinToString(" ")
    }

    fun assistantSettings(): AssistantSettings = settings.settings.value.let {
        // «Облачный AI» — главный выключатель: пока он выключен, вопросы решаются на телефоне,
        // даже если облако Нова доступно. Иначе каждая фраза сначала ждала сеть.
        AssistantSettings(
            it.assistantName, it.useAI, it.dialogModeEnabled, locked = isLocked() || appLocked(),
            userName = it.userName.takeIf { n -> n.isNotBlank() }, city = it.city.takeIf { c -> c.isNotBlank() },
            birthday = ai.nova.core.personal.Birthday.fromIso(it.birthday),
            gender = ai.nova.core.nlp.Gender.ofWire(it.gender),
            ageYears = it.ageYears.takeIf { a -> a > 0 },
            reviewSections = ai.nova.core.review.ReviewSection.parse(it.reviewSections),
            lockPolicy = lockPolicy(),
            persona = ai.nova.core.assistant.Persona.of(it.persona),
            newsScope = ai.nova.core.skills.NewsScope.of(it.newsScope),
            newsCity = it.newsCity.takeIf { c -> c.isNotBlank() } ?: it.city.takeIf { c -> c.isNotBlank() },
            newsTopics = ai.nova.core.skills.NewsQuery.topicsOf(it.newsTopics),
            webMode = ai.nova.core.web.WebMode.of(it.webMode),
            wakeWord = it.wakeWordEnabled,
            assistantGender = it.assistantGender,
        )
    }

    /** Профиль человека: имя, город, день рождения. Источник правды — настройки, а не память. */
    fun profile(st: AssistantSettings = assistantSettings()): ai.nova.core.personal.UserProfile =
        ai.nova.core.personal.UserProfile(
            name = st.userName.orEmpty(), city = st.city.orEmpty(),
            birthday = st.birthday, ageYears = st.ageYears,
            gender = st.gender,
        )

    /** Сохранить профиль целиком — из окна настроек. */
    fun saveProfile(p: ai.nova.core.personal.UserProfile) {
        appScope.launch {
            settings.setUserName(p.name)
            settings.setCity(p.city)
            p.birthday?.let { settings.setBirthday(it.iso()) } ?: settings.setBirthday("")
            if (p.birthday == null) settings.setAgeYears(p.ageYears ?: 0)
            settings.setGender(p.gender?.wire.orEmpty())
        }
    }

    /**
     * Имя, город и день рождения раньше жили в памяти общими записями: «Меня зовут Аня», «Мне 30 лет».
     * Переносим их в профиль и удаляем ставшие дублем записи — в промпт они больше не попадут дважды.
     */
    fun adoptProfileFromMemory() = appScope.launch {
        val items = runCatching { store.memories.all() }.getOrElse { emptyList() }
        val found = ai.nova.core.personal.ProfilePrefill.fromMemory(items.map { it.id to it.content })
        val merged = profile().fillFrom(found.profile)
        if (merged != profile()) saveProfile(merged)
        found.usedMemoryIds.forEach { id -> runCatching { store.memories.delete(id) } }
    }

    // --- Голос ---
    val voskModels = VoskModelManager(context)
    val voskEngine = VoskEngine(voskModels)
    val systemStt = AndroidSpeechRecognizerProvider(context)
    val offlineStt = VoskSpeechProvider(voskEngine, voskModels)
    /** Темп речи под характер: заботливая медленнее, деловая и шутливая быстрее. */
    private fun personaPace(): Float =
        ai.nova.core.assistant.Persona.of(settings.settings.value.persona).pace

    /** Синтезатор речи подключается только когда понадобится (не при запуске из будильника/синхронизации). */
    private val ttsLazy = lazy { AndroidTtsProvider(
            context,
            rate = { (settings.settings.value.speechRate * personaPace()).coerceIn(0.5f, 2f) },
            pitch = { settings.settings.value.speechPitch },
            voiceName = { settings.settings.value.voiceName },
            engineName = { settings.settings.value.ttsEngine },
            autoEngine = { settings.settings.value.ttsAutoEngine },
            saveAutoEngine = { settings.setTtsAutoEngine(it) },
        ) }
    val tts: AndroidTtsProvider get() = ttsLazy.value
    /** Встроенный «Голос Нова»: скачиваемые русские голоса и офлайн-синтез. */
    val novaVoiceModels = ai.nova.app.voice.NovaVoiceModels(context)
    val novaVoice = ai.nova.app.voice.NovaVoice(
        novaVoiceModels,
        // Род ассистента решает, каким голосом он говорит: мужское имя — мужской голос и наоборот.
        voiceId = {
            val s = settings.settings.value
            novaVoiceModels.effectiveFor(s.novaVoice, s.assistantGenderValue)
        },
        rate = { (settings.settings.value.speechRate * personaPace()).coerceIn(0.5f, 2f) },
        pitch = { settings.settings.value.speechPitch },
        volume = { settings.settings.value.speechVolume },
        customStress = { customStress },
        gender = { settings.settings.value.assistantGenderValue },
    )

    /** Свои ударения разбираются один раз на изменение настройки, а не на каждую фразу. */
    private var customStressRaw: String? = null
    private var customStressParsed: Map<String, String> = emptyMap()
    private val customStress: Map<String, String>
        get() {
            val raw = settings.settings.value.speechStress
            if (raw != customStressRaw) { customStressParsed = ai.nova.core.voice.Stress.parseCustom(raw); customStressRaw = raw }
            return customStressParsed
        }
    /** Кто озвучивает ответы: встроенный голос или проверенный синтезатор телефона. */
    init {
        // Если приложение закрыли во время приглушения музыки, возвращаем громкость на место.
        appScope.launch(kotlinx.coroutines.Dispatchers.IO) { ai.nova.app.media.MusicDucker.restoreStale(context) }
        // И если тишину на время слушания не успели вернуть — тоже.
        appScope.launch(kotlinx.coroutines.Dispatchers.IO) { ai.nova.app.voice.ListeningBeepSilencer.restoreStale(context) }
        // Словари прошлых версий переезжают в пакеты уже скачанных голосов: без этого голос после
        // обновления считался бы нескачанным и качал 65 МБ заново.
        appScope.launch(kotlinx.coroutines.Dispatchers.IO) { runCatching { novaVoiceModels.migrateDicts() } }
        // Синхронизация с аккаунтом может вернуть убранный голос (denis, irina…) — сразу переводим
        // выбор на голос из текущего каталога под род имени, чтобы он не остался без голоса.
        appScope.launch {
            runCatching {
                settings.loaded.first { it }
                settings.migrateAssistantPreset()
            }
            settings.settings.collect { st ->
                if (novaVoiceModels.isRetired(st.novaVoice)) {
                    runCatching { settings.setNovaVoice(novaVoiceModels.defaultFor(st.assistantGenderValue).id) }
                }
            }
        }
    }

    val speech = ai.nova.app.voice.SpeechOutput(
        system = { tts }, systemCreated = { ttsLazy.isInitialized() }, nova = novaVoice,
        mode = {
            when (settings.settings.value.voiceMode) {
                "nova" -> ai.nova.app.voice.SpeechOutput.Mode.NOVA
                "system" -> ai.nova.app.voice.SpeechOutput.Mode.SYSTEM
                else -> ai.nova.app.voice.SpeechOutput.Mode.AUTO
            }
        },
        // Пока Нова говорит, музыка тише: иначе её слова тонут в песне.
        duck = { on ->
            if (on) ai.nova.app.media.MusicDucker.request(context, "speech")
            else ai.nova.app.media.MusicDucker.release(context, "speech")
        },
    )
    val voice: VoiceController by lazy {
        VoiceController(
            engine, settings.settings, systemStt, offlineStt, speech, appScope,
            dictationKeepAlive = object : ai.nova.app.voice.DictationKeepAlive {
                override fun start() = ai.nova.app.voice.DictationService.start(context)
                override fun stop() = ai.nova.app.voice.DictationService.stop(context)
            },
        ).also { v ->
            // Пока микрофон слушает, музыка приглушается: голос ловится без крика.
            appScope.launch {
                // Голос и модель прогреваются заранее: к концу фразы человека они уже в памяти.
                if (settings.settings.value.ttsEnabled) runCatching { speech.warmUp() }
                var wasListening = false
                v.state.collect { st ->
                    val listening = st is ai.nova.app.voice.VoiceState.Listening
                    if (listening) {
                        ai.nova.app.media.MusicDucker.request(context, "listen")
                        if (!wasListening) {
                            // Пока человек говорит, модель читается с флеша и разбирает характер.
                            offlineLlm.warmUp(forcePrefill = true)
                            if (settings.settings.value.ttsEnabled) appScope.launch { runCatching { speech.warmUp() } }
                        }
                    } else {
                        ai.nova.app.media.MusicDucker.release(context, "listen")
                    }
                    wasListening = listening
                    // Волна в виджете «дышит», пока Нова слушает, — как орб на главном экране.
                    ai.nova.app.widget.WidgetRender.wave(context, appScope, listening)
                }
            }
            val stopWords = ai.nova.app.voice.StopWordWatcher(context, voskEngine, voskModels)
            v.stopWatcher = { bargeIn, name -> stopWords.awaitInterruption(bargeIn, name) }
            v.understands = { engine.understandsLocally(it) }
            v.onStop = { offlineLlm.stop() }
            v.onVoiceReply = { reply ->
                // Экран заблокирован или приложение свёрнуто — результат придёт уведомлением.
                if (reply.text.isNotBlank() && (isLocked() || !launcher.isForeground())) {
                    ai.nova.app.reminders.Notifications.showResult(context, reply.text)
                }
            }
            v.systemDialogAvailable = {
                android.content.Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH).resolveActivity(context.packageManager) != null
            }
        }
    }

    /** Голосовые заметки со звуком: запись, расшифровка Vosk, прослушивание. */
    val voiceMemo: ai.nova.app.voice.VoiceMemoRecorder by lazy {
        ai.nova.app.voice.VoiceMemoRecorder(
            context, appScope, notes = { store.notes }, vosk = voskEngine, models = voskModels,
            // Ждём, пока голосовой разговор закончится (команда выполнена, ответ произнесён).
            busySpeaking = { voice.state.value.let { it !is ai.nova.app.voice.VoiceState.Idle && it !is ai.nova.app.voice.VoiceState.Error } },
        )
    }

    /** Заготовка начала фразы из ярлыка («Запиши расход »): чат подставит её в поле ввода и сбросит. */
    val quickDraft = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)

    /** Хранилище ключей Android временно недоступно: база не тронута, интерфейс предлагает «Повторить». */
    private val _storeProblem = kotlinx.coroutines.flow.MutableStateFlow(false)
    val storeProblem: kotlinx.coroutines.flow.StateFlow<Boolean> = _storeProblem
    private var storeListenersAttached = false

    /** Открывает БД вне главного потока и подписывается на изменения (синхронизация, виджеты). */
    private fun warmStoreAsync() {
        appScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                val s = store
                _storeProblem.value = false
                synchronized(this@AppContainer) {
                    if (storeListenersAttached) return@launch
                    storeListenersAttached = true
                }
                s.changes.addListener { if (auth.state.value is AuthState.SignedIn) syncScheduler.requestSoon() }
                // Строки здоровья, попавшие в заметки старыми сборками, убираем сразу: они не записи человека.
                runCatching { s.purgeForeignRows() }
                // Старые id вида «day-steps-…» сервер не принимал — чиним сразу при запуске.
                runCatching { s.repairHealthIds() }
                // Таблица включена — правки уезжают туда сами, не дожидаясь ручной кнопки.
                s.changes.addListener { if (settings.settings.value.sheetsAutoSync) sheetsScheduler.requestSoon() }
                // Напоминание создали, изменили, отменили или оно сработало — приводим календарь в соответствие.
                s.changes.addListener { table ->
                    if (table == "reminders" && settings.settings.value.calendarMirror) {
                        appScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                            runCatching { calendarMirror.reconcile() }
                        }
                    }
                }
                // Виджеты «Задачи на сегодня» и «Покупки» обновляются сразу после изменений.
                s.changes.addListener { table ->
                    if (table == "tasks" || table == "shopping_items") runCatching { ai.nova.app.widget.ListWidget.refreshAll(context) }
                }
            } catch (e: KeystoreSecretStore.KeystoreUnavailableException) {
                ai.nova.core.util.Logger.w("Store", "Хранилище ключей недоступно — жду повтора", e)
                _storeProblem.value = true
            }
        }
    }

    /** Кнопка «Повторить» на экране о недоступном хранилище. */
    fun retryStore() = warmStoreAsync()

    /** Завершается, когда сессия и настройки загружены (важно для холодного старта из WorkManager/Receiver). */
    private val ready = CompletableDeferred<Unit>()
    suspend fun awaitReady() = ready.await()
    private val _started = kotlinx.coroutines.flow.MutableStateFlow(false)
    /** Сессия восстановлена — можно показывать интерфейс (без мелькания экрана входа). */
    val started: kotlinx.coroutines.flow.StateFlow<Boolean> = _started

    init {
        ai.nova.app.notify.NovaNotificationListener.onNewMessage = { driving.onMessage(it) }
        warmStoreAsync()
        appScope.launch {
            auth.restore()
            // Ключ шифрования с прошлого запуска: без него синхронизация не смогла бы расшифровать строки.
            auth.userId?.let { dataKeys.restore(it) }
            if (settings.current().localOnly && auth.state.value !is AuthState.SignedIn) auth.useLocalOnly()
            ready.complete(Unit)
            _started.value = true
            updates.schedulePeriodic()
            ai.nova.app.reminders.MorningBrief.schedule(context, settings.current().morningBrief)
            ai.nova.app.reminders.EveningBrief.schedule(context, settings.current().eveningBrief)
            ai.nova.app.reminders.WeeklyReview.schedule(context, settings.current().weeklyReview)
            ai.nova.app.reminders.HealthNudge.schedule(context, settings.current().healthNudges)
            ai.nova.app.backup.AutoBackup.schedule(context)
            ai.nova.app.reminders.ReminderWatchdog.schedule(context)
            ai.nova.app.quick.QuickInput.sync(context, settings.current().quickInput)
            if (auth.state.value is AuthState.SignedIn) {
                syncScheduler.schedulePeriodic()
                syncScheduler.requestSoon(1)
            }
            // Realtime-подписка на команды «найди телефон/часы»: сама ждёт входа в аккаунт и переподключается.
            appScope.launch { runCatching { realtimeCommands.run() } }
            if (settings.current().sheetsAutoSync) sheetsScheduler.schedulePeriodic()
        }
        appScope.launch(kotlinx.coroutines.Dispatchers.IO) { rescheduleReminders() }
        // Уборка старых задач агента (старше суток) — состояние готовки и найденное не растёт бесконечно.
        appScope.launch(kotlinx.coroutines.Dispatchers.IO) { runCatching { agentCore.vacuum() } }
        // Экран выключили — разговор забывается: прочитанные сообщения и прочее личное не остаются в контексте.
        runCatching {
            androidx.core.content.ContextCompat.registerReceiver(
                context,
                object : android.content.BroadcastReceiver() {
                    override fun onReceive(c: Context, intent: android.content.Intent) {
                        if (engineLazy.isInitialized()) appScope.launch { engine.forgetConversation() }
                    }
                },
                android.content.IntentFilter(android.content.Intent.ACTION_SCREEN_OFF),
                androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED,
            )
        }
        // Первый запуск: если по-русски говорить нечем, голос Нова скачивается сам — только по Wi‑Fi.
        appScope.launch {
            awaitReady()
            kotlinx.coroutines.delay(4_000)
            val s = settings.current()
            val unmetered = context.getSystemService(android.net.ConnectivityManager::class.java)?.let { cm ->
                cm.activeNetwork != null && !cm.isActiveNetworkMetered
            } == true
            val gender = s.assistantGenderValue
            // Голоса прошлых версий, которых нет в каталоге («Соня», «Ася»): файлы удаляем, выбор переводим на подходящий.
            val chosen = if (novaVoiceModels.isRetired(s.novaVoice)) novaVoiceModels.defaultFor(gender).id.also { settings.setNovaVoice(it) } else s.novaVoice
            if (novaVoiceModels.anyReady()) novaVoiceModels.pruneRetired()
            // Голос нужен, если по-русски говорить нечем — или человек уже пользовался голосом Нова, который мы убрали.
            val wantsNova = novaVoiceModels.hasRetiredFiles() || runCatching { speech.needsNovaVoice() }.getOrDefault(false)
            if (s.ttsEnabled && unmetered && !novaVoiceModels.anyReady() && wantsNova) {
                // Голос — по роду имени ассистента, а не «что лежит в настройках по умолчанию».
                val id = novaVoiceModels.forDownload(chosen, gender)
                if (novaVoiceModels.download(id)) {
                    if (id != chosen) settings.setNovaVoice(id)
                    novaVoiceModels.pruneRetired()
                }
            }
        }
    }

    /** [afterBoot] — телефон перезагрузился: будильники и зоны мест сброшены системой. */
    suspend fun rescheduleReminders(afterBoot: Boolean = false) {
        runCatching { timers.rescheduleAll(afterBoot) }
        runCatching { alarms.rescheduleAll() }
        runCatching { geo.registerAll(force = afterBoot) }
        runCatching { ai.nova.app.reminders.SleepMode.reschedule(context) }
        reminderScheduler.rescheduleAll(store.reminders.active())
        // Сюда приходят и после синхронизации с сервером: напоминания могли изменить с другого
        // устройства. Заодно догоняем календарь после перезагрузки и обновления приложения.
        if (settings.current().calendarMirror) runCatching { calendarMirror.reconcile() }
    }

    /** Выход: отправляем несинхронизированное, затем стираем локальные данные этого аккаунта. */
    suspend fun signOut(): Boolean {
        if (store.pendingChanges() > 0) {
            val report = syncEngine.sync()
            if (!report.ok) return false
        }
        store.reminders.active().forEach { reminderScheduler.cancel(it.id) }
        syncScheduler.cancelAll()
        // Свои события в календаре убираем вместе с локальными записями, чтобы не оставлять дубли.
        runCatching { calendarMirror.removeAll() }
        auth.signOut()
        store.wipe()
        engine.context.reset()
        return true
    }

    suspend fun forceSignOutDiscardingLocal() {
        store.reminders.active().forEach { reminderScheduler.cancel(it.id) }
        syncScheduler.cancelAll()
        runCatching { calendarMirror.removeAll() }
        auth.signOut()
        store.wipe()
        engine.context.reset()
    }

    fun onSignedIn() {
        // Ключ с прошлого входа на этом телефоне: синхронизация сможет расшифровать данные сразу.
        auth.userId?.let { dataKeys.restore(it) }
        // Явный вход: устройство снова в списке аккаунта, даже если его отвязывали раньше.
        deviceIdentity()?.let { me -> appScope.launch { runCatching { deviceRegistry.register(me) } } }
        syncScheduler.schedulePeriodic()
        // Сначала возвращаем профиль и общие настройки из аккаунта, потом обычный обмен:
        // локальные значения с прошлой сессии не должны затирать облачные при входе.
        appScope.launch {
            runCatching { syncEngine.restoreProfile() }
                .onFailure { ai.nova.core.util.Logger.w("Sync", "Профиль не восстановлен при входе", it) }
            syncScheduler.requestSoon(0)
        }
    }

    private companion object {
        /**
         * Общий сервер «из коробки» — те же значения, что у Windows-клиента.
         * Publishable-ключ публичен по определению и защищён RLS, поэтому его можно держать в коде:
         * так вход по QR и синхронизация работают даже в сборке без gradle-свойств.
         */
        const val DEFAULT_SUPABASE_URL = "https://fbhutxorvpllghxyzacl.supabase.co"
        const val DEFAULT_SUPABASE_ANON_KEY = "sb_publishable_kWlu1Ji0A4srVL9uh9_F7Q_tTpxqiIS"
        const val KEY_HANDLED_PHONE_COMMANDS = "handled"
        const val KEEP_HANDLED_PHONE_COMMANDS = 100
    }
}
