package ai.nova.app.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import ai.nova.core.ai.AIProviderType
import ai.nova.core.sync.ProfileSync
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.put
import java.security.MessageDigest
import java.time.Instant
import java.time.OffsetDateTime

/** Как распознавать речь. */
enum class SttMode(val id: String, val title: String, val hint: String) {
    AUTO("auto", "Автоматически", "Google, а без него — офлайн на устройстве"),
    SYSTEM("system", "Системное (Google)", "Лучшее качество, обычно нужен интернет"),
    OFFLINE("offline", "Офлайн (Vosk)", "Звук не покидает телефон, качество ниже");

    companion object {
        fun fromId(id: String?) = entries.firstOrNull { it.id == id }
    }
}

/** Вызов Нова кнопками громкости (через спецвозможности). */
enum class KeyTrigger(val id: String, val title: String, val hint: String) {
    NONE("none", "Выключено", "Кнопки громкости работают как обычно"),
    HOLD_VOLUME_UP("hold_up", "Удерживать «Громкость +»", "Полсекунды — и Нова слушает"),
    DOUBLE_VOLUME_DOWN("double_down", "Дважды «Громкость −»", "Два быстрых нажатия"),
    BOTH_VOLUME("both", "Обе кнопки громкости", "Нажать «+» и «−» одновременно");

    companion object {
        fun fromId(id: String?) = entries.firstOrNull { it.id == id } ?: NONE
    }
}

/** Пауза, после которой фраза считается законченной. */
enum class SpeechPause(val id: String, val title: String, val hint: String, val millis: Long) {
    // Это пауза после последнего слова перед «Думаю»: раньше обычная была 2 секунды и
    // ощущалась как зависание. Длинные фразы по-прежнему можно выбрать в настройках.
    SHORT("short", "Короткая", "Мгновенный ответ, для коротких команд", 600),
    NORMAL("normal", "Обычная", "Баланс скорости и пауз в речи", 900),
    LONG("long", "Длинная", "Для длинных фраз и неторопливой речи", 1600);

    companion object {
        fun fromId(id: String?) = entries.firstOrNull { it.id == id } ?: NORMAL
    }
}

/** Цвет Нова: акцент интерфейса и сферы. [glow] — второй цвет сферы (переливы, прослушивание). */
enum class AccentColor(val id: String, val title: String, val light: Long, val dark: Long, val glow: Long) {
    INDIGO("indigo", "Индиго", 0xFF6366F1, 0xFF8B8DFF, 0xFF2DD4BF),
    GREEN("green", "Зелёный", 0xFF16A34A, 0xFF4ADE80, 0xFFA3E635),
    SKY("sky", "Голубой", 0xFF0284C7, 0xFF7DD3FC, 0xFF22D3EE),
    WHITE("white", "Белый", 0xFF52525B, 0xFFF4F4F5, 0xFFBAE6FD),
    PURPLE("purple", "Фиолетовый", 0xFF9333EA, 0xFFC084FC, 0xFFF0ABFC),
    RED("red", "Красный", 0xFFDC2626, 0xFFF87171, 0xFFFB923C),
    PINK("pink", "Розовый", 0xFFDB2777, 0xFFF9A8D4, 0xFFC4B5FD),
    YELLOW("yellow", "Жёлтый", 0xFFCA8A04, 0xFFFDE047, 0xFFFB923C),
    ORANGE("orange", "Оранжевый", 0xFFEA580C, 0xFFFDBA74, 0xFFFACC15),
    TEAL("teal", "Бирюзовый", 0xFF0F766E, 0xFF5EEAD4, 0xFF2DD4BF);

    companion object {
        fun fromId(id: String?) = entries.firstOrNull { it.id == id } ?: TEAL
    }
}

enum class ThemeMode(val id: String, val title: String) {
    SYSTEM("system", "Авто по теме"), LIGHT("light", "Светлая"), DARK("dark", "Тёмная");

    companion object {
        fun fromId(id: String?) = entries.firstOrNull { it.id == id } ?: SYSTEM
    }
}

/**
 * Семь характеров Nova. Цвета — только для превью в выборе темы:
 * полную схему (фоны, поверхности, контраст текста) собирает [ai.nova.app.ui.theme.NovaTheme].
 */
enum class NovaThemeStyle(
    val id: String,
    val title: String,
    val subtitle: String,
    val primary: Long,
    val secondary: Long,
    val background: Long,
    val cloud: Long,
    val dark: Boolean,
) {
    COSMIC(
        "cosmic", "Crimson Nova", "Алый космос, вишнёвое свечение, стекло",
        0xFFE83B5A, 0xFFFF7A59, 0xFF1C0A10, 0xFFFFB3C0, true,
    ),
    DREAMY(
        "dreamy", "Dreamy Nova", "Тёплый персик, лаванда и облака",
        0xFFE08B75, 0xFFC6B9FF, 0xFFFFF9F3, 0xFFFFD9C9, false,
    ),
    MIDNIGHT(
        "midnight", "Midnight AI", "Тёмная аналитика, циан и изумруд",
        0xFF56E0B0, 0xFF54DFFF, 0xFF090B18, 0xFF5B8CFF, true,
    ),
    CLOUD(
        "cloud", "Cloud Nova", "Воздушный минимализм, мята и тёплый акцент",
        0xFF4F8DFF, 0xFF72CFC5, 0xFFF4F7FC, 0xFFFFB86B, false,
    ),
    AURORA(
        "aurora", "Aurora", "Северное сияние: изумруд, бирюза и золото",
        0xFF42D6B0, 0xFF42BFCB, 0xFF101D28, 0xFFF2C14E, true,
    ),
    ORANGE(
        "orange", "Orange Nova", "Тёплый янтарь, солнце и мягкое стекло",
        0xFFF08A24, 0xFFFFC15E, 0xFFFFF8F0, 0xFFE85D3D, false,
    ),
    MONO(
        "mono", "Mono", "Чёрно-белая графика и чистый контраст",
        0xFFF2F2F2, 0xFFA9A9A9, 0xFF0B0B0B, 0xFF6E6E6E, true,
    );

    companion object {
        fun fromId(id: String?) = entries.firstOrNull { it.id == id } ?: COSMIC
    }
}

/**
 * Что делать с тратами, которые Нова видит в уведомлениях банковских приложений.
 */
enum class BankPushMode(val id: String, val title: String, val hint: String) {
    OFF("off", "Выключено", "Уведомления банков Нова не читает"),
    ASK("ask", "Спрашивать", "Показывает трату и ждёт подтверждения — по умолчанию"),
    AUTO("auto", "Записывать сразу", "Траты сами попадают в расходы, без вопросов");

    companion object {
        fun fromId(id: String?) = entries.firstOrNull { it.id == id } ?: ASK
    }
}

/**
 * Откуда берём шаги, сон и пульс.
 *
 * Часы Нова — отдельный источник не «для галочки»: сон считает система часов, а не телефон,
 * поэтому человек сам решает, чьим цифрам верить. Авто — привычный порядок: часы, потом
 * Health Connect, потом счётчик телефона.
 */
enum class HealthSource(val id: String, val title: String, val hint: String) {
    AUTO("auto", "Автоматически", "Часы → Health Connect → счётчик телефона"),
    WATCH("watch", "Часы Нова", "Шаги, пульс и сон берём только с часов; телефон ничего не считает"),
    PHONE("phone", "Телефон", "Health Connect и счётчик телефона; данные часов не используются");

    companion object {
        fun fromId(id: String?) = entries.firstOrNull { it.id == id } ?: AUTO
    }
}

/** Вид виджета «Спросить Нова»: плашка, орб или карточка — выбирается в «Оформлении». */
/**
 * Вид виджета Нова. Вид не настройка, а отдельный виджет на рабочем столе: у каждого свой размер ячейки,
 * поэтому на столе он выглядит так же, как в предпросмотре в «Оформлении».
 */
