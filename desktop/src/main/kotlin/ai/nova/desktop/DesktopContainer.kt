package ai.nova.desktop

import ai.nova.core.ai.AIConfig
import ai.nova.core.ai.AIException
import ai.nova.core.ai.AIProvider
import ai.nova.core.ai.AIProviderFactory
import ai.nova.core.ai.AIProviderType
import ai.nova.core.ai.AIRequest
import ai.nova.core.ai.ChatMessage
import ai.nova.core.assistant.ActionExecutor
import ai.nova.core.assistant.AssistantEngine
import ai.nova.core.assistant.AssistantReply
import ai.nova.core.assistant.AssistantSettings
import ai.nova.core.assistant.ConversationContext
import ai.nova.core.assistant.InputSource
import ai.nova.core.assistant.NoopReminderScheduler
import ai.nova.core.assistant.Persona
import ai.nova.core.assistant.QuickAdd
import ai.nova.core.assistant.TargetResolver
import ai.nova.core.auth.AuthManager
import ai.nova.core.auth.AuthState
import ai.nova.core.auth.DeviceLinkClient
import ai.nova.core.auth.SupabaseAuthClient
import ai.nova.core.backup.BackupService
import ai.nova.core.data.LocalStore
import ai.nova.core.db.NovaDatabase
import ai.nova.core.health.Habits
import ai.nova.core.remote.PostgrestRemote
import ai.nova.core.remote.RemoteDataSource
import ai.nova.core.search.SearchService
import ai.nova.core.skills.SkillHost
import ai.nova.core.skills.Skills
import ai.nova.core.sync.PhoneCommands
import ai.nova.core.sync.SyncEngine
import ai.nova.core.sync.SyncStatus
import ai.nova.core.util.Logger
import ai.nova.core.util.SystemTimeSource
import ai.nova.desktop.llm.LocalLlm
import ai.nova.desktop.llm.LocalModel
import ai.nova.desktop.llm.LocalModelBook
import ai.nova.desktop.llm.LocalModels
import ai.nova.desktop.voice.VoiceController
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import io.ktor.client.HttpClient
import io.ktor.client.engine.java.Java
import io.ktor.client.plugins.HttpTimeout
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import java.io.File
import java.util.Properties

/**
 * Всё, что нужно клиенту для Windows: база на компьютере, тот же движок Нова, что и на телефоне,
 * облачный AI (ключ зашифрован DPAPI), голос, команды компьютеру и напоминания в трее.
 */
class DesktopContainer(val dataDir: File = defaultDataDir()) {
    init { dataDir.mkdirs() }

    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val time = SystemTimeSource()
    val settings = DesktopSettings(File(dataDir, "settings.properties"))
    val secrets = SecretStore(File(dataDir, "secrets.properties"))

    // WAL: чтение (экраны) не ждёт записи (ответ Нова); busy_timeout — вместо «database is locked» подождать до 5 с.
    private val driver = JdbcSqliteDriver(
        "jdbc:sqlite:" + File(dataDir, "nova.db").absolutePath,
        Properties().apply { put("journal_mode", "WAL"); put("synchronous", "NORMAL"); put("busy_timeout", "5000") },
        NovaDatabase.Schema,
    )
    val store = LocalStore(driver, time, Dispatchers.IO)

    val http = HttpClient(Java) {
        install(HttpTimeout) { requestTimeoutMillis = 60_000; connectTimeoutMillis = 15_000 }
        expectSuccess = false
    }

    /** Факты из открытых источников для ответов на любые вопросы: без ключей и настроек. */
    val research = ai.nova.core.skills.ResearchService(http)

    /** То же интернет-исследование, что и на телефоне: несколько источников и ссылки под ответом. */
    val webResearch = ai.nova.core.web.ResearchManager(http)

    /**
     * Локальная модель на компьютере: llama.cpp и GGUF-файл в папке данных.
     * Сервер поднимается только когда модель включена в настройках.
     */
    val llm = LocalLlm(File(dataDir, "llm"))

    val search = SearchService(store.notes, store.tasks, store.reminders, store.memories, store.embeddings) { null }
    private val resolver = TargetResolver(search, store.notes, store.tasks, store.reminders, store.memories)

    /** Будильников в Windows нет: напоминания проверяет [ReminderTicker], пока Нова запущена (в том числе в трее). */
    val music = MusicPlayer(settings = { settings.state.value }, browse = { url -> DeviceBrowser.open(url) }, openFile = { file -> DeviceBrowser.openFile(file) })
    val device = DesktopDevice(store, time, music, findWatch = { ringWatch() })

    val executor = ActionExecutor(
        store.notes, store.expenses, store.tasks, store.reminders, store.memories, search, resolver, NoopReminderScheduler, time, device,
        shopping = store.shopping, routines = store.routines, secrets = store.secrets,
        userFacts = { profile().facts(time.today()) },
        // Видео: платформу спрашиваем один раз, выбор запоминаем — как на телефоне.
        videoPlatform = { ai.nova.core.assistant.VideoPlatform.fromId(settings.value.videoPlatform) },
        onVideoPlatform = { platform -> settings.update { it.copy(videoPlatform = platform.id) } },
    )

    /** Google Таблица: те же три значения, что на телефоне, — лист «Нова» с записями. */
    val sheets: SheetsSyncDesktop by lazy { SheetsSyncDesktop(store, settings, secrets, http) }

    /** «Найди телефон»: команда уходит телефону через аккаунт; телефон забирает её сразу по Realtime. */
    val phoneCommands: PhoneCommands
        get() = PhoneCommands({ PostgrestRemote(http, supabaseConfig()) { force -> auth.accessToken(force) } }, { time.now() })

    /** «Найди часы»: телефон получит команду и попросит часы подать голос по Wearable-каналу. */
    suspend fun ringWatch(): Boolean = auth.userId != null && phoneCommands.ringWatch(deviceName())

