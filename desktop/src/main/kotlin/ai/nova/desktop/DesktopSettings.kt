package ai.nova.desktop

import ai.nova.core.util.Logger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import java.util.Properties
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Настройки клиента для Windows: обычный файл рядом с базой. API-ключи здесь не хранятся — они в [SecretStore].
 * Файл пишется в фоне и не чаще раза в полсекунды: ввод имени по буквам не дёргает диск из окна.
 */
class DesktopSettings(private val file: File) {
    data class Values(
        val assistantName: String = "Нова",
        /** Выбранный пресет рода: female («Нова») или male («Соло»); пусто — по имени. */
        val assistantGender: String = "",
        val userName: String = "",
        val city: String = "",
        /** День рождения: `1990-05-05` или `--05-05`, если год не назвали. */
        val birthday: String = "",
        /** Возраст, когда дату рождения не назвали; 0 — не задан. */
        val ageYears: Int = 0,
        /** Пол: `male` или `female`; пусто — не выбран. От него зависит род обращения. */
        val gender: String = "",
        /** Размеры для поиска товаров: обувь, верх и низ одежды. Пусто — не заполнено. */
        val shoeSize: String = "",
        val topSize: String = "",
        val bottomSize: String = "",
        /** Что включать в «Итоги недели»: money,tasks,mood,water,habits; пусто — всё. */
        val reviewSections: String = "",
        val persona: String = "caring",
        /** null — как в системе. */
        val darkTheme: Boolean? = null,
        // --- AI
        val aiEnabled: Boolean = false,
        /** «Облако Нова»: быстрые ответы через сервер, как на телефоне. Выключено — считает локальная модель. */
        val novaCloud: Boolean = true,
        val aiProvider: String = "openai",
        val aiModel: String = "",
        val aiEndpoint: String = "",
        /** Локальная модель на этом компьютере: id выбранной и включена ли она. */
        val localModelId: String = "",
        val localModelOn: Boolean = false,
        /** Свои локальные модели (репозитории Hugging Face и файлы .gguf с диска) — списком в JSON. */
        val localModels: String = "",
        // --- Голос
        val voiceReplies: Boolean = true,
        /** Скорость речи Windows: −10…10. */
        val speechRate: Int = 0,
        /** Имя голоса Windows; пусто — первый русский. */
        val voiceName: String = "",
        /** После ответа-вопроса продолжать слушать без нажатия. */
        val dialogMode: Boolean = true,
        /** Ждать команду по имени («Нова», «Джарвис») — микрофон слушает в фоне. */
        val wakeWord: Boolean = false,
        /** Плавающий значок на рабочем столе: нажал — поговорил, не открывая окно. */
        val widgetOn: Boolean = false,
        /** Глобальные сочетания: «Ctrl+Alt+Space» — быстрый вопрос, «Ctrl+Alt+D» — диктовка. */
        val hotkeyAsk: String = "Ctrl+Alt+Space",
        val hotkeyDictate: String = "Ctrl+Alt+D",
        /** Здоровье: принимать данные с телефона — синхронизацией аккаунта и по домашней сети. */
        val healthShare: Boolean = true,
        /** Код приёма здоровья: один и тот же между запусками, чтобы телефон отправлял данные сам. */
        val healthCode: String = "",
        /** Где стоит значок; null — правый нижний угол. */
        val widgetX: Int? = null,
        val widgetY: Int? = null,
        /** Ширина значка в пикселях: размер меняется перетаскиванием края или в настройках. */
        val widgetSize: Int = 176,
        /** Своё фото как фон приложения; пусто — обычный органический фон. */
        val backgroundPhoto: String = "",
        /** Мягкая подложка под сферой. По умолчанию её нет: на рабочем столе виден только орб. */
        val widgetBackdrop: Boolean = false,

        /**
         * Своя база Supabase: адрес сервера, если человек хочет работать со своим проектом.
         * Пусто — используется сервер Нова из сборки ([DesktopSupabase]). Ключ хранится в SecretStore.
         */
        val supabaseUrl: String = "",

        /** Откуда берётся музыка: folder — своя папка, zvuk / yandex — сервис в браузере. */
        val musicSource: String = "folder",
        /** Папка с музыкой; пусто — системная «Музыка». Вложенные папки учитываются. */
        val musicFolder: String = "",
        /** Где искать видео: youtube / vk / rutube; пусто — спросить один раз и запомнить. */
        val videoPlatform: String = "",

        // --- Google Таблица (как на телефоне): записи дублируются в лист «Нова»
        /** Включена ли синхронизация с таблицей. */
        val sheetsOn: Boolean = false,
        /** Ссылка на таблицу или её id. */
        val sheetsId: String = "",
        /** Адрес опубликованного веб-приложения Apps Script, которое раскладывает строки по листу. */
        val sheetsUrl: String = "",
        /** Когда таблица синхронизировалась в последний раз, epoch millis; 0 — ещё ни разу. */
        val sheetsLastSyncAt: Long = 0,

        /** Как пользоваться интернетом: auto — сначала свои знания, research — с проверкой, off — без поиска. */
        val webMode: String = "auto",
        /** «nova» — встроенный русский голос (как на телефоне), «windows» — синтезатор Windows. */
        val voiceMode: String = "nova",
        /** Встроенный голос: alena, katya, vera, maria… */
        val novaVoice: String = "alena",
        /** Скорость встроенного голоса в процентах: 70…150. */
        val novaSpeed: Int = 100,
        /** Микрофон для распознавания (id из [ai.nova.desktop.voice.AudioDevices]); пусто — как в системе. */
        val microphone: String = "",
        /** Колонки для ответов Нова; пусто — как в системе. */
        val speaker: String = "",
        // --- Оформление
        /** Цвет Нова: nova, indigo, green… (как на телефоне). */
        val accent: String = "cosmic",
        /** Рисунок выбранной темы как на телефоне; выключите, чтобы поставить своё фото. */
        val themeBackground: Boolean = true,
        // --- Напоминания
        /** Окно напоминания поверх всех программ (не зависит от уведомлений Windows). */
        val reminderPopup: Boolean = true,
        /** Звуковой сигнал при напоминании. */
        val reminderSound: Boolean = true,
        // --- Окно (запоминается между запусками)
        val windowWidth: Int = 1280,
        val windowHeight: Int = 820,
        /** Положение окна; null — пусть решит Windows. */
        val windowX: Int? = null,
        val windowY: Int? = null,
        val windowMaximized: Boolean = false,
        /** Показывали ли подсказку «Нова свернулась в трей». */
        val trayHintShown: Boolean = false,
        /** Автозапуск с Windows уже включали при первом запуске (дальше решает пользователь). */
        val autostartOffered: Boolean = false,
        /** Для какой версии «Что нового» уже показывали; пусто — ещё ни для какой. */
        val seenVersion: String = "",
        // --- Общий профиль аккаунта (имя ассистента, основной AI): синхронизируется с телефоном.
        /** Когда профиль менялся в последний раз, epoch millis; 0 — ещё не менялся. */
        val profileUpdatedAt: Long = 0,
        /** Есть изменения, которых ещё нет в облаке. */
        val profileDirty: Boolean = false,
    )