enum class WidgetStyle(val id: String, val title: String, val hint: String) {
    PILL("pill", "Плашка", "Орб, имя и подсказка в одну строку — 3×1"),
    ORB("orb", "Орб", "Только фирменный круг с волной — 1×1"),
    CARD("card", "Карточка", "Крупная карточка с орбом, подсказкой и кнопкой — 2×2");
}

/** Настройки одного AI-провайдера. API-ключ хранится отдельно, в Keystore. */
data class ProviderSettings(val type: AIProviderType, val enabled: Boolean, val model: String, val endpoint: String) {
    val effectiveModel: String get() = model.ifBlank { type.defaultModel }
}

/** Несекретные настройки. Секреты (API-ключи, токены) — только в KeystoreSecretStore. */
data class AppSettings(
    val assistantName: String = "Нова",
    /** Выбранный пресет рода: female («Нова») или male («Соло»); пусто — по имени, как в старых версиях. */
    val assistantGender: String = "",
    /** Порядок провайдеров = приоритет: при ошибке первого запрос уходит следующему. */
    val aiOrder: List<AIProviderType> = AIProviderType.entries.filter { !it.builtIn },
    val aiEnabled: Set<AIProviderType> = emptySet(),
    val aiModels: Map<AIProviderType, String> = emptyMap(),
    val aiEndpoints: Map<AIProviderType, String> = emptyMap(),
    /** Облачный AI выключен по умолчанию: команды понимаются локально, без интернета. */
    val useAI: Boolean = false,
    /** Отправлять тексты записей провайдеру AI для поиска по смыслу. По умолчанию выключено: личные записи не уходят наружу без вашего согласия. */
    val embeddingsEnabled: Boolean = false,
    /** Синхронизировать историю чата с облаком (при входе в аккаунт). По умолчанию выключено: заметки и задачи синхронизируются, переписка — нет. */
    val syncChat: Boolean = false,
    val ttsEnabled: Boolean = true,
    /** Щелчок, когда Нова начинает слушать. По умолчанию тихо: звук сбивал и разговор, и музыку. */
    val micSound: Boolean = false,
    /** Уведомления Нова: траты из пушей банков, сводки, результаты. Будильники и напоминания звонят всегда. */
    val notificationsEnabled: Boolean = true,
    /** Зачитывать обычные напоминания вслух при срабатывании. */
    val speakReminders: Boolean = false,
    /** Озвучивать напоминания только в наушниках. */
    val speakRemindersHeadphonesOnly: Boolean = false,
    /** Озвучивать напоминания только когда экран заблокирован. */
    val speakRemindersWhenLocked: Boolean = false,
    val speechRate: Float = 1.0f,
    /** Высота голоса (1.0 — как задумал синтезатор). */
    val speechPitch: Float = 1.0f,
    /** Громкость встроенного голоса Нова (1.0 — полная; громкость телефона не меняется). */
    val speechVolume: Float = 1.0f,
    /** Свои ударения для голоса Нова: «Са́нька» или «С+анька», по слову на строку. */
    val speechStress: String = "",
    /** Имя голоса синтезатора; пусто — голос по умолчанию для русского. */
    val voiceName: String = "",
    /** Синтезатор речи (пакет движка); пусто — системный по умолчанию. */
    val ttsEngine: String = "",
    /** Синтезатор с русским, найденный Нова автоматически. */
    val ttsAutoEngine: String = "",
    /** Кто говорит: auto — встроенный «Голос Нова», если скачан, иначе проверенный синтезатор телефона. */
    val voiceMode: String = "auto",
    /** Встроенный голос Нова: alena, katya, vera, maria, natalya, liza, pavel, gleb, igor, maksim, ivan. */
    val novaVoice: String = ai.nova.app.voice.NovaVoiceModels.DEFAULT,
    /** Как зовут пользователя («называй меня …»). */
    val userName: String = "",
    /** Город для погоды, если геолокация недоступна. */
    val city: String = "",
    /** День рождения: `1990-05-05` или `--05-05`, если год не назвали. */
    val birthday: String = "",
    /** Возраст, когда дату рождения не назвали; 0 — не задан. */
    val ageYears: Int = 0,
    /** Пол: `male` или `female`; пусто — не выбран. От него зависит род обращения. */
    val gender: String = "",
    /** Размеры для поиска товаров: обувь, верх и низ одежды. Пусто — Нова спросит один раз. */
    val shoeSize: String = "",
    val topSize: String = "",
    val bottomSize: String = "",
    /** Что включать в «Итоги недели»: money,tasks,mood,water,habits; пусто — всё. */
    val reviewSections: String = "",
    val wakeWordEnabled: Boolean = false,
    val dialogModeEnabled: Boolean = true,
    val sttMode: SttMode = SttMode.AUTO,
    /** Сколько ждать тишины, прежде чем считать фразу законченной. */
    val speechPause: SpeechPause = SpeechPause.NORMAL,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val themeStyle: NovaThemeStyle = NovaThemeStyle.COSMIC,
    val dynamicColor: Boolean = false,
    val accent: AccentColor = AccentColor.TEAL,
    /** Сама скачивать и ставить новые версии. */
    val autoUpdate: Boolean = true,
    /** Получать бета-версии. */
    /** «Облако Нова»: свободный разговор через сервер Нова после входа в аккаунт. */
    val novaCloud: Boolean = true,
    /** Разрешено ли вообще пользоваться Нова на заблокированном экране. */
    val lockScreenEnabled: Boolean = true,
    val lockPolicy: ai.nova.core.assistant.LockPolicy = ai.nova.core.assistant.LockPolicy(),
    /** Явные решения пользователя: пакет → можно ли Нова открывать приложение. */
    val appAccess: Map<String, Boolean> = emptyMap(),
    /** Обычные (не финансовые и не личные) приложения разрешены, пока пользователь не запретит. */
    val autoAllowApps: Boolean = true,
    val keyTrigger: KeyTrigger = KeyTrigger.NONE,
    /** Вход в приложение по отпечатку/лицу/PIN-коду телефона. */
    val appLock: Boolean = false,
    /** Скрывать содержимое в «недавних» и запрещать скриншоты и запись экрана. */
    val secureScreen: Boolean = false,
    /** Разрешено отправлять текст экрана чужих приложений облачному AI («перескажи экран», «переведи экран»). */
    val screenAiConsent: Boolean = false,
    /** Каждое утро — уведомление с планом на день. */
    val morningBrief: Boolean = true,
    /** В 21:00 — итоги дня (по умолчанию выключено). */
    val eveningBrief: Boolean = false,
    /** Какие блоки включать в сводки; выключенный блок не озвучивается. */
    val briefBlocks: Set<String> = ai.nova.core.health.BriefBlocks.ALL,
    /** Где искать видео: youtube, vk, rutube; пусто — спросим один раз при первом поиске. */
    val videoPlatform: String = "",
    /** Перебивать Нову голосом: любая речь останавливает озвучку (слово «стоп» работает всегда). */
    val bargeIn: Boolean = true,
    /** Карты для маршрутов: google, yandex, 2gis; пусто — те, что выбраны в системе для ссылок geo:. */
    val mapsApp: String = "",
    /** Поиск в интернете идёт только через Google; старое значение настройки игнорируется. */
    val searchEngine: String = "",
    /** Где включать музыку: имя MusicApp; пусто — спросим один раз и запомним. */
    val musicApp: String = "",
    /** Маркетплейсы для покупок: "ozon", "wb", "avito" через запятую; пусто — все площадки. */
    val shoppingMarketplaces: String = "",
    /** Новости: регион — world, country или city. */
    val newsScope: String = "world",
    /** Как пользоваться интернетом: auto — сначала свои знания, research — с проверкой, off — без поиска. */
    val webMode: String = "auto",
    /** Город для новостей (если выбран регион «Город»); пусто — город из настроек. */
    val newsCity: String = "",
    /** Рубрики новостей через запятую: main, economy, tech, science, sport, culture, health. */
    val newsTopics: String = "main",
    /** Помнить размеры и любимые бренды для покупок — долгосрочная память Нова, только на телефоне. */
    val shoppingMemory: Boolean = true,
    /** По воскресеньям в 19:00 — итоги недели (по умолчанию выключено). */
    val weeklyReview: Boolean = false,
    /** Шаги и сон брать с телефона (Health Connect или счётчик шагов) — только по согласию и только локально. */
    val healthSync: Boolean = false,
    /** Сама подсказывает по здоровью: «до цели осталось 800 шагов», «спали 5 часов». */
    val healthNudges: Boolean = true,
    /** Передавать здоровье на компьютер: сводка едет по зашифрованной синхронизации, расшифровывается только на своих устройствах. */
    val healthShare: Boolean = true,
    /** Без аккаунта здоровье уходит на компьютер по домашней сети само, как только оба устройства оказались рядом. */
    val healthLan: Boolean = true,
    /** Откуда берём показатели: часы Нова, телефон или автоматически. */
    val healthSource: HealthSource = HealthSource.AUTO,
    /** Характер Нова: caring / business / playful. */
    val persona: String = "caring",
    /** Постоянное уведомление с полем быстрого ввода («кофе 250»). */
    val quickInput: Boolean = false,
    /** Траты из пушей банков: выключено, спрашивать или записывать сразу. */
    val bankPushes: BankPushMode = BankPushMode.ASK,
    val supabaseUrlOverride: String = "",
    /** Google Таблица: ID листа и адрес веб-приложения Apps Script. Код доступа хранится в Keystore. */
    val sheetsId: String = "",
    val sheetsWebAppUrl: String = "",
    /** Отправлять изменения в таблицу сама, без нажатия кнопки. */
    val sheetsAutoSync: Boolean = false,
    /** Когда последний раз синхронизировались с таблицей (миллисекунды). */
    val sheetsLastSyncAt: Long = 0,
    /** Дублировать напоминания в календарь телефона (и через него — в Google Календарь). */
    val calendarMirror: Boolean = false,
    /** Выбранный календарь; пусто — первый календарь Google. */
    val calendarId: String = "",
    val localOnly: Boolean = false,
    /** Когда закончится пауза после неверных паролей (epoch millis); 0 — паузы нет. */
    val loginLockedUntil: Long = 0,
    val onboardingDone: Boolean = false,
    val profileUpdatedAt: Long = 0,
    val profileDirty: Boolean = false,
) {
    /** Род ассистента: выбранный пресет главнее имени, поэтому смена имени не меняет набор голосов. */
    val assistantGenderValue: ai.nova.core.nlp.Gender
        get() = ai.nova.core.nlp.Gender.ofAssistant(assistantName, assistantGender)

    fun provider(type: AIProviderType) = ProviderSettings(type, type in aiEnabled, aiModels[type].orEmpty(), aiEndpoints[type].orEmpty())
    val providers: List<ProviderSettings> get() = aiOrder.map { provider(it) }
    val activeProviders: List<ProviderSettings> get() = providers.filter { it.enabled }
    /** Основной провайдер — первый включённый. */
    val primaryProvider: ProviderSettings? get() = activeProviders.firstOrNull()
}

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "nova_settings")