    /** Каталоги площадок: те же прямые запросы к Wildberries и Ozon, что и на телефоне. */
    private val shoppingSearch = ai.nova.core.shopping.ShoppingSearchService(http)

    /** Поиск в интернете: им же Нова отвечает на «найди в интернете» — и ищет товары, когда каталог закрыт. */
    private val webSearch = ai.nova.core.web.WebSearchService(http)

    /** Товары, найденные обычным поиском: площадки закрыли каталог для программ, но не для выдачи. */
    private val shoppingWeb = ai.nova.core.shopping.ShoppingWebFallback { q, limit -> webSearch.search(q, limit) }

    val skillHost = object : SkillHost {
        override fun setUserName(name: String?) = settings.update { it.copy(userName = name.orEmpty()) }
        override fun setCity(city: String?) = settings.update { it.copy(city = city.orEmpty()) }
        override suspend fun ringPhone(): Boolean =
            auth.userId != null && phoneCommands.ring(deviceName())
        override suspend fun saveNote(title: String, content: String): Boolean = runCatching {
            store.notes.create(ai.nova.core.model.NoteKind.NOTE, title.take(120), content, listOf("поиск"))
            true
        }.getOrDefault(false)

        /**
         * Поиск товаров на площадке: каталоги Ozon и Wildberries с компьютера не открываются (у них нет
         * открытого доступа), поэтому страницу поиска открываем в браузере — цены и наличие человек видит
         * на сайте, а Нова не выдумывает их.
         */
        override fun setBirthday(birthday: ai.nova.core.personal.Birthday?) =
            settings.update { it.copy(birthday = birthday?.iso().orEmpty(), ageYears = if (birthday == null) it.ageYears else 0) }

        override fun userSizes(): ai.nova.core.shopping.BodySizes =
            ai.nova.core.shopping.BodySizes.of(settings.value.shoeSize, settings.value.topSize, settings.value.bottomSize)

        override fun setBodySize(kind: ai.nova.core.shopping.BodySizeKind, value: String) = settings.update {
            val v = value.trim().take(8)
            when (kind) {
                ai.nova.core.shopping.BodySizeKind.SHOES -> it.copy(shoeSize = v)
                ai.nova.core.shopping.BodySizeKind.TOP -> it.copy(topSize = v)
                ai.nova.core.shopping.BodySizeKind.BOTTOM -> it.copy(bottomSize = v)
            }
        }

        override fun setAgeYears(years: Int?) =
            settings.update { it.copy(ageYears = years ?: 0, birthday = if (years != null) "" else it.birthday) }

        /**
         * Музыка на компьютере: телефонных приложений здесь нет, поэтому названное приложение
         * открываем его сайтом, а без названия — источником из настроек (папка, Звук, Яндекс Музыка).
         */
        override suspend fun playDeviceMusic(query: String, app: ai.nova.core.skills.MusicApp?): Pair<String, Boolean> =
            if (app != null) music.playIn(app, query) else music.play(query)

        /** «Какая модель используется»: на компьютере источников три — облако, локальная и ключ человека. */
        override fun modelInfo(): String {
            val s = settings.value
            if (cloudActive()) {
                val model = s.aiModel.ifBlank { "auto" }
                return "Сейчас отвечает Облако Нова — облачная модель «$model» на сервере Нова. " +
                    "Локальная модель остаётся запасной, если облако недоступно."
            }
            if (s.localModelOn) {
                val model = LocalModels.byId(s.localModelId, customModels)
                if (llm.modelDownloaded(model)) {
                    return "Сейчас отвечает локальная модель ${model.title} на этом компьютере — без интернета и ключей."
                }
            }
            val cfg = aiConfig(s)
            if (s.aiEnabled && cfg.isComplete) {
                val model = cfg.model
                return "Сейчас отвечает ${cfg.type.title}, модель $model."
            }
            return "Модель сейчас не подключена: включите Облако Нова или локальную модель в настройках AI."
        }

        /**
         * Страницу поиска компьютер сам не открывает: человек просил список товаров, а не новое окно
         * браузера с чужой страницей. Ссылка остаётся нажимаемой в ответе — открывает её он сам.
         */
        override suspend fun openShoppingUrl(url: String): Boolean = false

        override suspend fun webSearch(query: String, limit: Int): List<ai.nova.core.web.WebHit> =
            withContext(Dispatchers.IO) { runCatching { webSearch.search(query, limit) }.getOrDefault(emptyList()) }

        /**
         * Поиск товаров на компьютере: раньше его не было вовсе, и любая просьба о покупке кончалась
         * «каталог не открылся». Теперь каталог спрашивается так же, как на телефоне.
         */
        override suspend fun searchProducts(query: ai.nova.core.shopping.ShoppingQuery): ai.nova.core.shopping.ShoppingSearchResult =
            withContext(Dispatchers.IO) {
                val direct = runCatching { shoppingSearch.search(query) }.getOrElse { e ->
                    ai.nova.core.util.Logger.w("Shopping", "каталог площадок не ответил", e)
                    ai.nova.core.shopping.ShoppingSearchResult(query = query, results = emptyList())
                }
                val wanted = query.marketplaces.ifEmpty { ai.nova.core.shopping.Marketplace.entries.toSet() }
                val directBy = direct.results.associateBy { it.marketplace }
                // Добираем площадки, которые не отдали карточки напрямую: иначе при работающем
                // Wildberries терялись бы Ozon и Авито.
                val need = wanted.filter { directBy[it]?.products.isNullOrEmpty() }
                val fromWeb = if (need.isEmpty()) emptyList() else runCatching {
                    shoppingWeb.search(query.copy(marketplaces = need.toSet()), need.toSet())
                }.getOrElse { e ->
                    ai.nova.core.util.Logger.w("Shopping", "поиск в интернете не удался", e)
                    emptyList()
                }
                val results = wanted.map { marketplace ->
                    val known = directBy[marketplace]
                    val web = fromWeb.firstOrNull { it.marketplace == marketplace }
                    val products = known?.products.orEmpty() + web?.products.orEmpty()
                    ai.nova.core.shopping.MarketplaceResult(
                        marketplace = marketplace,
                        products = products,
                        error = if (products.isEmpty()) known?.error ?: web?.error else null,
                        status = known?.status ?: ai.nova.core.shopping.IntegrationStatus.SEARCH_ONLY,
                    )
                }
                val merged = ai.nova.core.shopping.ShoppingSearchResult(
                    query = query,
                    results = results,
                    products = results.flatMap { it.products },
                )
                if (merged.products.isEmpty()) direct else merged
            }

        // Отслеживание товаров: список проверок — в базе устройства, как и на телефоне.
        override suspend fun productWatches(): List<ai.nova.core.shopping.ProductWatch> = store.productWatches.watches()

        override suspend fun saveProductWatch(watch: ai.nova.core.shopping.ProductWatch): Boolean = runCatching {
            store.productWatches.save(watch)
            true
        }.getOrDefault(false)

        override suspend fun removeProductWatch(id: String): Boolean =
            runCatching { store.productWatches.remove(id) }.getOrDefault(false)

        override suspend fun productWatchHits(watchId: String): List<ai.nova.core.shopping.ProductWatchHit> =
            store.productWatches.hits(watchId)

        override suspend fun saveProductWatchHit(hit: ai.nova.core.shopping.ProductWatchHit): Boolean = runCatching {
            store.productWatches.saveHit(hit)
            true
        }.getOrDefault(false)
    }