    private val _state = MutableStateFlow(load())
    val state: StateFlow<Values> = _state
    val value: Values get() = _state.value

    private val writer = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "nova-settings").apply { isDaemon = true } }
    private val pending = AtomicBoolean(false)

    /**
     * Изменить настройки. Поля общего профиля (имя ассистента, основной AI) помечаются как изменённые:
     * их отправит синхронизация, и они приедут на телефон.
     */
    @Synchronized
    fun update(change: (Values) -> Values) = publish(markProfileChanged(_state.value, change(_state.value)))

    /** Записать значения, приехавшие с сервера: локальные изменения не помечаются. */
    @Synchronized
    fun fromServer(v: Values) = publish(v)

    private fun markProfileChanged(before: Values, after: Values): Values {
        if (after == before) return after
        // В облако едут только общий профиль и общие настройки. Размер окна, микрофон,
        // горячие клавиши и положение значка остаются на этом компьютере.
        val sameProfile = after.assistantName == before.assistantName && after.assistantGender == before.assistantGender &&
            after.userName == before.userName && after.city == before.city &&
            after.birthday == before.birthday && after.ageYears == before.ageYears &&
            after.gender == before.gender && after.shoeSize == before.shoeSize &&
            after.topSize == before.topSize && after.bottomSize == before.bottomSize
        val sameSettings = DesktopSyncedSettings.toJson(after) == DesktopSyncedSettings.toJson(before)
        if (sameProfile && sameSettings) return after
        return after.copy(profileUpdatedAt = System.currentTimeMillis(), profileDirty = true)
    }

    private fun publish(v: Values) {
        if (v == _state.value) return
        _state.value = v
        if (pending.compareAndSet(false, true)) writer.schedule({ pending.set(false); save(_state.value) }, 500, TimeUnit.MILLISECONDS)
    }

    /** Записать немедленно (при выходе из программы). */
    fun flush() {
        pending.set(false)
        save(_state.value)
    }

    @Synchronized
    private fun save(v: Values) {
        runCatching {
            val p = Properties()
            p["assistantName"] = v.assistantName
            if (v.assistantGender.isNotBlank()) p["assistantGender"] = v.assistantGender
            p["userName"] = v.userName
            p["city"] = v.city
            p["persona"] = v.persona
            v.darkTheme?.let { p["darkTheme"] = it.toString() }
            p["aiEnabled"] = v.aiEnabled.toString()
            p["novaCloud"] = v.novaCloud.toString()
            p["aiProvider"] = v.aiProvider
            p["aiModel"] = v.aiModel
            p["aiEndpoint"] = v.aiEndpoint
            p["localModelId"] = v.localModelId
            p["localModelOn"] = v.localModelOn.toString()
            if (v.localModels.isNotBlank()) p["localModels"] = v.localModels
            p["voiceReplies"] = v.voiceReplies.toString()
            p["speechRate"] = v.speechRate.toString()
            p["voiceName"] = v.voiceName
            p["dialogMode"] = v.dialogMode.toString()
            p["wakeWord"] = v.wakeWord.toString()
            p["widgetOn"] = v.widgetOn.toString()
            p["hotkeyAsk"] = v.hotkeyAsk
            p["hotkeyDictate"] = v.hotkeyDictate
            p["healthShare"] = v.healthShare.toString()
            if (v.healthCode.isNotBlank()) p["healthCode"] = v.healthCode
            v.widgetX?.let { p["widgetX"] = it.toString() }
            v.widgetY?.let { p["widgetY"] = it.toString() }
            p["supabaseUrl"] = v.supabaseUrl
            p["musicSource"] = v.musicSource
            v.musicFolder.takeIf { it.isNotBlank() }?.let { p["musicFolder"] = it }
            v.birthday.takeIf { it.isNotBlank() }?.let { p["birthday"] = it }
            if (v.ageYears > 0) p["ageYears"] = v.ageYears.toString()
            v.gender.takeIf { it.isNotBlank() }?.let { p["gender"] = it }
            v.shoeSize.takeIf { it.isNotBlank() }?.let { p["shoeSize"] = it }
            v.topSize.takeIf { it.isNotBlank() }?.let { p["topSize"] = it }
            v.bottomSize.takeIf { it.isNotBlank() }?.let { p["bottomSize"] = it }
            v.reviewSections.takeIf { it.isNotBlank() }?.let { p["reviewSections"] = it }
            v.videoPlatform.takeIf { it.isNotBlank() }?.let { p["videoPlatform"] = it }
            v.backgroundPhoto.takeIf { it.isNotBlank() }?.let { p["backgroundPhoto"] = it }
            p["widgetSize"] = v.widgetSize.toString()
            p["widgetBackdrop"] = v.widgetBackdrop.toString()
            p["sheetsOn"] = v.sheetsOn.toString()
            v.sheetsId.takeIf { it.isNotBlank() }?.let { p["sheetsId"] = it }
            v.sheetsUrl.takeIf { it.isNotBlank() }?.let { p["sheetsUrl"] = it }
            p["sheetsLastSyncAt"] = v.sheetsLastSyncAt.toString()
            p["webMode"] = v.webMode
            p["voiceMode"] = v.voiceMode
            p["novaVoice"] = v.novaVoice
            p["novaSpeed"] = v.novaSpeed.toString()
            p["microphone"] = v.microphone
            p["speaker"] = v.speaker
            p["accent"] = v.accent
            p["themeBackground"] = v.themeBackground.toString()
            p["reminderPopup"] = v.reminderPopup.toString()
            p["reminderSound"] = v.reminderSound.toString()
            p["windowWidth"] = v.windowWidth.toString()
            p["windowHeight"] = v.windowHeight.toString()
            v.windowX?.let { p["windowX"] = it.toString() }
            v.windowY?.let { p["windowY"] = it.toString() }
            p["windowMaximized"] = v.windowMaximized.toString()
            p["trayHintShown"] = v.trayHintShown.toString()
            p["autostartOffered"] = v.autostartOffered.toString()
            p["seenVersion"] = v.seenVersion
            p["profileUpdatedAt"] = v.profileUpdatedAt.toString()
            p["profileDirty"] = v.profileDirty.toString()
            file.parentFile?.mkdirs()
            // Сначала во временный файл, потом подмена: обрыв питания не оставит настройки пустыми.
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.outputStream().use { out -> out.writer(Charsets.UTF_8).also { p.store(it, "Nova for Windows") }.flush() }
            if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
        }.onFailure { Logger.w("Settings", "Настройки не сохранились", it) }
    }

    private fun load(): Values = runCatching {
        if (!file.exists()) return Values()
        val p = Properties()
        file.inputStream().use { p.load(it.reader(Charsets.UTF_8)) }
        val d = Values()
        Values(
            assistantName = p.getProperty("assistantName")?.ifBlank { null } ?: d.assistantName,
            assistantGender = p.getProperty("assistantGender")?.let { ai.nova.core.nlp.Gender.ofWire(it)?.wire }.orEmpty(),
            userName = p.getProperty("userName").orEmpty(),
            city = p.getProperty("city").orEmpty(),
            persona = p.getProperty("persona") ?: d.persona,
            darkTheme = p.getProperty("darkTheme")?.toBooleanStrictOrNull(),
            aiEnabled = p.getProperty("aiEnabled")?.toBooleanStrictOrNull() ?: d.aiEnabled,
            novaCloud = p.getProperty("novaCloud")?.toBooleanStrictOrNull() ?: d.novaCloud,
            aiProvider = p.getProperty("aiProvider") ?: d.aiProvider,
            aiModel = p.getProperty("aiModel").orEmpty(),
            aiEndpoint = p.getProperty("aiEndpoint").orEmpty(),
            localModelId = p.getProperty("localModelId").orEmpty(),
            localModelOn = p.getProperty("localModelOn")?.toBooleanStrictOrNull() ?: d.localModelOn,
            localModels = p.getProperty("localModels").orEmpty(),
            voiceReplies = p.getProperty("voiceReplies")?.toBooleanStrictOrNull() ?: d.voiceReplies,
            speechRate = p.getProperty("speechRate")?.toIntOrNull()?.coerceIn(-10, 10) ?: 0,
            voiceName = p.getProperty("voiceName").orEmpty(),
            dialogMode = p.getProperty("dialogMode")?.toBooleanStrictOrNull() ?: d.dialogMode,
            wakeWord = p.getProperty("wakeWord")?.toBooleanStrictOrNull() ?: d.wakeWord,
            widgetOn = p.getProperty("widgetOn")?.toBooleanStrictOrNull() ?: d.widgetOn,
            hotkeyAsk = p.getProperty("hotkeyAsk")?.ifBlank { null } ?: d.hotkeyAsk,
            hotkeyDictate = p.getProperty("hotkeyDictate")?.ifBlank { null } ?: d.hotkeyDictate,
            healthShare = p.getProperty("healthShare")?.toBooleanStrictOrNull() ?: d.healthShare,
            healthCode = p.getProperty("healthCode").orEmpty().filter { it.isDigit() }.take(6).takeIf { it.length == 6 }.orEmpty(),
            widgetX = p.getProperty("widgetX")?.toIntOrNull(),
            widgetY = p.getProperty("widgetY")?.toIntOrNull(),
            supabaseUrl = p.getProperty("supabaseUrl").orEmpty().trim(),
            musicSource = p.getProperty("musicSource") ?: d.musicSource,
            musicFolder = p.getProperty("musicFolder").orEmpty(),
            birthday = p.getProperty("birthday").orEmpty(),
            ageYears = p.getProperty("ageYears")?.toIntOrNull()?.coerceIn(0, 120) ?: 0,
            gender = p.getProperty("gender").orEmpty(),
            shoeSize = p.getProperty("shoeSize").orEmpty(),
            topSize = p.getProperty("topSize").orEmpty(),
            bottomSize = p.getProperty("bottomSize").orEmpty(),
            reviewSections = p.getProperty("reviewSections").orEmpty(),
            videoPlatform = p.getProperty("videoPlatform").orEmpty(),
            backgroundPhoto = p.getProperty("backgroundPhoto").orEmpty(),
            widgetSize = p.getProperty("widgetSize")?.toIntOrNull()?.coerceIn(120, 320) ?: d.widgetSize,
            widgetBackdrop = p.getProperty("widgetBackdrop")?.toBooleanStrictOrNull() ?: d.widgetBackdrop,
            sheetsOn = p.getProperty("sheetsOn")?.toBooleanStrictOrNull() ?: d.sheetsOn,
            sheetsId = p.getProperty("sheetsId").orEmpty(),
            sheetsUrl = p.getProperty("sheetsUrl").orEmpty(),
            sheetsLastSyncAt = p.getProperty("sheetsLastSyncAt")?.toLongOrNull() ?: 0L,
            webMode = p.getProperty("webMode") ?: d.webMode,
            voiceMode = p.getProperty("voiceMode")?.takeIf { it == "nova" || it == "windows" } ?: d.voiceMode,
            novaVoice = p.getProperty("novaVoice")?.ifBlank { null } ?: d.novaVoice,
            novaSpeed = p.getProperty("novaSpeed")?.toIntOrNull()?.coerceIn(70, 150) ?: d.novaSpeed,
            microphone = p.getProperty("microphone").orEmpty(),
            speaker = p.getProperty("speaker").orEmpty(),
            accent = p.getProperty("accent")?.ifBlank { null } ?: d.accent,
            themeBackground = p.getProperty("themeBackground")?.toBooleanStrictOrNull() ?: d.themeBackground,
            reminderPopup = p.getProperty("reminderPopup")?.toBooleanStrictOrNull() ?: d.reminderPopup,
            reminderSound = p.getProperty("reminderSound")?.toBooleanStrictOrNull() ?: d.reminderSound,
            windowWidth = p.getProperty("windowWidth")?.toIntOrNull()?.coerceIn(960, 8000) ?: d.windowWidth,
            windowHeight = p.getProperty("windowHeight")?.toIntOrNull()?.coerceIn(640, 8000) ?: d.windowHeight,
            windowX = p.getProperty("windowX")?.toIntOrNull(),
            windowY = p.getProperty("windowY")?.toIntOrNull(),
            windowMaximized = p.getProperty("windowMaximized")?.toBooleanStrictOrNull() ?: false,
            trayHintShown = p.getProperty("trayHintShown")?.toBooleanStrictOrNull() ?: false,
            autostartOffered = p.getProperty("autostartOffered")?.toBooleanStrictOrNull() ?: false,
            seenVersion = p.getProperty("seenVersion").orEmpty(),
            profileUpdatedAt = p.getProperty("profileUpdatedAt")?.toLongOrNull() ?: 0L,
            profileDirty = p.getProperty("profileDirty")?.toBooleanStrictOrNull() ?: false,
        )
    }.getOrDefault(Values())
}


/** Род ассистента: выбранный пресет главнее имени, поэтому смена имени не меняет набор голосов. */
val DesktopSettings.Values.assistantGenderValue: ai.nova.core.nlp.Gender
    get() = ai.nova.core.nlp.Gender.ofAssistant(assistantName, assistantGender)