class SettingsRepository private constructor(
    private val store: DataStore<Preferences>,
    scope: CoroutineScope,
    /** На «Нове превью» профиль не синхронизируем, чтобы тестовая сборка не спорила с установленной release-версией. */
    private val profileSyncEnabled: Boolean = true,
) : ProfileSync {
    constructor(context: Context, scope: CoroutineScope) : this(
        context.applicationContext.dataStore,
        scope,
        profileSyncEnabled = !context.applicationContext.packageName.endsWith(".preview"),
    )

    /** Хранилище можно подменить в тестах: так проверяется настоящий обмен настройками. */
    internal constructor(store: DataStore<Preferences>) : this(store, CoroutineScope(SupervisorJob() + Dispatchers.IO), true)

    private object K {
        val name = stringPreferencesKey("assistant_name")
        val assistantGender = stringPreferencesKey("assistant_gender")
        // Устаревшие ключи одного провайдера — читаются для миграции.
        val legacyProvider = stringPreferencesKey("ai_provider")
        val legacyModel = stringPreferencesKey("ai_model")
        val legacyEndpoint = stringPreferencesKey("ai_endpoint")
        val aiOrder = stringPreferencesKey("ai_order")
        val aiEnabled = stringPreferencesKey("ai_enabled")
        fun model(t: AIProviderType) = stringPreferencesKey("ai_model_${t.id}")
        fun endpoint(t: AIProviderType) = stringPreferencesKey("ai_endpoint_${t.id}")
        val useAI = booleanPreferencesKey("use_ai")
        val embeddings = booleanPreferencesKey("embeddings")
        val syncChat = booleanPreferencesKey("sync_chat")
        val tts = booleanPreferencesKey("tts")
        val micSound = booleanPreferencesKey("mic_sound")
        val notifications = booleanPreferencesKey("notifications")
        val speakReminders = booleanPreferencesKey("speak_reminders")
        val speakRemindersHeadphones = booleanPreferencesKey("speak_reminders_headphones_only")
        val speakRemindersLocked = booleanPreferencesKey("speak_reminders_when_locked")
        val rate = floatPreferencesKey("speech_rate")
        val wake = booleanPreferencesKey("wake_word")
        val dialog = booleanPreferencesKey("dialog_mode")
        val legacyOfflineStt = booleanPreferencesKey("offline_stt")
        val sttMode = stringPreferencesKey("stt_mode")
        val theme = stringPreferencesKey("theme")
        val themeStyle = stringPreferencesKey("theme_style")
        val dynamicColor = booleanPreferencesKey("dynamic_color")
        val accent = stringPreferencesKey("accent")
        val speechPause = stringPreferencesKey("speech_pause")
        val secureScreen = booleanPreferencesKey("secure_screen")
        val screenAiConsent = booleanPreferencesKey("screen_ai_consent")
        val morningBrief = booleanPreferencesKey("morning_brief")
        val eveningBrief = booleanPreferencesKey("evening_brief")
        val briefBlocks = stringPreferencesKey("brief_blocks")
        val videoPlatform = stringPreferencesKey("video_platform")
        val bargeIn = booleanPreferencesKey("barge_in")
        val healthSync = booleanPreferencesKey("health_sync")
        val healthNudges = booleanPreferencesKey("health_nudges")
        val healthShare = booleanPreferencesKey("health_share")
        val healthLan = booleanPreferencesKey("health_lan")
        val healthSource = stringPreferencesKey("health_source")
        val mapsApp = stringPreferencesKey("maps_app")
        val searchEngine = stringPreferencesKey("search_engine")
        val musicApp = stringPreferencesKey("music_app")
        val shoppingMarketplaces = stringPreferencesKey("shopping_marketplaces")
        val newsScope = stringPreferencesKey("news_scope")
        val webMode = stringPreferencesKey("web_mode")
        val newsCity = stringPreferencesKey("news_city")
        val newsTopics = stringPreferencesKey("news_topics")
        val shoppingMemory = booleanPreferencesKey("shopping_memory")
        val weeklyReview = booleanPreferencesKey("weekly_review")
        val persona = stringPreferencesKey("persona")
        val quickInput = booleanPreferencesKey("quick_input")
        val bankPushes = stringPreferencesKey("bank_pushes")
        val pitch = floatPreferencesKey("speech_pitch")
        val volume = floatPreferencesKey("speech_volume")
        val speechStress = stringPreferencesKey("speech_stress")
        val voice = stringPreferencesKey("voice_name")
        val ttsEngine = stringPreferencesKey("tts_engine")
        val ttsAutoEngine = stringPreferencesKey("tts_auto_engine")
        val voiceMode = stringPreferencesKey("voice_mode")
        val novaVoice = stringPreferencesKey("nova_voice")
        val userName = stringPreferencesKey("user_name")
        val city = stringPreferencesKey("city")
        val birthday = stringPreferencesKey("birthday")
        val ageYears = intPreferencesKey("age_years")
        val gender = stringPreferencesKey("gender")
        val shoeSize = stringPreferencesKey("shoe_size")
        val topSize = stringPreferencesKey("top_size")
        val bottomSize = stringPreferencesKey("bottom_size")
        val reviewSections = stringPreferencesKey("review_sections")
        val autoUpdate = booleanPreferencesKey("auto_update")
        val novaCloud = booleanPreferencesKey("nova_cloud")
        val lockEnabled = booleanPreferencesKey("lock_enabled")
        val lockCreate = booleanPreferencesKey("lock_create")
        val lockBasic = booleanPreferencesKey("lock_basic")
        val lockCalls = booleanPreferencesKey("lock_calls")
        val lockView = booleanPreferencesKey("lock_view")
        val lockEdit = booleanPreferencesKey("lock_edit")
        val lockApps = booleanPreferencesKey("lock_apps")
        val appsAllowed = stringPreferencesKey("apps_allowed")
        val appsBlocked = stringPreferencesKey("apps_blocked")
        val autoAllowApps = booleanPreferencesKey("apps_auto_allow")
        val keyTrigger = stringPreferencesKey("key_trigger")
        val appLock = booleanPreferencesKey("app_lock")
        val supabaseUrl = stringPreferencesKey("supabase_url")
        val sheetsId = stringPreferencesKey("sheets_id")
        val sheetsWebAppUrl = stringPreferencesKey("sheets_webapp_url")
        val sheetsAutoSync = booleanPreferencesKey("sheets_auto_sync")
        val sheetsLastSyncAt = longPreferencesKey("sheets_last_sync_at")
        val calendarMirror = booleanPreferencesKey("calendar_mirror")
        val calendarId = stringPreferencesKey("calendar_id")
        val localOnly = booleanPreferencesKey("local_only")
        val loginLockedUntil = longPreferencesKey("login_locked_until")
        val onboarding = booleanPreferencesKey("onboarding_done")
        val profileUpdated = longPreferencesKey("profile_updated_at")
        val profileDirty = booleanPreferencesKey("profile_dirty")
        /** Отпечаток настроек, уже уехавших в облако: по нему замечаем любую изменённую настройку. */
        val settingsHash = stringPreferencesKey("profile_settings_hash")
    }

    private val _loaded = MutableStateFlow(false)
    /** Настройки прочитаны с диска (до этого [settings] содержит значения по умолчанию). */
    val loaded: StateFlow<Boolean> = _loaded.asStateFlow()

    val settings: StateFlow<AppSettings> = store.data.map { it.toSettings() }
        .onEach { _loaded.value = true }
        .stateIn(scope, SharingStarted.Eagerly, AppSettings())

    /** Актуальные настройки прямо из хранилища (не ждёт первой эмиссии StateFlow). */
    suspend fun current(): AppSettings = store.data.first().toSettings()

    // --- Общие настройки: не секреты и не привязанные к конкретному устройству ---
    // Сюда входят выборы, вкусы и заполненные поля, которые человек ожидает увидеть
    // на другом устройстве после входа в аккаунт. Ключи API, сервер, доступы и параметры
    // конкретного экрана (размер окна, микрофон, движок речи) остаются на устройстве.

    private fun AppSettings.syncedSettings(): JsonObject = buildJsonObject {
        put("theme", themeMode.id)
        put("theme_style", themeStyle.id)
        put("dynamic_color", dynamicColor)
        put("accent", accent.id)
        put("persona", persona)
        put("assistant_gender", assistantGender)
        put("tts", ttsEnabled)
        put("mic_sound", micSound)
        put("rate", speechRate)
        put("pitch", speechPitch)
        put("volume", speechVolume)
        put("speech_stress", speechStress)
        put("voice_mode", voiceMode)
        put("nova_voice", novaVoice)
        put("stt_mode", sttMode.id)
        put("speech_pause", speechPause.id)
        put("notifications", notificationsEnabled)
        put("speak_reminders", speakReminders)
        put("speak_reminders_headphones_only", speakRemindersHeadphonesOnly)
        put("speak_reminders_when_locked", speakRemindersWhenLocked)
        put("morning_brief", morningBrief)
        put("evening_brief", eveningBrief)
        put("brief_blocks", JsonArray(ai.nova.core.health.BriefBlocks.ALL.filter { it in briefBlocks }.map { JsonPrimitive(it) }))
        put("weekly_review", weeklyReview)
        put("review_sections", reviewSections)
        put("dialog_mode", dialogModeEnabled)
        put("barge_in", bargeIn)
        put("wake_word", wakeWordEnabled)
        put("auto_update", autoUpdate)
        put("nova_cloud", novaCloud)
        put("screen_ai_consent", screenAiConsent)
        put("sync_chat", syncChat)
        put("embeddings", embeddingsEnabled)
        put("use_ai", useAI)
        put("maps_app", mapsApp)
        put("search_engine", searchEngine)
        put("music_app", musicApp)
        put("video_platform", videoPlatform)
        put("shopping_marketplaces", shoppingMarketplaces)
        put("news_scope", newsScope)
        put("web_mode", webMode)
        put("news_city", newsCity)
        put("news_topics", newsTopics)
        put("shopping_memory", shoppingMemory)
        put("bank_pushes", bankPushes.id)
        put("quick_input", quickInput)
        put("health_nudges", healthNudges)
        put("health_share", healthShare)
        put("health_lan", healthLan)
        put("sheets_id", sheetsId)
        put("sheets_web_app_url", sheetsWebAppUrl)
        put("sheets_auto_sync", sheetsAutoSync)
        put("sheets_on", sheetsAutoSync)
        put("ai_order", JsonArray(aiOrder.map { JsonPrimitive(it.id) }))
        put("ai_enabled_providers", JsonArray(aiEnabled.map { JsonPrimitive(it.id) }))
        put("ai_models", buildJsonObject { aiModels.forEach { (t, v) -> put(t.id, v) } })
        put("ai_endpoints", buildJsonObject { aiEndpoints.forEach { (t, v) -> put(t.id, v) } })
    }

    private fun MutablePreferences.applySyncedSettings(o: JsonObject) {
        val p = this
        o.string("theme")?.let { p[K.theme] = it }
        o.string("theme_style")?.let { p[K.themeStyle] = it }
        o.bool("dynamic_color")?.let { p[K.dynamicColor] = it }
        o.string("accent")?.let { p[K.accent] = it }
        o.string("persona")?.let { p[K.persona] = it }
        o.string("assistant_gender")?.let { v -> ai.nova.core.nlp.Gender.ofWire(v)?.let { g -> p[K.assistantGender] = g.wire } }
        o.bool("tts")?.let { p[K.tts] = it }
        o.bool("mic_sound")?.let { p[K.micSound] = it }
        o.float("rate")?.let { p[K.rate] = it.coerceIn(0.85f, 1.25f) }
        o.float("pitch")?.let { p[K.pitch] = it.coerceIn(0.92f, 1.08f) }
        o.float("volume")?.let { p[K.volume] = it.coerceIn(0.1f, 1f) }
        o.string("speech_stress")?.let { p[K.speechStress] = it.take(4000) }
        o.string("voice_mode")?.let { p[K.voiceMode] = it }
        o.string("nova_voice")?.let { id ->
            // Старый или убранный голос из чужого профиля заменяем подходящим из текущего каталога.
            val gender = ai.nova.core.nlp.Gender.ofAssistant(p[K.name], p[K.assistantGender])
            p[K.novaVoice] = if (ai.nova.app.voice.NovaVoiceModels.VOICES.any { v -> v.id == id }) id
            else ai.nova.app.voice.NovaVoiceModels.defaultIdFor(gender)
        }
        o.string("stt_mode")?.let { p[K.sttMode] = it }
        o.string("speech_pause")?.let { p[K.speechPause] = it }
        o.bool("notifications")?.let { p[K.notifications] = it }
        o.bool("speak_reminders")?.let { p[K.speakReminders] = it }
        o.bool("speak_reminders_headphones_only")?.let { p[K.speakRemindersHeadphones] = it }
        o.bool("speak_reminders_when_locked")?.let { p[K.speakRemindersLocked] = it }
        o.bool("morning_brief")?.let { p[K.morningBrief] = it }
        o.bool("evening_brief")?.let { p[K.eveningBrief] = it }
        o.strings("brief_blocks")?.let { p[K.briefBlocks] = ai.nova.core.health.BriefBlocks.store(it.toSet()) }
        o.bool("weekly_review")?.let { p[K.weeklyReview] = it }
        o.string("review_sections")?.let { p[K.reviewSections] = it.take(120) }
        o.bool("dialog_mode")?.let { p[K.dialog] = it }
        o.bool("barge_in")?.let { p[K.bargeIn] = it }
        o.bool("wake_word")?.let { p[K.wake] = it }
        o.bool("auto_update")?.let { p[K.autoUpdate] = it }
        o.bool("nova_cloud")?.let { p[K.novaCloud] = it }
        o.bool("screen_ai_consent")?.let { p[K.screenAiConsent] = it }
        o.bool("sync_chat")?.let { p[K.syncChat] = it }
        o.bool("embeddings")?.let { p[K.embeddings] = it }
        // use_ai — основной ключ; ai_enabled приходит со старых сборок компьютера.
        (o.bool("use_ai") ?: o.bool("ai_enabled"))?.let { p[K.useAI] = it }
        o.string("maps_app")?.let { p[K.mapsApp] = it }
        o.string("search_engine")?.let { p[K.searchEngine] = it }
        o.string("music_app")?.let { p[K.musicApp] = it }
        o.string("video_platform")?.let { p[K.videoPlatform] = it }
        o.string("shopping_marketplaces")?.let { p[K.shoppingMarketplaces] = it }
        o.string("news_scope")?.let { p[K.newsScope] = it }
        o.string("web_mode")?.let { p[K.webMode] = it }
        o.string("news_city")?.let { p[K.newsCity] = it }
        o.string("news_topics")?.let { p[K.newsTopics] = it }
        o.bool("shopping_memory")?.let { p[K.shoppingMemory] = it }
        o.string("bank_pushes")?.let { p[K.bankPushes] = it }
        o.bool("quick_input")?.let { p[K.quickInput] = it }
        o.bool("health_nudges")?.let { p[K.healthNudges] = it }
        o.bool("health_share")?.let { p[K.healthShare] = it }
        o.bool("health_lan")?.let { p[K.healthLan] = it }
        o.string("sheets_id")?.let { p[K.sheetsId] = it }
        o.string("sheets_web_app_url")?.let { p[K.sheetsWebAppUrl] = it }
        o.bool("sheets_auto_sync")?.let { p[K.sheetsAutoSync] = it }
        o.bool("sheets_on")?.let { p[K.sheetsAutoSync] = it }
        o.ids("ai_order")?.takeIf { it.isNotEmpty() }?.let { p[K.aiOrder] = it.joinToString(",") }
        o.ids("ai_enabled_providers")?.let { p[K.aiEnabled] = it.joinToString(",") }
        o.obj("ai_models")?.let { models ->
            AIProviderType.entries.forEach { t -> models.string(t.id)?.let { p[K.model(t)] = it } }
        }
        o.obj("ai_endpoints")?.let { endpoints ->
            AIProviderType.entries.forEach { t -> endpoints.string(t.id)?.let { p[K.endpoint(t)] = it } }
        }
    }

    private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.bool(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull
    private fun JsonObject.float(key: String): Float? = (this[key] as? JsonPrimitive)?.floatOrNull
    private fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject
    private fun JsonObject.ids(key: String): List<String>? =
        (this[key] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
    private fun JsonObject.strings(key: String): List<String>? = ids(key)

    private fun settingsHash(s: JsonObject): String =
        MessageDigest.getInstance("SHA-256").digest(s.toString().toByteArray()).joinToString("") { "%02x".format(it) }

    private fun settingsHash(s: AppSettings): String = settingsHash(s.syncedSettings())

    private suspend fun savedSettingsHash(): String? = store.data.first()[K.settingsHash]

    private fun Preferences.order(): List<AIProviderType> {
        val saved = this[K.aiOrder]?.split(',')?.mapNotNull { AIProviderType.fromIdOrNull(it) }.orEmpty()
        val legacy = AIProviderType.fromIdOrNull(this[K.legacyProvider])
        val head = saved.ifEmpty { listOfNotNull(legacy) }
        return (head + AIProviderType.entries).distinct().filter { !it.builtIn }
    }

    private fun Preferences.enabled(): Set<AIProviderType> {
        this[K.aiEnabled]?.let { csv -> return csv.split(',').mapNotNull { AIProviderType.fromIdOrNull(it) }.toSet() }
        // Миграция с версии с одним провайдером: он остаётся включённым.
        return setOfNotNull(AIProviderType.fromIdOrNull(this[K.legacyProvider]))
    }

    private fun Preferences.toSettings(): AppSettings {
        val p = this
        val legacy = AIProviderType.fromIdOrNull(p[K.legacyProvider])
        val models = AIProviderType.entries.associateWith { t ->
            p[K.model(t)] ?: (if (t == legacy) p[K.legacyModel] else null).orEmpty()
        }.filterValues { it.isNotBlank() }
        val endpoints = AIProviderType.entries.associateWith { t ->
            p[K.endpoint(t)] ?: (if (t == legacy) p[K.legacyEndpoint] else null).orEmpty()
        }.filterValues { it.isNotBlank() }
        return AppSettings(
            assistantName = p[K.name]?.takeIf { it.isNotBlank() } ?: "Нова",
            assistantGender = p[K.assistantGender].orEmpty(),
            aiOrder = p.order(),
            aiEnabled = p.enabled(),
            aiModels = models,
            aiEndpoints = endpoints,
            useAI = p[K.useAI] ?: false,
            embeddingsEnabled = p[K.embeddings] ?: false,
            syncChat = p[K.syncChat] ?: false,
            ttsEnabled = p[K.tts] ?: true,
            micSound = p[K.micSound] ?: false,
            notificationsEnabled = p[K.notifications] ?: true,
            speakReminders = p[K.speakReminders] ?: false,
            speakRemindersHeadphonesOnly = p[K.speakRemindersHeadphones] ?: false,
            speakRemindersWhenLocked = p[K.speakRemindersLocked] ?: false,
            speechRate = (p[K.rate] ?: 1.0f).coerceIn(0.85f, 1.25f),
            speechPitch = (p[K.pitch] ?: 1.0f).coerceIn(0.92f, 1.08f),
            speechVolume = (p[K.volume] ?: 1.0f).coerceIn(0.1f, 1f),
            speechStress = p[K.speechStress] ?: "",
            voiceName = p[K.voice].orEmpty(),
            ttsEngine = p[K.ttsEngine].orEmpty(),
            ttsAutoEngine = p[K.ttsAutoEngine].orEmpty(),
            voiceMode = p[K.voiceMode] ?: "auto",
            novaVoice = p[K.novaVoice] ?: ai.nova.app.voice.NovaVoiceModels.DEFAULT,
            userName = p[K.userName].orEmpty(),
            city = p[K.city].orEmpty(),
            birthday = p[K.birthday].orEmpty(),
            ageYears = p[K.ageYears] ?: 0,
            gender = p[K.gender].orEmpty(),
            shoeSize = p[K.shoeSize].orEmpty(),
            topSize = p[K.topSize].orEmpty(),
            bottomSize = p[K.bottomSize].orEmpty(),
            reviewSections = p[K.reviewSections].orEmpty(),
            wakeWordEnabled = p[K.wake] ?: false,
            dialogModeEnabled = p[K.dialog] ?: true,
            sttMode = SttMode.fromId(p[K.sttMode]) ?: if (p[K.legacyOfflineStt] == true) SttMode.OFFLINE else SttMode.AUTO,
            themeMode = ThemeMode.fromId(p[K.theme]),
            themeStyle = NovaThemeStyle.fromId(p[K.themeStyle]),
            dynamicColor = p[K.dynamicColor] ?: false,
            accent = AccentColor.fromId(p[K.accent]),
            speechPause = SpeechPause.fromId(p[K.speechPause]),
            secureScreen = p[K.secureScreen] ?: false,
            screenAiConsent = p[K.screenAiConsent] ?: false,
            morningBrief = p[K.morningBrief] ?: true,
            eveningBrief = p[K.eveningBrief] ?: false,
            briefBlocks = ai.nova.core.health.BriefBlocks.parse(p[K.briefBlocks]),
            videoPlatform = p[K.videoPlatform].orEmpty(),
            bargeIn = p[K.bargeIn] ?: true,
            healthSync = p[K.healthSync] ?: false,
            healthNudges = p[K.healthNudges] ?: true,
            healthShare = p[K.healthShare] ?: true,
            healthLan = p[K.healthLan] ?: true,
            healthSource = HealthSource.fromId(p[K.healthSource]),
            mapsApp = p[K.mapsApp].orEmpty(),
            searchEngine = p[K.searchEngine].orEmpty(),
            musicApp = p[K.musicApp].orEmpty(),
            shoppingMarketplaces = p[K.shoppingMarketplaces].orEmpty(),
            newsScope = p[K.newsScope] ?: "world",
            webMode = p[K.webMode] ?: "auto",
            newsCity = p[K.newsCity].orEmpty(),
            newsTopics = p[K.newsTopics] ?: "main",
            shoppingMemory = p[K.shoppingMemory] ?: true,
            weeklyReview = p[K.weeklyReview] ?: false,
            persona = p[K.persona] ?: "caring",
            quickInput = p[K.quickInput] ?: false,
            bankPushes = BankPushMode.fromId(p[K.bankPushes]),
            autoUpdate = p[K.autoUpdate] ?: true,
            novaCloud = p[K.novaCloud] ?: true,
            lockScreenEnabled = p[K.lockEnabled] ?: true,
            lockPolicy = ai.nova.core.assistant.LockPolicy(
                create = p[K.lockCreate] ?: true, basicDevice = p[K.lockBasic] ?: true, calls = p[K.lockCalls] ?: true,
                view = p[K.lockView] ?: false, edit = p[K.lockEdit] ?: false, apps = p[K.lockApps] ?: false,
            ),
            appAccess = p[K.appsAllowed].orEmpty().split('|').filter { it.isNotBlank() }.associateWith { true } +
                p[K.appsBlocked].orEmpty().split('|').filter { it.isNotBlank() }.associateWith { false },
            autoAllowApps = p[K.autoAllowApps] ?: true,
            keyTrigger = KeyTrigger.fromId(p[K.keyTrigger]),
            appLock = p[K.appLock] ?: false,
            supabaseUrlOverride = p[K.supabaseUrl].orEmpty(),
            sheetsId = p[K.sheetsId].orEmpty(),
            sheetsWebAppUrl = p[K.sheetsWebAppUrl].orEmpty(),
            sheetsAutoSync = p[K.sheetsAutoSync] ?: false,
            sheetsLastSyncAt = p[K.sheetsLastSyncAt] ?: 0,
            calendarMirror = p[K.calendarMirror] ?: false,
            calendarId = p[K.calendarId].orEmpty(),
            localOnly = p[K.localOnly] ?: false,
            loginLockedUntil = p[K.loginLockedUntil] ?: 0,
            onboardingDone = p[K.onboarding] ?: false,
            profileUpdatedAt = p[K.profileUpdated] ?: 0,
            profileDirty = p[K.profileDirty] ?: false,
        )
    }

    private fun MutablePreferences.touchProfile() {
        this[K.profileUpdated] = System.currentTimeMillis()
        this[K.profileDirty] = true
    }

    private fun MutablePreferences.saveOrder(order: List<AIProviderType>) {
        this[K.aiOrder] = order.joinToString(",") { it.id }
    }

    private fun MutablePreferences.saveEnabled(enabled: Set<AIProviderType>) {
        this[K.aiEnabled] = enabled.joinToString(",") { it.id }
    }

    suspend fun setAssistantName(name: String) {
        store.edit { p ->
            p[K.name] = name.trim().take(40)
            p.touchProfile()
        }
    }

    /** Сохранить выбранный пресет рода («Нова» — женский, «Соло» — мужской). */
    suspend fun setAssistantGender(value: String) {
        val gender = ai.nova.core.nlp.Gender.ofWire(value) ?: return
        store.edit { p ->
            p[K.assistantGender] = gender.wire
            p.touchProfile()
        }
    }

    /** Старые имена и выборы: «Джарвис» стал «Соло», а род пресета сохраняем явно. */
    suspend fun migrateAssistantPreset() {
        store.edit { p ->
            if (p[K.name].equals("Джарвис", ignoreCase = true)) p[K.name] = "Соло"
            if (p[K.assistantGender].isNullOrBlank()) {
                p[K.assistantGender] = ai.nova.core.nlp.Gender.ofAssistant(p[K.name] ?: "Нова").wire
            }
            p.touchProfile()
        }
    }

    suspend fun setProviderEnabled(type: AIProviderType, enabled: Boolean) {
        store.edit { p ->
            val set = p.enabled().toMutableSet()
            if (enabled) set += type else set -= type
            p.saveEnabled(set)
            p.saveOrder(p.order())
            p.touchProfile()
        }
    }

    /** Поднять/опустить провайдера в списке приоритета. */
    suspend fun moveProvider(type: AIProviderType, delta: Int) {
        store.edit { p ->
            val order = p.order().toMutableList()
            val from = order.indexOf(type)
            val to = (from + delta).coerceIn(0, order.lastIndex)
            if (from < 0 || from == to) return@edit
            order.removeAt(from)
            order.add(to, type)
            p.saveOrder(order)
            p.saveEnabled(p.enabled())
            p.touchProfile()
        }
    }

    suspend fun setProviderConfig(type: AIProviderType, model: String, endpoint: String) {
        store.edit { p ->
            p[K.model(type)] = model.trim()
            p[K.endpoint(type)] = endpoint.trim()
            p.saveEnabled(p.enabled())
            p.touchProfile()
        }
    }

    suspend fun setUseAI(v: Boolean) = store.edit { it[K.useAI] = v }
    suspend fun setEmbeddings(v: Boolean) = store.edit { it[K.embeddings] = v }
    suspend fun setSyncChat(v: Boolean) = store.edit { it[K.syncChat] = v }
    suspend fun setTts(v: Boolean) = store.edit { it[K.tts] = v; it.touchProfile() }
    suspend fun setMicSound(v: Boolean) = store.edit { it[K.micSound] = v }
    suspend fun setNotifications(v: Boolean) = store.edit { it[K.notifications] = v }
    suspend fun setSpeakReminders(v: Boolean) = store.edit { it[K.speakReminders] = v }
    suspend fun setSpeakRemindersHeadphonesOnly(v: Boolean) = store.edit { it[K.speakRemindersHeadphones] = v }
    suspend fun setSpeakRemindersWhenLocked(v: Boolean) = store.edit { it[K.speakRemindersLocked] = v }
    suspend fun setSpeechRate(v: Float) = store.edit { it[K.rate] = v.coerceIn(0.85f, 1.25f); it.touchProfile() }
    suspend fun setWakeWord(v: Boolean) = store.edit { it[K.wake] = v }
    suspend fun setDialogMode(v: Boolean) = store.edit { it[K.dialog] = v }
    suspend fun setSttMode(v: SttMode) = store.edit { it[K.sttMode] = v.id }
    suspend fun setTheme(v: ThemeMode) = store.edit { it[K.theme] = v.id }
    suspend fun setThemeStyle(v: NovaThemeStyle) = store.edit { it[K.themeStyle] = v.id }
    suspend fun setDynamicColor(v: Boolean) = store.edit { it[K.dynamicColor] = v }
    /** Свой цвет Нова выключает «цвета обоев» — иначе выбор не был бы виден. */
    suspend fun setAccent(v: AccentColor) = store.edit { it[K.accent] = v.id; it[K.dynamicColor] = false }
    suspend fun setMorningBrief(v: Boolean) = store.edit { it[K.morningBrief] = v }
    suspend fun setEveningBrief(v: Boolean) = store.edit { it[K.eveningBrief] = v }
    suspend fun setBriefBlocks(v: Set<String>) = store.edit { it[K.briefBlocks] = ai.nova.core.health.BriefBlocks.store(v) }
    suspend fun setVideoPlatform(id: String) = store.edit { it[K.videoPlatform] = id }
    suspend fun setBargeIn(v: Boolean) = store.edit { it[K.bargeIn] = v }
    suspend fun setHealthSync(v: Boolean) = store.edit { it[K.healthSync] = v }

    suspend fun setHealthNudges(v: Boolean) = store.edit { it[K.healthNudges] = v }
    suspend fun setHealthShare(v: Boolean) = store.edit { it[K.healthShare] = v }
    suspend fun setHealthLan(v: Boolean) = store.edit { it[K.healthLan] = v }
    suspend fun setHealthSource(v: HealthSource) = store.edit { it[K.healthSource] = v.id }
    suspend fun setMapsApp(id: String) = store.edit { it[K.mapsApp] = id }
    suspend fun setSearchEngine(id: String) = store.edit { it[K.searchEngine] = id }
    suspend fun setMusicApp(id: String) = store.edit { it[K.musicApp] = id }
    suspend fun setShoppingMarketplaces(v: String) = store.edit { it[K.shoppingMarketplaces] = v }
    suspend fun setShoppingMemory(v: Boolean) = store.edit { it[K.shoppingMemory] = v }
    suspend fun setNewsScope(v: String) = store.edit { it[K.newsScope] = v }
    suspend fun setWebMode(v: String) = store.edit { it[K.webMode] = v }
    suspend fun setNewsCity(v: String) = store.edit { it[K.newsCity] = v }
    suspend fun setNewsTopics(v: String) = store.edit { it[K.newsTopics] = v }
    suspend fun setWeeklyReview(v: Boolean) = store.edit { it[K.weeklyReview] = v }
    suspend fun setPersona(v: String) = store.edit { it[K.persona] = v }
    suspend fun setQuickInput(v: Boolean) = store.edit { it[K.quickInput] = v }
    suspend fun setBankPushes(v: BankPushMode) = store.edit { it[K.bankPushes] = v.id }
    suspend fun setSecureScreen(v: Boolean) = store.edit { it[K.secureScreen] = v }
    suspend fun setScreenAiConsent(v: Boolean) = store.edit { it[K.screenAiConsent] = v }
    suspend fun setSpeechPause(v: SpeechPause) = store.edit { it[K.speechPause] = v.id }
    suspend fun setSpeechPitch(v: Float) = store.edit { it[K.pitch] = v.coerceIn(0.92f, 1.08f); it.touchProfile() }
    suspend fun setSpeechVolume(v: Float) = store.edit { it[K.volume] = v.coerceIn(0.1f, 1f); it.touchProfile() }
    suspend fun setSpeechStress(v: String) = store.edit { it[K.speechStress] = v.take(4000) }
    suspend fun setVoiceName(v: String) = store.edit { it[K.voice] = v }
    /** Смена движка сбрасывает голос: имена голосов у движков разные. */
    suspend fun setTtsEngine(v: String) = store.edit { it[K.ttsEngine] = v; it[K.voice] = "" }
    suspend fun setTtsAutoEngine(v: String) = store.edit { it[K.ttsAutoEngine] = v }
    suspend fun setVoiceMode(v: String) = store.edit { it[K.voiceMode] = v; it.touchProfile() }
    suspend fun setNovaVoice(v: String) = store.edit { it[K.novaVoice] = v; it.touchProfile() }
    // Имя и город — часть общего профиля: правка на телефоне доезжает до компьютера.
    suspend fun setUserName(v: String) = store.edit { it[K.userName] = v.trim().take(40); it.touchProfile() }
    suspend fun setCity(v: String) = store.edit { it[K.city] = v.trim().take(60); it.touchProfile() }

    suspend fun setBirthday(iso: String) = store.edit {
        it[K.birthday] = iso.trim().take(10)
        if (iso.isNotBlank()) it[K.ageYears] = 0
        it.touchProfile()
    }

    /** Пол — часть профиля: род обращения одинаковый на всех устройствах. */
    suspend fun setGender(v: String) = store.edit { it[K.gender] = v.trim().take(10); it.touchProfile() }

    // Размеры — тоже часть профиля: они нужны поиску товаров на любом устройстве.
    suspend fun setShoeSize(v: String) = store.edit { it[K.shoeSize] = v.trim().take(8); it.touchProfile() }
    suspend fun setTopSize(v: String) = store.edit { it[K.topSize] = v.trim().take(8); it.touchProfile() }
    suspend fun setBottomSize(v: String) = store.edit { it[K.bottomSize] = v.trim().take(8); it.touchProfile() }

    suspend fun setAgeYears(years: Int) = store.edit {
        it[K.ageYears] = years.coerceIn(0, 120)
        if (years > 0) it[K.birthday] = ""
        it.touchProfile()
    }

    suspend fun setReviewSections(value: String) = store.edit { it[K.reviewSections] = value.take(120) }
    suspend fun setVoiceStyle(pitch: Float, rate: Float) = store.edit {
        it[K.pitch] = pitch.coerceIn(0.92f, 1.08f)
        it[K.rate] = rate.coerceIn(0.85f, 1.25f)
        it.touchProfile()
    }
    suspend fun setAutoUpdate(v: Boolean) = store.edit { it[K.autoUpdate] = v }
    suspend fun setNovaCloud(v: Boolean) = store.edit { it[K.novaCloud] = v }
    suspend fun setLockScreenEnabled(v: Boolean) = store.edit { it[K.lockEnabled] = v }
    suspend fun setLockPolicy(v: ai.nova.core.assistant.LockPolicy) = store.edit {
        it[K.lockCreate] = v.create; it[K.lockBasic] = v.basicDevice; it[K.lockCalls] = v.calls
        it[K.lockView] = v.view; it[K.lockEdit] = v.edit; it[K.lockApps] = v.apps
    }
    suspend fun setAppAccess(pkg: String, allowed: Boolean) = store.edit { p ->
        val allowedSet = p[K.appsAllowed].orEmpty().split('|').filter { it.isNotBlank() }.toMutableSet()
        val blockedSet = p[K.appsBlocked].orEmpty().split('|').filter { it.isNotBlank() }.toMutableSet()
        if (allowed) { allowedSet += pkg; blockedSet -= pkg } else { blockedSet += pkg; allowedSet -= pkg }
        p[K.appsAllowed] = allowedSet.joinToString("|")
        p[K.appsBlocked] = blockedSet.joinToString("|")
    }
    suspend fun setAutoAllowApps(v: Boolean) = store.edit { it[K.autoAllowApps] = v }
    suspend fun setKeyTrigger(v: KeyTrigger) = store.edit { it[K.keyTrigger] = v.id }
    suspend fun setAppLock(v: Boolean) = store.edit { it[K.appLock] = v }
    suspend fun setSupabaseUrl(v: String) = store.edit { it[K.supabaseUrl] = v.trim() }
    suspend fun setSheetsId(v: String) = store.edit { it[K.sheetsId] = v.trim() }
    suspend fun setSheetsWebAppUrl(v: String) = store.edit { it[K.sheetsWebAppUrl] = v.trim() }
    suspend fun setSheetsAutoSync(v: Boolean) = store.edit { it[K.sheetsAutoSync] = v }
    suspend fun setSheetsLastSyncAt(v: Long) = store.edit { it[K.sheetsLastSyncAt] = v }
    suspend fun setCalendarMirror(v: Boolean) = store.edit { it[K.calendarMirror] = v }
    suspend fun setCalendarId(v: String) = store.edit { it[K.calendarId] = v.trim() }
    suspend fun setLocalOnly(v: Boolean) = store.edit { it[K.localOnly] = v }
    /** Пауза входа переживает перезапуск: закрытое приложение не обходит защиту от перебора. */
    suspend fun setLoginLockedUntil(v: Long) = store.edit { it[K.loginLockedUntil] = v }
    suspend fun setOnboardingDone(v: Boolean) = store.edit { it[K.onboarding] = v }

    // --- ProfileSync: общий профиль для всех устройств пользователя (без API-ключей) ---
    // В облаке хранится основной провайдер; остальные настраиваются на каждом устройстве.

    override suspend fun local(): JsonObject? {
        if (!profileSyncEnabled) return null
        val s = current()
        val settings = s.syncedSettings()
        val hash = settingsHash(settings)
        val saved = savedSettingsHash()
        val changed = if (saved == null) hash != settingsHash(AppSettings().syncedSettings()) else hash != saved
        // Настройки меняются без вызова touchProfile (их десятки): если отпечаток другой,
        // поднимаем метку профиля, чтобы сервер принял новые значения, а не счёл их старыми.
        val updatedAt = if (changed) {
            val now = System.currentTimeMillis()
            store.edit { p ->
                p[K.profileUpdated] = now
                p[K.profileDirty] = true
            }
            now
        } else s.profileUpdatedAt
        val primary = s.primaryProvider ?: s.provider(s.aiOrder.first())
        return buildJsonObject {
            put("assistant_name", s.assistantName)
            put("assistant_gender", s.assistantGender)
            // Имя владельца и город едут вместе с профилем: на компьютере эти поля заполнятся сами.
            put("user_name", s.userName)
            put("city", s.city)
            // День рождения и возраст — часть профиля: заполнили на телефоне, появились на компьютере.
            put("birthday", s.birthday)
            put("age_years", s.ageYears)
            put("gender", s.gender)
            put("shoe_size", s.shoeSize)
            put("top_size", s.topSize)
            put("bottom_size", s.bottomSize)
            // Остальные настройки и выборы: тема, голос, карты, музыка, покупки, сводки, AI.
            put("settings", settings)
            put("ai_provider", primary.type.id)
            put("ai_model", primary.model)
            put("ai_endpoint", primary.endpoint)
            put("updated_at", Instant.ofEpochMilli(updatedAt.coerceAtLeast(1)).toString())
        }
    }

    override suspend fun localUpdatedAt(): Instant? =
        if (!profileSyncEnabled) null else current().profileUpdatedAt.takeIf { it > 0 }?.let { Instant.ofEpochMilli(it) }

    override suspend fun isDirty(): Boolean {
        if (!profileSyncEnabled) return false
        val s = current()
        if (s.profileDirty) return true
        val saved = savedSettingsHash() ?: return settingsHash(s) != settingsHash(AppSettings())
        return saved != settingsHash(s)
    }

    override suspend fun applyRemote(profile: JsonObject) {
        if (!profileSyncEnabled) return
        fun s(k: String) = (profile[k] as? JsonPrimitive)?.contentOrNull
        val updated = s("updated_at")?.let { runCatching { OffsetDateTime.parse(it).toInstant().toEpochMilli() }.getOrNull() } ?: System.currentTimeMillis()
        val remoteSettings = profile["settings"] as? JsonObject
        store.edit { p ->
            s("assistant_name")?.takeIf { it.isNotBlank() }?.let {
                p[K.name] = if (it.equals("Джарвис", ignoreCase = true)) "Соло" else it
            }
            s("assistant_gender")?.let { v -> ai.nova.core.nlp.Gender.ofWire(v)?.let { g -> p[K.assistantGender] = g.wire } }
            s("user_name")?.let { p[K.userName] = it }
            s("city")?.let { p[K.city] = it }
            s("birthday")?.let { p[K.birthday] = it }
            s("age_years")?.toIntOrNull()?.let { p[K.ageYears] = it.coerceIn(0, 120) }
            s("gender")?.let { ai.nova.core.nlp.Gender.ofWire(it)?.let { g -> p[K.gender] = g.wire } }
            s("shoe_size")?.let { p[K.shoeSize] = it.take(8) }
            s("top_size")?.let { p[K.topSize] = it.take(8) }
            s("bottom_size")?.let { p[K.bottomSize] = it.take(8) }
            AIProviderType.fromIdOrNull(s("ai_provider"))?.let { type ->
                // Основной провайдер из профиля — первым в списке; остальные включённые остаются запасными.
                p.saveOrder(listOf(type) + p.order().filter { it != type })
                val enabled = p.enabled()
                p.saveEnabled(if (enabled.isEmpty()) enabled else enabled + type)
                p[K.model(type)] = s("ai_model").orEmpty()
                p[K.endpoint(type)] = s("ai_endpoint").orEmpty()
            }
            remoteSettings?.let {
                p.applySyncedSettings(it)
                p[K.settingsHash] = settingsHash(p.toSettings().syncedSettings())
            }
            if (p[K.assistantGender].isNullOrBlank()) {
                p[K.assistantGender] = ai.nova.core.nlp.Gender.ofAssistant(p[K.name]).wire
            }
            val voiceId = p[K.novaVoice]
            if (voiceId != null && ai.nova.app.voice.NovaVoiceModels.VOICES.none { it.id == voiceId }) {
                p[K.novaVoice] = ai.nova.app.voice.NovaVoiceModels.defaultIdFor(
                    ai.nova.core.nlp.Gender.ofAssistant(p[K.name], p[K.assistantGender]),
                )
            }
            p[K.profileUpdated] = updated
            // Старый профиль без общих настроек: после восстановления отправим их из текущего устройства.
            p[K.profileDirty] = remoteSettings == null
        }
    }

    override suspend fun markSynced(updatedAt: Instant) {
        store.edit { p ->
            if ((p[K.profileUpdated] ?: 0) <= updatedAt.toEpochMilli()) {
                p[K.profileDirty] = false
                p[K.settingsHash] = settingsHash(p.toSettings().syncedSettings())
            }
        }
    }
}