    // --- AI -----------------------------------------------------------------------

    fun apiKey(type: AIProviderType): String = secrets.get("ai_key_${type.id}").orEmpty()
    /** true — ключ сохранён. */
    fun setApiKey(type: AIProviderType, key: String): Boolean = secrets.put("ai_key_${type.id}", AIConfig.cleanApiKey(key).ifEmpty { null })

    fun aiConfig(s: DesktopSettings.Values = settings.value): AIConfig {
        val type = AIProviderType.fromId(s.aiProvider).takeIf { !it.builtIn } ?: AIProviderType.OPENAI
        return AIConfig(type, s.aiEndpoint.ifBlank { null }, s.aiModel.ifBlank { null }, apiKey(type), embeddingsEnabled = false)
    }

    @Volatile private var cached: Pair<String, AIProvider>? = null
    @Volatile private var cloudLogged = false

    /**
     * «Облако Нова» доступно: человек вошёл в аккаунт, сервер синхронизации настроен,
     * и облако не выключено в настройках. Работает так же, как на телефоне.
     */
    fun cloudActive(): Boolean =
        settings.value.aiEnabled && settings.value.novaCloud &&
            auth.state.value is AuthState.SignedIn && supabaseConfig().isConfigured

    /**
     * Провайдер по текущим настройкам; null — AI выключен или не настроен.
     *
     * Облако в приоритете, как на телефоне: ответ приходит за пару секунд вместо десятков
     * секунд разбора большого промпта локальной моделью на процессоре. Локальная модель
     * остаётся запасным вариантом, когда человек не вошёл в аккаунт.
     */
    private suspend fun aiProvider(): AIProvider? {
        val s = settings.value
        val cloud = if (cloudActive()) auth.accessToken()?.let { token ->
            AIConfig(
                AIProviderType.NOVA_CLOUD,
                supabaseConfig().url.trimEnd('/') + "/functions/v1/ai-proxy",
                "auto",
                token,
                embeddingsEnabled = false,
            )
        } else null
        if (cloud != null) {
            if (!cloudLogged) {
                cloudLogged = true
                Logger.i("Desktop", "AI: ответы через Облако Нова")
            }
            // При сбое облака цепочка пробует настроенного человеком провайдера, а не молчит.
            val user = aiConfig(s).takeIf { s.aiEnabled && it.isComplete }
            return AIProviderFactory.createChain(http, listOfNotNull(cloud, user))
        }
        // Без аккаунта считает локальная модель: работает без интернета и ключей.
        llm.provider()?.let { return it }
        if (!s.aiEnabled) return null
        val cfg = aiConfig(s)
        if (!cfg.isComplete) return null
        val key = "${cfg.type.id}|${cfg.endpoint}|${cfg.model}|${cfg.apiKey.hashCode()}"
        cached?.takeIf { it.first == key }?.let { return it.second }
        return AIProviderFactory.createChain(http, listOf(cfg)).also { cached = key to it }
    }

    val aiReady: Boolean get() = cloudActive() || llm.ready || localModelCanRun() || (settings.value.aiEnabled && aiConfig().isComplete)

    /**
     * Короткое резюме длинного текста (расшифровка встречи). Отдельный запрос, а не диалог:
     * транскрипт не должен попадать в историю чата и мешать разговору.
     */
    suspend fun summarize(text: String): String? = try {
        val provider = aiProvider() ?: return null
        val r = provider.complete(
            AIRequest(
                system = "Ты помощник, который делает короткие деловые резюме на русском языке.",
                messages = listOf(
                    ChatMessage(
                        ChatMessage.Role.USER,
                        "Сделай резюме встречи: 3–7 пунктов о главном, затем блок «Договорились:» с задачами и сроками, " +
                            "если они звучали. Только текст, без вступлений.\n\n$text",
                    ),
                ),
                jsonMode = false,
                maxTokens = 900,
            ),
        )
        r.text.trim().ifBlank { null }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Logger.w("Desktop", "Резюме встречи не получилось", e)
        null
    }

    /** «Проверить подключение»: короткий запрос к модели. null — всё хорошо, иначе понятная причина. */
    suspend fun testAi(cfg: AIConfig): String? = try {
        val p = AIProviderFactory.create(http, cfg)
        val r = p.complete(AIRequest(system = "Ответь одним словом.", messages = listOf(ChatMessage(ChatMessage.Role.USER, "Скажи: работает")), jsonMode = false, maxTokens = 20))
        if (r.text.isBlank()) "Модель ответила пустым сообщением." else null
    } catch (e: CancellationException) {
        throw e
    } catch (e: AIException) {
        e.message
    } catch (e: Exception) {
        "Не удалось связаться: ${e.message ?: e::class.simpleName}"
    }

    // --- Движок -------------------------------------------------------------------

    /**
     * Локальная модель для движка. Когда работает «Облако Нова», движок не должен отвечать
     * локально первым: иначе большой промпт снова уходит на процессор и ответ ждётся десятки секунд.
     *
     * Модель может быть выгружена по простою (см. [LocalLlm]) — тогда первый запрос поднимет её
     * за пару секунд. Так память не занята, когда ассистентом не пользуются, но возможность
     * ответить офлайн не теряется.
     */
    private val localStartLock = kotlinx.coroutines.sync.Mutex()

    /** Модель выбрана, скачана и её сборка на месте — сервер можно поднять по требованию. */
    private fun localModelCanRun(): Boolean {
        val s = settings.value
        if (!s.localModelOn) return false
        val model = LocalModels.byId(s.localModelId, customModels)
        return llm.modelDownloaded(model) && llm.binaryInstalled()
    }

    private suspend fun ensureLocalStarted() {
        if (llm.ready) return
        localStartLock.withLock {
            if (llm.ready) return@withLock
            val s = settings.value
            if (!s.localModelOn) return@withLock
            val model = LocalModels.byId(s.localModelId, customModels)
            if (llm.modelDownloaded(model) && llm.binaryInstalled()) llm.start(model)
        }
    }

    /**
     * Поднять локальную модель заранее — пока человек говорит или только нажал микрофон.
     * Запуск сервера и чтение файла с диска занимают несколько секунд; без прогрева они целиком
     * попадают в «Думаю», а с ним ответ начинается почти сразу после конца фразы.
     */
    fun warmLocalModel() {
        if (cloudActive() || !localModelCanRun()) return
        val cfg = assistantSettings()
        val gender = ai.nova.core.nlp.Gender.ofAssistant(cfg.assistantName, cfg.assistantGender)
        val system = ai.nova.core.ai.LocalChat.systemPrompt(
            cfg.assistantName, cfg.userName, cfg.persona.personality.localPromptFor(gender), null, cfg.gender,
            assistantGender = cfg.assistantGender,
        )
        scope.launch {
            runCatching {
                if (!llm.ready) ensureLocalStarted()
                // Сервер уже поднят, но после простоя его кэш пуст: короткий прогрев возвращает
                // разбор системного промпта, и первый ответ снова начинается без паузы.
                llm.warmUp(system)
            }
        }
    }

    private val engineLocalChat: ai.nova.core.ai.LocalChat by lazy {
        object : ai.nova.core.ai.LocalChat {
            override val available: Boolean get() = !cloudActive() && (llm.chat.available || localModelCanRun())
            override val canAnswerNow: Boolean get() = !cloudActive() && (llm.chat.canAnswerNow || localModelCanRun())
            override val problem: String? get() = llm.chat.problem

            override suspend fun reply(
                system: String,
                history: List<ai.nova.core.ai.ChatMessage>,
                maxTokens: Int,
                onChunk: ((String) -> Unit)?,
            ): String? {
                if (!llm.chat.available) ensureLocalStarted()
                return llm.chat.reply(system, history, maxTokens, onChunk)
            }

            override suspend fun plan(system: String, phrase: String): String? {
                if (!llm.chat.available) ensureLocalStarted()
                return llm.chat.plan(system, phrase)
            }
        }
    }

    /** Ядро агента: многошаговые задачи и найденные сущности переживают перезапуск. */
    private val agentCore = ai.nova.core.agent.AgentCore(store.agent, time)

    val engine = AssistantEngine(
        notes = store.notes, tasks = store.tasks, reminders = store.reminders, memories = store.memories,
        conversations = store.conversations, search = search, executor = executor, time = time,
        settings = { assistantSettings() },
        aiProvider = { aiProvider() },
        routines = { store.routines.all() }, shoppingItems = { store.shopping.all() },
        skills = Skills(skillHost, http, time),
        habits = Habits(store.habits, time, beforeHealthRead = { syncNow() }),
        onHealthRefresh = { syncNow() },
        onPersona = { p -> settings.update { it.copy(persona = p.wire) } },
        localChat = engineLocalChat,
        research = research,
        web = webResearch,
        expensesBetween = { a, b -> store.expenses.between(a, b) },
        agent = agentCore,
        cooking = store.cooking,
        daySpend = { d ->
            store.expenses.between(d, d).filter { it.category != ai.nova.core.nlp.ExpenseCategories.INCOME }.takeIf { it.isNotEmpty() }
                ?.let { l -> "Потрачено: " + l.groupBy { it.currency }.entries.joinToString(", ") { (c, x) -> ai.nova.core.nlp.Money.format(x.sumOf { it.amountMinor }, c) } + "." }
        },
        // «Отправь всё на компьютер» на самом компьютере — это отправка на телефон и планшет.
        syncDevices = {
            if (auth.userId == null) {
                ai.nova.core.assistant.SyncCommands.Result.NoAccount
            } else {
                try {
                    ai.nova.core.assistant.SyncCommands.Result.Done(deviceSync.sync())
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    ai.nova.core.assistant.SyncCommands.Result.Failed(e.message ?: "нет связи")
                }
            }
        },
        syncTarget = ai.nova.core.assistant.SyncCommands.Target.DEVICES,
    )


    // --- Локальная модель ---------------------------------------------------------

    /** Свои модели, которые человек добавил сам: репозитории Hugging Face и файлы .gguf с диска. */
    val customModels: List<LocalModel> get() = LocalModelBook.decode(settings.value.localModels)

    /** Всё, что можно выбрать: готовые модели и добавленные человеком. */
    val localModels: List<LocalModel> get() = LocalModelBook.catalog(customModels)

    /** Добавить свою модель (повторно ту же не добавляем). Возвращает false, если места уже нет. */
    fun addCustomModel(model: LocalModel): Boolean {
        val current = customModels
        if (current.size >= LocalModelBook.LIMIT) return false
        val next = current.filterNot { it.id == model.id } + model
        settings.update { it.copy(localModels = LocalModelBook.encode(next), localModelId = model.id) }
        return true
    }

    /** Убрать свою модель из списка. Файл на диске остаётся у человека. */
    fun removeCustomModel(model: LocalModel) {
        val next = customModels.filterNot { it.id == model.id }
        val wasSelected = settings.value.localModelId == model.id
        settings.update {
            it.copy(
                localModels = LocalModelBook.encode(next),
                localModelId = if (wasSelected) LocalModels.DEFAULT.id else it.localModelId,
                // Выключенную модель не оставляем включённой: её файла в списке больше нет.
                localModelOn = if (wasSelected) false else it.localModelOn,
            )
        }
        if (wasSelected) llm.stop()
    }

    /**
     * Включить локальную модель: скачать llama.cpp и файл модели (если нужно) и запустить сервер.
     * Прогресс виден в настройках — [LocalLlm.state].
     */
    fun enableLocalModel(model: LocalModel) {
        settings.update { it.copy(aiEnabled = true, localModelId = model.id, localModelOn = true) }
        scope.launch { llm.start(model) }
    }

    /** Скачать модель заранее, не включая её. */
    fun downloadLocalModel(model: LocalModel) {
        settings.update { it.copy(localModelId = model.id) }
        scope.launch { llm.download(model) }
    }

    /** Удалить файл модели с диска. */
    fun deleteLocalModel(model: LocalModel) = llm.delete(model)

    /** Выключить локальную модель и вернуть память системе. */
    fun disableLocalModel() {
        settings.update { it.copy(localModelOn = false) }
        llm.stop()
    }

    /**
     * Профиль человека: имя, город и день рождения. Настройки — источник правды, память — только
     * место, откуда профиль добирается при первом запуске новой версии.
     */
    fun profile(): ai.nova.core.personal.UserProfile = settings.value.let {
        ai.nova.core.personal.UserProfile(
            name = it.userName, city = it.city,
            birthday = ai.nova.core.personal.Birthday.fromIso(it.birthday),
            ageYears = it.ageYears.takeIf { a -> a > 0 },
            gender = ai.nova.core.nlp.Gender.ofWire(it.gender),
        )
    }

    /** Сохранить профиль целиком — из окна настроек. */
    fun saveProfile(p: ai.nova.core.personal.UserProfile) = settings.update {
        it.copy(
            userName = p.name.trim().take(40),
            city = p.city.trim().take(60),
            birthday = p.birthday?.iso().orEmpty(),
            ageYears = p.ageYears?.coerceIn(1, 120) ?: 0,
            gender = p.gender?.wire.orEmpty(),
        )
    }

    /**
     * Имя, город и день рождения раньше лежали в памяти общими записями. Переносим их в профиль
     * и убираем ставшие дублем записи: в промпт они больше не попадают дважды.
     */
    fun adoptProfileFromMemory() = scope.launch {
        val items = runCatching { store.memories.all() }.getOrDefault(emptyList())
        val found = ai.nova.core.personal.ProfilePrefill.fromMemory(items.map { it.id to it.content })
        val current = profile()
        val merged = current.fillFrom(found.profile)
        if (merged != current) saveProfile(merged)
        found.usedMemoryIds.forEach { id -> runCatching { store.memories.delete(id) } }
    }

    fun assistantSettings(): AssistantSettings = settings.value.let {
        AssistantSettings(
            gender = ai.nova.core.nlp.Gender.ofWire(settings.value.gender),
            assistantName = it.assistantName, useAI = aiReady, dialogMode = it.dialogMode, assistantGender = it.assistantGender,
            userName = it.userName.ifBlank { null }, city = it.city.ifBlank { null }, persona = Persona.of(it.persona),
            birthday = ai.nova.core.personal.Birthday.fromIso(it.birthday),
            ageYears = it.ageYears.takeIf { a -> a > 0 },
            reviewSections = ai.nova.core.review.ReviewSection.parse(it.reviewSections),
            webMode = ai.nova.core.web.WebMode.of(it.webMode),
        )
    }

    private val _busy = MutableStateFlow(false)
    /** Нова думает над ответом — для индикатора в чате. */
    val busy: StateFlow<Boolean> = _busy

    /** Последний ответ: подпись «AI» / «на компьютере» и причина, если AI не ответил. */
    private val _lastReply = MutableStateFlow<AssistantReply?>(null)
    val lastReply: StateFlow<AssistantReply?> = _lastReply

    private val _error = MutableStateFlow<String?>(null)
    /** Ответить не получилось — показываем в чате, а не молчим. */
    val error: StateFlow<String?> = _error
    fun dismissError() { _error.value = null }

    /** Отправить фразу Нова (из поля ввода или голосом). */
    suspend fun send(text: String, source: InputSource = InputSource.TEXT): AssistantReply? {
        if (text.isBlank()) return null
        _busy.value = true
        _error.value = null
        return try {
            engine.handle(text, source).also { _lastReply.value = it }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Logger.e("Desktop", "Ошибка обработки", e)
            _error.value = "Не получилось ответить: ${e.message ?: e::class.simpleName}. Подробности — в журнале (Настройки → О программе)."
            null
        } finally {
            _busy.value = false
        }
    }

    /** Очистить историю чата на этом компьютере (записи, задачи и траты остаются). */
    suspend fun clearChat() {
        store.conversations.clear()
        _lastReply.value = null
    }

    /**
     * Быстрое добавление с вкладок: фраза → одно действие → запись. Чат не трогается.
     * Возвращает (успех, текст для пользователя).
     */
    suspend fun quickAdd(kind: QuickAdd.Kind, text: String): Pair<Boolean, String> = try {
        when (val plan = QuickAdd.plan(kind, text, time.now(), time.zone())) {
            is QuickAdd.Result.Hint -> false to plan.text
            is QuickAdd.Result.Ok -> {
                val result = executor.execute(listOf(plan.action), ConversationContext(time))
                val message = result.outcomes.joinToString(" ") { it.text }.ifBlank { "Готово." }
                !result.hasErrors to message
            }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Logger.e("Desktop", "Быстрое добавление не удалось", e)
        false to "Не получилось сохранить: ${e.message ?: e::class.simpleName}"
    }

    val voice = VoiceController(this)

    /** Диктовка в чужое окно: сказал — текст появился в письме или документе. */
    val dictation = Dictation(this)

    /** Заметки встречи: слушает разговор и сохраняет расшифровку с резюме. */
    val meeting = MeetingNotes(this)

    /** Сработавшие напоминания на экране (окно поверх всех программ). */
    val alerts = ReminderAlerts(this)

    /** Резервная копия — тот же формат, что на телефоне: копию с телефона можно восстановить здесь и наоборот. */
    val backup = BackupService(store, DesktopBackupExtras(settings), AppVersion.current)

    val updates = UpdateChecker(http)

    // --- Аккаунт и синхронизация ------------------------------------------------
    // Адрес и ключ сервера вшиты в сборку: пользователю не нужно ничего вводить.
    // Аккаунт нужен только для синхронизации с телефоном — без него всё работает локально.

    /**
     * Сервер синхронизации с учётом «своей базы»: адрес из настроек, ключ — из защищённого хранилища.
     * Пустые значения означают сервер Нова, зашитый в сборку, поэтому QR и синхронизация работают
     * всегда, даже если человек ничего не настраивал.
     */
    fun supabaseConfig(): ai.nova.core.remote.SupabaseConfig {
        val base = DesktopSupabase.config()
        val customUrl = settings.value.supabaseUrl.trim()
        val customKey = secrets.get(SUPABASE_KEY).orEmpty().trim()
        return ai.nova.core.remote.SupabaseConfig(
            customUrl.ifBlank { base.url },
            customKey.ifBlank { base.anonKey },
        )
    }

    /** Адрес базы, с которой сейчас работает приложение (для экрана настроек). */
    fun serverUrl(): String = supabaseConfig().url

    /** Настроена ли своя база вместо сервера Нова. */
    fun hasCustomServer(): Boolean = settings.value.supabaseUrl.isNotBlank() || !secrets.get(SUPABASE_KEY).isNullOrBlank()

    /** Задан ли ключ своей базы (сам ключ наружу не отдаём — только факт). */
    fun hasServerKey(): Boolean = !secrets.get(SUPABASE_KEY).isNullOrBlank()

    /**
     * Сохранить свою базу. Пустые адрес и ключ возвращают сервер Нова.
     * Возвращает текст ошибки или null, если всё применилось. После смены сервера
     * сессия прежней базы больше не действительна — выходим из аккаунта.
     */
    suspend fun applyServer(url: String, key: String): String? {
        val cleanUrl = url.trim().trimEnd('/')
        val cleanKey = key.trim()
        if (cleanUrl.isNotBlank() && !cleanUrl.startsWith("https://")) {
            return "Адрес базы должен начинаться с https://"
        }
        if (cleanUrl.isBlank() && cleanKey.isNotBlank()) {
            return "Укажите адрес базы вместе с ключом"
        }
        // Пустой ключ при заполненном адресе означает «оставить прежний ключ».
        if (cleanUrl.isNotBlank() && cleanKey.isBlank() && !hasServerKey()) {
            return "Укажите ключ базы (anon/publishable)"
        }
        settings.update { it.copy(supabaseUrl = cleanUrl) }
        if (cleanKey.isNotBlank()) secrets.put(SUPABASE_KEY, cleanKey)
        if (cleanUrl.isBlank()) secrets.put(SUPABASE_KEY, null)
        pairing.cancel()
        runCatching { auth.signOut() }
        runCatching { dataKeys.forget() }
        cached = null
        auth.restore()
        return null
    }

    val auth = AuthManager(
        clientProvider = { supabaseConfig().takeIf { it.isConfigured }?.let { SupabaseAuthClient(http, it) } },
        store = DesktopSessionStore(secrets),
        time = time,
    )

    private fun deviceLink(): DeviceLinkClient? = supabaseConfig().takeIf { it.isConfigured }?.let { DeviceLinkClient(http, it) }

    /**
     * Ключ шифрования данных: в базе только шифротекст. На Windows ключ лежит в защищённом
     * хранилище пользователя (DPAPI), поэтому после первого входа пароль не спрашивается.
     */
    val dataKeys = ai.nova.core.crypto.DataKeyStore(
        cache = object : ai.nova.core.crypto.DataKeyStore.KeyCache {
            override fun get(accountId: String): ByteArray? = secrets.get("data_key_$accountId")
                ?.let { runCatching { java.util.Base64.getDecoder().decode(it) }.getOrNull() }

            override fun put(accountId: String, key: ByteArray?) {
                secrets.put("data_key_$accountId", key?.let { java.util.Base64.getEncoder().encodeToString(it) })
            }
        },
        keys = { ai.nova.core.crypto.AccountKeyStore(http, supabaseConfig()) { force -> auth.accessToken(force) } },
    )

    /** Развернуть ключ паролем аккаунта (новый компьютер или после «удалить из облака»). */
    suspend fun unlockEncryption(password: String): Boolean {
        val id = auth.userId ?: return false
        // Сначала убеждаемся, что пароль верный: ключ заворачивается в него, и опечатка
        // сделала бы облачную копию нечитаемой на других устройствах.
        if (!auth.verifyPassword(password)) return false
        val created = runCatching { dataKeys.unlock(id, password) }.getOrNull() ?: return false
        // Ключ появился впервые: старые записи в базе лежат открытым текстом — отправляем их заново.
        if (created) runCatching { store.markAllDirty() }
        // Пароль введён вручную — явный вход: устройство снова в списке аккаунта.
        deviceIdentity()?.let { me -> runCatching { deviceRegistry.register(me) } }
        return true
    }

    // --- Устройства аккаунта ---

    /** Телефон и компьютеры, которые синхронизируются с аккаунтом. */
    val deviceRegistry: ai.nova.core.sync.RemoteDeviceRegistry
        get() = ai.nova.core.sync.RemoteDeviceRegistry(PostgrestRemote(http, supabaseConfig()) { force -> auth.accessToken(force) })

    /** Постоянный id компьютера и понятное имя: так он виден в списке на телефоне. */
    fun deviceIdentity(): ai.nova.core.sync.DeviceIdentity? {
        val account = auth.userId ?: return null
        // id свой у каждого аккаунта: строка прежнего аккаунта новому недоступна (RLS),
        // и регистрация того же id под другим аккаунтом упёрлась бы в 403.
        val key = "${DEVICE_ID}_$account"
        val id = secrets.get(key) ?: java.util.UUID.randomUUID().toString().also { secrets.put(key, it) }
        return ai.nova.core.sync.DeviceIdentity(id, deviceName(), platform())
    }

    private fun deviceName(): String {
        val env = System.getenv("COMPUTERNAME") ?: System.getenv("HOSTNAME")
        val host = env?.takeIf { it.isNotBlank() }
            ?: runCatching { java.net.InetAddress.getLocalHost().hostName }.getOrNull()
        return host?.takeIf { it.isNotBlank() }?.take(60) ?: "Компьютер"
    }

    private fun platform(): String = when {
        System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true) -> "windows"
        System.getProperty("os.name").orEmpty().startsWith("Mac", ignoreCase = true) -> "macos"
        else -> "linux"
    }

    private val deviceSync by lazy {
        ai.nova.core.sync.DeviceSync(
            engine = syncEngine,
            devices = { deviceRegistry },
            identity = { deviceIdentity() },
            onRevoked = {
                pairing.cancel()
                Logger.w("Sync", "Устройство отвязано от аккаунта — выходим и забываем ключ")
                dataKeys.forget()
                auth.signOut()
            },
        )
    }

    /** Устройства для показа: отвязанные в списке не нужны. */
    suspend fun syncedDevices(): List<ai.nova.core.sync.SyncDevice> =
        runCatching { deviceRegistry.list().filter { !it.revoked } }.getOrDefault(emptyList())

    /** Отвязать устройство: при следующем обмене оно выйдет из аккаунта и забудет ключ. */
    suspend fun unlinkDevice(id: String): Boolean = runCatching { deviceRegistry.revoke(id) }.isSuccess

    private val profile = DesktopProfile(settings)

    val syncEngine = SyncEngine(
        local = store,
        remote = object : RemoteDataSource {
            // Сессия может обновиться между вызовами — клиент создаётся на каждый запрос.
            private fun remote() = ai.nova.core.crypto.EncryptedRemote(
                PostgrestRemote(http, supabaseConfig()) { force -> auth.accessToken(force) },
            ) { dataKeys.key() }
            override suspend fun upsert(table: String, rows: List<kotlinx.serialization.json.JsonObject>) = remote().upsert(table, rows)
            override suspend fun fetchChanges(table: String, since: java.time.Instant?, afterId: String?, limit: Int) =
                remote().fetchChanges(table, since, afterId, limit)
            override suspend fun fetchSingle(table: String) = remote().fetchSingle(table)
        },
        profile = profile,
        userId = { auth.userId },
        // Здоровье принимаем, только если человек сам разрешил передачу в настройках.
        // Здоровье едет строками «заметок» под ключом «health»: тумблер в настройках его выключает.
        tableEnabled = { key -> key != "health" || settings.state.value.healthShare },
    )

    /**
     * Приём здоровья с телефона по домашней сети: код показан в разделе «Здоровье».
     *
     * Код один и тот же между запусками: телефон запоминает его и отправляет данные сам, как только
     * оказывается в одной сети с компьютером. Новый код — кнопкой «Новый код» (старый телефон отвяжется).
     */
    val healthReceiver = ai.nova.desktop.health.HealthReceiver(store.habits, scope, code = healthCode())

    private fun healthCode(): String {
        val saved = settings.value.healthCode
        if (saved.length == ai.nova.core.health.HealthTransfer.CODE_LENGTH) return saved
        val fresh = ai.nova.core.health.HealthTransfer.randomCode()
        settings.update { it.copy(healthCode = fresh) }
        return fresh
    }

    /** Новый код приёма: старые телефоны перестанут отправлять данные без нового кода с экрана. */
    fun renewHealthCode(): String {
        val fresh = ai.nova.core.health.HealthTransfer.randomCode()
        settings.update { it.copy(healthCode = fresh) }
        healthReceiver.stop()
        healthReceiver.setCode(fresh)
        if (settings.value.healthShare) healthReceiver.start()
        return fresh
    }

    val syncStatus: StateFlow<SyncStatus> get() = syncEngine.status

    /** Связка с телефоном по QR: код на экране, подтверждение на телефоне. */
    val pairing = DevicePairingController(
        client = { deviceLink() },
        auth = auth,
        scope = scope,
        onKey = { key -> auth.userId?.let { dataKeys.adopt(it, key) } },
        onLinked = {
            // Явная связка: компьютер снова в списке аккаунта, даже если его отвязывали.
            deviceIdentity()?.let { me -> runCatching { deviceRegistry.register(me) } }
            scope.launch {
                runCatching { syncEngine.restoreProfile() }
                syncNow()
            }
        },
    )

    /** Синхронизировать вручную (кнопка в «Аккаунте») или сразу после связки. */
    suspend fun syncNow() {
        if (auth.userId == null) return
        deviceSync.sync().let { report ->
            when {
                report.ok -> Logger.i("Sync", "Обмен с сервером: получено ${report.pulled}, отправлено ${report.pushed}")
                report.offline -> Logger.w("Sync", "Нет связи с сервером: ${report.error}")
                else -> Logger.w("Sync", "Синхронизация не удалась: ${report.error}")
            }
        }
    }

    /** Выход: отправляем несинхронизированное, затем стираем локальные данные этого аккаунта. */
    suspend fun signOut(): Boolean {
        if (store.pendingChanges() > 0) {
            val report = deviceSync.sync()
            if (!report.ok) return false
        }
        forceSignOutDiscardingLocal()
        return true
    }

    /**
     * Выйти, даже если что-то не ушло в облако. Локальная копия стирается: иначе записи
     * прошлого аккаунта при следующем входе уехали бы в чужой аккаунт и получили бы 403 от RLS.
     */
    suspend fun forceSignOutDiscardingLocal() {
        pairing.cancel()
        auth.signOut()
        runCatching { store.wipe() }
            .onFailure { Logger.w("Sync", "Не удалось очистить локальные данные после выхода", it) }
        runCatching { clearChat() }
    }

    init {
        // Строки здоровья, осевшие в заметках от старых сборок, убираем при запуске — до первой синхронизации.
        scope.launch { runCatching { store.purgeForeignRows() } }
        // Старые id вида «day-steps-…» сервер не принимал — чиним сразу при запуске.
        scope.launch { runCatching { store.repairHealthIds() } }
        // Профиль добираем из памяти один раз: дальше он живёт в настройках.
        adoptProfileFromMemory()
        // Старые голоса (denis, anton…) больше не в каталоге — переводим выбор на новый голос и чистим файлы.
        runCatching {
            val initial = settings.value
            val name = if (initial.assistantName.equals("Джарвис", ignoreCase = true)) "Соло" else initial.assistantName
            val gender = if (initial.assistantGender.isNotBlank()) initial.assistantGenderValue
            else ai.nova.core.nlp.Gender.ofAssistant(name)
            val allowed = voice.nova.forGender(gender)
            val chosen = if (allowed.any { it.id == initial.novaVoice }) initial.novaVoice
            else voice.nova.defaultFor(gender).id
            if (name != initial.assistantName || gender.wire != initial.assistantGender || chosen != initial.novaVoice) {
                settings.update { it.copy(assistantName = name, assistantGender = gender.wire, novaVoice = chosen) }
            }
            voice.nova.pruneRetired()
        }

        // Модель была включена в прошлый раз. Если основным провайдером выбрано «Облако Нова»,
        // не держим локальную модель в памяти «на всякий случай»: она поднимется сама, если
        // облако окажется недоступно (см. engineLocalChat). Иначе большая модель (8B — это
        // несколько гигабайт) занимала бы ОЗУ и процессор, хотя ответы идут из облака.
        val s = settings.value
        val cloudPreferred = s.aiEnabled && s.novaCloud
        if (s.localModelOn && !cloudPreferred) {
            val model = LocalModels.byId(s.localModelId, customModels)
            // Не качаем многогигабайтную модель молча при каждом запуске: если файлов ещё нет,
            // запуск откладываем до явного «Скачать» в настройках. Раньше неудачная загрузка
            // с HuggingFace шла фоном при каждом старте и мешала быстрым ответам.
            if (llm.modelDownloaded(model) && llm.binaryInstalled()) {
                scope.launch { llm.start(model) }
            } else {
                Logger.i("LocalLlm", "Локальная модель ${model.title} не скачана — жду загрузки в настройках")
            }
        } else if (cloudPreferred) {
            Logger.i("LocalLlm", "Основной провайдер — облако: локальную модель держу выгруженной до первого офлайн-запроса")
        }

        // Аккаунт и обмен с телефоном: восстанавливаем сессию и сразу подтягиваем изменения.
        scope.launch {
            auth.restore()
            if (auth.state.value is AuthState.SignedIn) {
                auth.userId?.let { dataKeys.restore(it) }
                runCatching { syncEngine.restoreProfile() }
                syncNow()
            }
        }
        // Google Таблица: раз в полчаса дублируем записи в лист, если пользователь это включил.
        scope.launch {
            while (isActive) {
                val st = settings.value
                if (st.sheetsOn) runCatching { sheets.sync() }
                kotlinx.coroutines.delay(SHEETS_PERIOD_MS)
            }
        }
        // Пока приложение открыто, раз в десять минут забираем изменения с телефона.
        scope.launch {
            while (isActive) {
                kotlinx.coroutines.delay(SYNC_PERIOD_MS)
                if (auth.state.value is AuthState.SignedIn) syncNow()
            }
        }
    }

    /** Выход из программы: остановить голос и фоновые задачи, закрыть сеть и базу. */
    fun close() {
        runCatching { llm.close() }
        runCatching { voice.shutdown() }
        runCatching { settings.flush() }
        scope.cancel()
        runCatching { http.close() }
        runCatching { driver.close() }
    }

    companion object {
        /** Как часто подтягивать изменения с телефона, пока окно открыто. */
        private const val SYNC_PERIOD_MS = 10 * 60 * 1000L
        /** Google Таблица отвечает медленно и лимитирована — синхронизируем реже обмена с телефоном. */
        private const val SHEETS_PERIOD_MS = 30 * 60 * 1000L

        /** Постоянный id этого компьютера в списке устройств аккаунта. */
        private const val DEVICE_ID = "sync_device_id"

        /** Ключ своей базы Supabase в защищённом хранилище (DPAPI). */
        private const val SUPABASE_KEY = "supabase_key"

        /** %APPDATA%\Nova на Windows, ~/.nova на остальных системах. */
        fun defaultDataDir(): File {
            val appData = System.getenv("APPDATA")
            val dir = if (!appData.isNullOrBlank()) File(appData, "Nova") else File(System.getProperty("user.home"), ".nova")
            return dir.apply { mkdirs() }
        }
    }
}
