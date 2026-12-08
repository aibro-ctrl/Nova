package ai.nova.app.ui.screens

import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.draw.clip
import androidx.compose.material.icons.rounded.Check
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.graphics.luminance
import ai.nova.app.settings.AccentColor
import androidx.compose.material3.Surface
import androidx.compose.foundation.verticalScroll
import android.Manifest
import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Place
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.LocationCity
import androidx.compose.material.icons.rounded.Badge
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Backup
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.Event
import androidx.compose.material.icons.rounded.TableChart
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Contacts
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Payments
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.Alarm
import androidx.compose.material.icons.rounded.Face
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ai.nova.app.AppContainer
import ai.nova.app.BuildConfig
import ai.nova.app.device.BackgroundLauncher
import ai.nova.app.security.KeystoreSecretStore
import ai.nova.app.settings.SttMode
import ai.nova.app.settings.ThemeMode
import ai.nova.app.ui.components.ConfirmDialog
import ai.nova.app.ui.components.Group
import ai.nova.app.ui.components.GroupDivider
import ai.nova.app.ui.components.Hint
import ai.nova.app.ui.components.NovaField
import ai.nova.app.ui.components.NovaScreen
import ai.nova.app.ui.components.MoreToggle
import ai.nova.app.ui.components.Pill
import ai.nova.app.ui.components.Pills
import ai.nova.app.ui.components.PrimaryButton
import ai.nova.app.ui.components.PromptDialog
import ai.nova.app.ui.components.RowItem
import ai.nova.app.ui.components.SecondaryButton
import ai.nova.app.ui.components.SectionLabel
import ai.nova.app.ui.components.SwitchItem
import ai.nova.app.ui.components.ValueItem
import ai.nova.app.ui.components.UpdateCard
import ai.nova.app.update.UpdateState
import ai.nova.app.ui.components.rememberResumeTick
import ai.nova.app.voice.VoskModelManager
import ai.nova.app.voice.WakeWordService
import ai.nova.core.ai.AIProviderType
import ai.nova.core.auth.AuthState
import ai.nova.core.sync.SyncStatus
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import ai.nova.app.ui.components.captionStyle
import ai.nova.app.ui.components.bodySecondaryStyle
import androidx.compose.material.icons.rounded.OpenInNew

enum class SettingsPage(val route: String, val title: String, val subtitle: String, val icon: ImageVector, val main: Boolean = true) {
    PROFILE("settings/profile", "Профиль", "Имя, город, день рождения: то, что нужно Нова", Icons.Rounded.Badge),
    VOICE("settings/voice", "Голос и речь", "Кто говорит, характер голоса и громкость", Icons.Rounded.RecordVoiceOver),
    AI("settings/ai", "AI", "Необязательно: ответы на любые вопросы, пересказ, сказки", Icons.Rounded.AutoAwesome),
    // Сценарии и Действия — сразу после AI: это тоже «как Нова понимает и что делает», а не безопасность.
    ROUTINES("settings/routines", "Сценарии", "Свои фразы-команды, разговор и сводки", Icons.Rounded.Bolt),
    ACTIONS("settings/actions", "Действия", "Куда открывать ссылки, музыка и видео, траты из уведомлений", Icons.Rounded.OpenInNew),
    HEALTH("settings/health", "Здоровье", "Шаги, сон, пульс: телефон, часы, Health Connect", Icons.Rounded.FavoriteBorder),
    ACCESS("settings/access", "Безопасность и разрешения", "Экран блокировки, вход по отпечатку, доступы", Icons.Rounded.Shield),
    ACCOUNT("settings/account", "Аккаунт", "Синхронизация между устройствами", Icons.Rounded.Cloud),
    SHEETS("settings/sheets", "Google Таблицы", "Напоминания и заметки в вашей таблице", Icons.Rounded.TableChart),
    CALENDAR("settings/calendar", "Google Календарь", "Напоминания в календаре телефона", Icons.Rounded.Event),
    BACKUP("settings/backup", "Резервная копия", "Сохранить записи в файл и перенести на другой телефон", Icons.Rounded.Backup),
    CAPABILITIES("settings/capabilities", "Что умеет Нова", "Команды и примеры", Icons.Rounded.Lightbulb, main = false),
    CLOCK("settings/clock", "Будильники и таймеры", "Свои или телефона", Icons.Rounded.Alarm, main = false),
    APPEARANCE("settings/appearance", "Оформление", "Тема и цвет", Icons.Rounded.Palette, main = false),
    ABOUT("settings/about", "О приложении", "Версия и обновления", Icons.Rounded.Info, main = false),
}

@Composable
fun SettingsScreen(
    c: AppContainer,
    page: SettingsPage?,
    open: (SettingsPage) -> Unit,
    openRoute: (String) -> Unit,
    onBack: () -> Unit,
    onOpenAuth: () -> Unit,
) {
    when (page) {
        null -> SettingsRoot(c, open)
        SettingsPage.PROFILE -> ProfilePage(c, onBack)
        SettingsPage.VOICE -> VoiceSpeechPage(c, onBack)
        SettingsPage.AI -> AiPage(c, onBack, openProvider = { type -> openRoute("settings/ai/${type.id}") })
        SettingsPage.APPEARANCE -> AppearancePage(c, onBack)
        SettingsPage.ACCESS -> AccessPage(c, onBack)
        SettingsPage.ACCOUNT -> AccountPage(c, onBack, onOpenAuth, open)
        SettingsPage.SHEETS -> SheetsPage(c, onBack)
        SettingsPage.CALENDAR -> CalendarPage(c, onBack)
        SettingsPage.BACKUP -> BackupPage(c, onBack)
        SettingsPage.ABOUT -> AboutPage(c, onBack)
        SettingsPage.CAPABILITIES -> CapabilitiesPage(c, onBack, openAi = { open(SettingsPage.AI) })
        SettingsPage.ROUTINES -> RoutinesPage(c, onBack)
        SettingsPage.ACTIONS -> ActionsPage(c, onBack)
        SettingsPage.CLOCK -> ClockPage(onBack)
        SettingsPage.HEALTH -> HealthSettingsPage(c, onBack)
    }
}

// ------------------------------------------------------------------ Корень

/** Главный экран настроек: всё основное — прямо здесь, без переходов; остальное — в четырёх разделах. */
@Composable
private fun SettingsRoot(c: AppContainer, open: (SettingsPage) -> Unit) {
    val s by c.settings.settings.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val resumeTick = rememberResumeTick()
    val isAssistant = remember(resumeTick) { isDefaultAssistant(context) }
    var guide by remember { mutableStateOf(false) }
    // После смены имени сменился и голос — а голос с другим словарём заговорит только после перезапуска.
    var restartVoice by remember { mutableStateOf<ai.nova.app.voice.NovaVoiceModels.Voice?>(null) }
    var edit by remember { mutableStateOf<String?>(null) }
    // Места живут здесь, а не в профиле: это напоминания «когда буду дома», а не данные о человеке.
    var placesTick by remember { mutableIntStateOf(0) }
    // Финансовый помощник: раздел виден, только если он стоит на телефоне (и подписан своим ключом).
    var finance by remember { mutableStateOf<ai.nova.app.device.FinanceBridge.Status?>(null) }
    var financeOn by remember { mutableStateOf(c.finance.enabled()) }
    LaunchedEffect(resumeTick) { finance = c.finance.status() }
    if (guide) AssistantGuideDialog(s.assistantName) { guide = false }
    restartVoice?.let { v -> ai.nova.app.ui.screens.VoiceRestartDialog(v) { restartVoice = null } }
    when (edit) {
        "name" -> TextDialog(
            "Имя ассистента", s.assistantName,
            hint = "Это и слово для вызова: «${s.assistantName}, какая погода?». По имени выбирается род: «Нова» — женский, «Джарвис» — мужской",
            presets = listOf("Нова", "Джарвис", "Кира", "Алиса", "Ника"), onDismiss = { edit = null },
        ) { v ->
            scope.launch {
                c.settings.setAssistantName(v)
                // Сменился род имени — голос тоже: иначе мужское имя говорит женским голосом.
                val gender = ai.nova.core.nlp.Gender.ofAssistant(v)
                val voice = c.novaVoiceModels.defaultFor(gender).id
                if (voice != c.settings.settings.value.novaVoice) c.settings.setNovaVoice(voice)
                if (c.novaVoiceModels.isReady(voice) && c.novaVoice.needsRestart(voice)) restartVoice = c.novaVoiceModels.voice(voice)
                if (WakeWordService.running) { WakeWordService.stop(context); WakeWordService.start(context) }
            }
        }
        "places" -> PlacesDialog(c, onDismiss = { edit = null; placesTick++ })
    }
    val askCalls = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    val micLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            scope.launch { c.settings.setWakeWord(true) }
            WakeWordService.start(context)
        }
    }
    NovaScreen(title = "Настройки") {
        if (isAssistant == false) {
            item(key = "assist") {
                Group(Modifier.padding(bottom = 8.dp)) {
                    RowItem(
                        title = "Сделать ${s.assistantName} ассистентом по умолчанию",
                        subtitle = "Долгое нажатие «Домой» или кнопки питания откроет ${s.assistantName} поверх любого приложения",
                        icon = Icons.Rounded.TouchApp, chevron = true, onClick = { guide = true },
                    )
                }
            }
        }
        item(key = "nova") {
            SectionLabel(s.assistantName)
            Group {
                ValueItem("Имя", s.assistantName, Icons.Rounded.Face) { edit = "name" }
                GroupDivider(inset = 66.dp)
                // Показываем выбранный голос и его состояние; какой звучит на самом деле — написано в «Голосе и речи».
                val voiceId = s.novaVoice
                val nova = ai.nova.app.voice.NovaVoiceModels.VOICES.firstOrNull { it.id == voiceId }
                val voiceTitle = when {
                    !s.ttsEnabled -> "выключен"
                    s.voiceMode == "system" -> "телефона"
                    c.novaVoiceModels.isReady(voiceId) -> nova?.title ?: "Нова"
                    else -> "не скачан"
                }
                ValueItem("Голос", voiceTitle, Icons.Rounded.RecordVoiceOver) { open(SettingsPage.VOICE) }
                GroupDivider(inset = 66.dp)
                // Будильники и таймеры живут рядом с голосовыми настройками: это часть разговора с Новой.
                ValueItem(
                    "Будильники и таймеры",
                    if (ai.nova.app.reminders.Clocks.mode(context) == ai.nova.app.reminders.Clocks.SYSTEM) "телефона" else "свои",
                    Icons.Rounded.Alarm,
                ) { open(SettingsPage.CLOCK) }
                GroupDivider(inset = 66.dp)
                SwitchItem("Отвечать голосом", null, s.ttsEnabled, icon = Icons.Rounded.VolumeUp) { v -> scope.launch { c.settings.setTts(v) } }
                GroupDivider(inset = 66.dp)
                SwitchItem(
                    "Уведомления от ${s.assistantName}",
                    if (s.notificationsEnabled) "Траты из пушей банков, сводки и результаты. Напоминания, будильники и таймеры звонят всегда"
                    else "Тихо: только напоминания, будильники и таймеры",
                    s.notificationsEnabled, icon = Icons.Rounded.Notifications,
                ) { v -> scope.launch { c.settings.setNotifications(v) } }
                GroupDivider(inset = 66.dp)
                var autoDial by remember { mutableStateOf(ai.nova.app.device.Dialer.autoDial(context)) }
                SwitchItem(
                    "Звонить сразу",
                    if (autoDial) "Набираю номер и нажимаю вызов сама — руки остаются свободными"
                    else "Только набираю номер: вызов нажимаете вы",
                    autoDial, icon = Icons.Rounded.Call,
                ) { v ->
                    autoDial = v
                    ai.nova.app.device.Dialer.setAutoDial(context, v)
                    if (v && ContextCompat.checkSelfPermission(context, Manifest.permission.CALL_PHONE) != PackageManager.PERMISSION_GRANTED) {
                        askCalls.launch(Manifest.permission.CALL_PHONE)
                    }
                }
                GroupDivider(inset = 66.dp)
                SwitchItem(
                    "Слышать «${s.assistantName}» без нажатия",
                    "Скажите «${s.assistantName}, …» — даже когда приложение закрыто. Без интернета, звук не покидает телефон",
                    s.wakeWordEnabled, enabled = c.voskModels.isObtainable(), icon = Icons.Rounded.Mic,
                ) { v ->
                    val mic = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                    if (v && !mic) { micLauncher.launch(Manifest.permission.RECORD_AUDIO); return@SwitchItem }
                    scope.launch { c.settings.setWakeWord(v) }
                    if (v) WakeWordService.start(context) else WakeWordService.stop(context)
                }
            }
        }
        item(key = "me") {
            SectionLabel("Обо мне")
            Group {
                val birthday = ai.nova.core.personal.Birthday.fromIso(s.birthday)
                val subtitle = listOfNotNull(
                    s.userName.ifBlank { null },
                    s.city.ifBlank { null },
                    birthday?.text(),
                ).joinToString(" · ").ifBlank { "Имя, город, день рождения, размеры" }
                RowItem("Профиль", subtitle, Icons.Rounded.Badge, chevron = true, onClick = { open(SettingsPage.PROFILE) })
                GroupDivider(inset = 66.dp)
                // Места — про напоминания «когда буду дома», поэтому стоят здесь, рядом с профилем,
                // а не внутри него: это не данные о человеке, а точки на карте.
                val places = remember(resumeTick, placesTick) { c.geo.places() }
                ValueItem("Места", places.joinToString { it.name }.ifBlank { "не заданы" }, Icons.Rounded.Place) { edit = "places" }
            }
        }
        finance?.takeIf { it.available }?.let { st ->
            item(key = "finance") {
                SectionLabel("Финансовый помощник")
                Group {
                    SwitchItem(
                        "Передавать траты",
                        when {
                            !financeOn -> "Траты остаются только у ${s.assistantName}"
                            !st.enabled -> "Связь выключена в самом помощнике: включите её там — «Настройки» → «Нова — голосовой помощник»"
                            st.auto -> "Траты сразу записываются в учёт помощника. Поправили или отменили здесь — меняется и там"
                            else -> "Траты попадают в «Подсказки» помощника — там их подтверждают одним нажатием"
                        },
                        financeOn, icon = Icons.Rounded.Payments,
                    ) { v -> financeOn = v; c.finance.setEnabled(v) }
                }
                Hint(
                    if (financeOn && st.enabled && st.share) "Спросите: «сколько можно тратить сегодня?», «хватит ли до зарплаты?», «сколько осталось на продукты?», «сколько у меня денег?»"
                    else "Отвечать о деньгах по цифрам помощника ${s.assistantName} сможет, когда в нём разрешат отдавать сводку.",
                )
            }
        }
        item(key = "pages") {
            SectionLabel("Ещё")
            Group {
                // Профиль стоит в «Обо мне», Google — в «Аккаунте»: второй раз не показываем.
                SettingsPage.entries.filter { it.main && it != SettingsPage.PROFILE && it != SettingsPage.SHEETS && it != SettingsPage.CALENDAR }
                    .forEachIndexed { i, p ->
                    if (i > 0) GroupDivider(inset = 66.dp)
                    RowItem(title = p.title, subtitle = p.subtitle, icon = p.icon, chevron = true, onClick = { open(p) })
                }
            }
            Group(Modifier.padding(top = 16.dp)) {
                // CLOCK уже в карточке Нова, PROFILE — в «Обо мне», Google — в «Аккаунте».
                SettingsPage.entries.filter { !it.main && it != SettingsPage.CLOCK && it != SettingsPage.PROFILE && it != SettingsPage.SHEETS && it != SettingsPage.CALENDAR }
                    .forEachIndexed { i, p ->
                    if (i > 0) GroupDivider(inset = 66.dp)
                    RowItem(title = p.title, icon = p.icon, chevron = true, onClick = { open(p) })
                }
            }
        }
        item(key = "version") { Hint("${s.assistantName} ${BuildConfig.VERSION_NAME}", Modifier.padding(top = 8.dp)) }
    }
}

// ------------------------------------------------------------------ Часы

/** Чьи будильники и таймеры: свои (уведомление внутри Нова) или телефона (видны в «Часах»). */
@Composable
private fun ClockPage(onBack: () -> Unit) {
    val context = LocalContext.current
    var mode by remember { mutableStateOf(ai.nova.app.reminders.Clocks.mode(context)) }
    NovaScreen(title = "Будильники и таймеры", onBack = onBack) {
        item(key = "clocks") {
            SectionLabel("Кто считает время")
            Group {
                RadioRow(
                    "Телефона",
                    "Будильники и таймеры появляются в «Часах» вместе с остальными — их видно и можно менять там же",
                    mode == ai.nova.app.reminders.Clocks.SYSTEM,
                ) { mode = ai.nova.app.reminders.Clocks.SYSTEM; ai.nova.app.reminders.Clocks.setMode(context, mode) }
                GroupDivider(inset = 52.dp)
                RadioRow(
                    "Свои",
                    "Нова хранит их сама: скажет, какие будильники включены, выключит нужный и отложит на «ещё 5 минут». Таймер — с обратным отсчётом в уведомлении",
                    mode == ai.nova.app.reminders.Clocks.APP,
                ) { mode = ai.nova.app.reminders.Clocks.APP; ai.nova.app.reminders.Clocks.setMode(context, mode) }
            }
            Hint(
                if (mode == ai.nova.app.reminders.Clocks.SYSTEM) "Скажите: «таймер на 10 минут», «будильник на 7 утра» — откроются «Часы» с уже заполненным временем. Список будильников «Часов» системе не виден, поэтому на вопрос «какие у меня будильники» Нова откроет «Часы»."
                else "Скажите: «будильник на 7 по будням», «какие у меня будильники», «выключи будильник», а после звонка — «ещё 5 минут».",
            )
        }
    }
}

// ------------------------------------------------------------------ Оформление

@Composable
private fun AppearancePage(c: AppContainer, onBack: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val s by c.settings.settings.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    NovaScreen(title = "Оформление", onBack = onBack) {
        item(key = "theme") {
            SectionLabel("Тема")
            Group {
                ThemeMode.entries.forEachIndexed { i, m ->
                    if (i > 0) GroupDivider(inset = 52.dp)
                    RadioRow(m.title, null, s.themeMode == m) { scope.launch { c.settings.setTheme(m) } }
                }
            }
        }
        item(key = "accent") {
            SectionLabel("Цвет ${s.assistantName}")
            Group {
                Column(Modifier.padding(16.dp)) {
                    // 10 цветов: 2 ряда по 5, выбранный — с кольцом и галочкой.
                    AccentColor.entries.chunked(5).forEach { row ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                            row.forEach { a -> AccentSwatch(a, selected = !s.dynamicColor && s.accent == a) { scope.launch { c.settings.setAccent(a) } } }
                        }
                    }
                    Text(
                        if (s.dynamicColor) "Сейчас цвет берётся из обоев" else s.accent.title,
                        style = bodySecondaryStyle(),
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    GroupDivider()
                    SwitchItem("Цвета обоев", "Вместо своего цвета — под обои (Android 12+)", s.dynamicColor) { v -> scope.launch { c.settings.setDynamicColor(v) } }
                }
                Hint("Цвета фоновых волн тоже берутся из него. Иконка приложения одна и не меняется.")
            }
        }
        item(key = "widget") {
            SectionLabel("Виджеты на рабочем столе")
            WidgetPreviews()
            Hint("Три отдельных виджета в списке рабочего стола: «Нова», «Нова · Орб» и «Нова · Карточка». " +
                "У каждого свой размер — поэтому на столе они выглядят ровно так, как здесь.")
        }
    }
}

/**
 * Все три виджета в том размере, в котором они попадут на рабочий стол: настоящие макеты, а не картинки.
 * Размеры взяты из widget_info / widget_orb_info / widget_card_info — предпросмотр не может разойтись с делом.
 */
@Composable
private fun WidgetPreviews() {
    SectionLabel("Как это выглядит")
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally,
    ) {
        WidgetPreview(ai.nova.app.settings.WidgetStyle.PILL, label = "Плашка · 3×1", height = 74.dp, square = false)
        WidgetPreview(ai.nova.app.settings.WidgetStyle.ORB, label = "Орб · 1×1", height = 78.dp, square = true)
        WidgetPreview(ai.nova.app.settings.WidgetStyle.CARD, label = "Карточка · 2×2", height = 172.dp, square = true)
    }
}

@Composable
private fun WidgetPreview(style: ai.nova.app.settings.WidgetStyle, label: String, height: androidx.compose.ui.unit.Dp, square: Boolean) {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally) {
        Box(Modifier.fillMaxWidth().height(height), contentAlignment = androidx.compose.ui.Alignment.Center) {
            androidx.compose.ui.viewinterop.AndroidView(
                factory = { ctx ->
                    android.view.LayoutInflater.from(ctx)
                        .inflate(ai.nova.app.widget.WidgetRender.layoutOf(style), null as android.view.ViewGroup?)
                },
                modifier = if (square) Modifier.fillMaxHeight().aspectRatio(1f) else Modifier.fillMaxWidth(),
            )
        }
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
}

@Composable
private fun AccentSwatch(a: AccentColor, selected: Boolean, onClick: () -> Unit) {
    val color = androidx.compose.ui.graphics.Color(a.dark)
    val glow = androidx.compose.ui.graphics.Color(a.glow)
    val circle = androidx.compose.foundation.shape.CircleShape
    Box(
        Modifier.size(48.dp).clip(circle)
            .then(if (selected) Modifier.border(3.dp, MaterialTheme.colorScheme.onSurface, circle) else Modifier)
            .padding(if (selected) 6.dp else 3.dp)
            .clip(androidx.compose.foundation.shape.CircleShape)
            .background(androidx.compose.ui.graphics.Brush.linearGradient(listOf(color, glow)))
            .border(1.dp, MaterialTheme.colorScheme.outline, androidx.compose.foundation.shape.CircleShape)
            .clickable(onClickLabel = a.title, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (selected) Icon(Icons.Rounded.Check, contentDescription = a.title, tint = if (color.luminance() > 0.5f) androidx.compose.ui.graphics.Color.Black else androidx.compose.ui.graphics.Color.White)
    }
}

// ------------------------------------------------------------------ Общие

@Composable
fun RadioRow(title: String, subtitle: String?, selected: Boolean, onClick: () -> Unit) {
    RowItem(
        title = title, subtitle = subtitle, onClick = onClick,
        leading = {
            Icon(
                if (selected) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked, contentDescription = null,
                tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
    )
}

@Composable
internal fun ProgressRow(title: String, progress: Float) {
    Column(Modifier.fillMaxWidth().padding(16.dp)) {
        Text("$title · ${(progress * 100).toInt()}%", style = MaterialTheme.typography.bodyLarge)
        LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth().padding(top = 10.dp))
    }
}

/** true/false — известно, null — не удалось определить (старые версии Android). */
fun isDefaultAssistant(context: Context): Boolean? = runCatching {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        context.getSystemService(RoleManager::class.java)?.isRoleHeld(RoleManager.ROLE_ASSISTANT)
    } else {
        Settings.Secure.getString(context.contentResolver, "assistant")?.startsWith(context.packageName + "/")
    }
}.getOrNull()

/**
 * Открывает системный выбор цифрового ассистента. У производителей разные экраны, поэтому пробуем по порядку:
 * прямой экран роли «Ассистент» → «Приложения по умолчанию» → «Помощник и голосовой ввод» → настройки.
 * (Экран «Голосовой ввод» на многих телефонах ведёт в настройки Google — поэтому он не первый.)
 */
fun openAssistantSettings(context: Context) {
    val intents = buildList {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            add(Intent("android.intent.action.MANAGE_DEFAULT_APP").putExtra("android.intent.extra.ROLE_NAME", "android.app.role.ASSISTANT"))
        }
        add(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS))
        add(Intent(Settings.ACTION_VOICE_INPUT_SETTINGS))
        add(Intent(Settings.ACTION_SETTINGS))
    }
    for (intent in intents) {
        if (runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess) return
    }
}

/** Путь к выбору ассистента в настройках конкретного производителя. */
fun assistantSteps(name: String): List<String> {
    val brand = (Build.MANUFACTURER + " " + Build.BRAND).lowercase()
    return when {
        "samsung" in brand -> listOf(
            "Настройки → Приложения → Выбор приложений по умолчанию",
            "«Цифровой помощник» (или «Приложение цифрового помощника»)",
            "Выберите «$name» вместо Google/Gemini",
            "Дополнительно: Настройки → Дополнительные функции → Боковая клавиша → Двойное нажатие → Открыть приложение → $name",
        )
        "xiaomi" in brand || "redmi" in brand || "poco" in brand -> listOf(
            "Настройки → Приложения → Приложения по умолчанию (или «Все приложения» → ⋮ → «Приложения по умолчанию»)",
            "«Помощник и голосовой ввод» → «Помощник»",
            "Выберите «$name»",
        )
        "huawei" in brand || "honor" in brand -> listOf(
            "Настройки → Приложения → Приложения по умолчанию",
            "«Помощник» (или «Голосовой помощник»)",
            "Выберите «$name»",
        )
        "oppo" in brand || "realme" in brand || "oneplus" in brand || "vivo" in brand -> listOf(
            "Настройки → Приложения → Приложения по умолчанию",
            "«Цифровой помощник» / «Помощник и голосовой ввод»",
            "Выберите «$name»",
        )
        else -> listOf(
            "Настройки → Приложения → Приложения по умолчанию",
            "«Цифровой ассистент» (или «Помощник и голосовой ввод»)",
            "Выберите «$name» вместо Google/Gemini",
        )
    }
}

/**
 * Пошаговая инструкция «Сделать ассистентом по умолчанию».
 * Если прошивка не показывает Нова в списке (realme, OPPO, OnePlus, Xiaomi…), Нова назначает себя сама —
 * через Shizuku прямо на телефоне или одной командой с компьютера.
 */
@Composable
fun AssistantGuideDialog(name: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val access = remember { ai.nova.app.device.SystemAccess(context) }
    val scope = rememberCoroutineScope()
    val tick = ai.nova.app.ui.components.rememberResumeTick()
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<String?>(null) }
    var poll by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    var isAssistant by remember { androidx.compose.runtime.mutableStateOf(false) }
    var installed by remember { androidx.compose.runtime.mutableStateOf(false) }
    var running by remember { androidx.compose.runtime.mutableStateOf(false) }
    // Shizuku могут запустить, пока открыт диалог: тихо перепроверяем состояние.
    // Три этих вызова — обращение к другому процессу; в композиции они подвешивали кадр, поэтому в фоне.
    LaunchedEffect(tick, poll, result) {
        val state = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            Triple(access.isAssistant(), access.shizukuInstalled(), access.shizukuRunning())
        }
        isAssistant = state.first
        installed = state.second
        running = state.third
    }
    LaunchedEffect(Unit) { while (true) { kotlinx.coroutines.delay(1500); poll++ } }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        shape = androidx.compose.foundation.shape.RoundedCornerShape(24.dp),
        title = { Text("$name — ассистент по умолчанию") },
        text = {
            Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Surface(
                    shape = androidx.compose.foundation.shape.RoundedCornerShape(14.dp),
                    color = if (isAssistant) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                ) {
                    Text(
                        if (isAssistant) "✓ Сейчас ассистент — $name" else "Сейчас ассистент — другое приложение",
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                    )
                }
                Text(
                    "Сервисы Google продолжат работать — меняется только то, что открывается долгим нажатием «Домой» или кнопки питания.",
                    style = bodySecondaryStyle(),
                )
                Text("Способ 1 — в настройках телефона", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 4.dp))
                assistantSteps(name).forEachIndexed { i, step ->
                    Text("${i + 1}. $step", style = MaterialTheme.typography.bodyMedium)
                }
                TextButton(onClick = { openAssistantSettings(context) }) { Text("Открыть настройки телефона") }

                Text("Способ 2 — если «$name» нет в списке", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 4.dp))
                Text(
                    "Некоторые прошивки (realme, OPPO, OnePlus, Xiaomi и др.) показывают в этом списке только Google. " +
                        "$name может назначить себя сама через бесплатное приложение Shizuku — компьютер не нужен:",
                    style = MaterialTheme.typography.bodyMedium,
                )
                val steps = listOf(
                    "Установите Shizuku" to installed,
                    "Запустите его: в Shizuku «Запуск через беспроводную отладку» → «Сопряжение», код появится в уведомлении" to running,
                    "Нажмите «Настроить автоматически» и разрешите доступ" to isAssistant,
                )
                steps.forEachIndexed { i, (text, done) ->
                    Text((if (done) "✓ " else "${i + 1}. ") + text, style = MaterialTheme.typography.bodyMedium,
                        color = if (done) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                }
                when {
                    !installed -> PrimaryButton("Установить Shizuku", { runCatching { context.startActivity(access.shizukuDownload().addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } })
                    !running -> PrimaryButton("Открыть Shizuku", { access.openShizuku()?.let { runCatching { context.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } } })
                    else -> PrimaryButton(if (busy) "Настраиваю…" else "Настроить автоматически", {
                        if (!busy) scope.launch {
                            busy = true
                            result = access.setupWithShizuku().message
                            busy = false
                        }
                    }, enabled = !busy)
                }
                result?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary) }
                Text(
                    "Заодно $name включит свои кнопки громкости и работу поверх приложений. Shizuku после этого можно закрыть; " +
                        "после перезагрузки телефона настройки сохраняются.",
                    style = captionStyle(),
                )

                Text("Способ 3 — с компьютера", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 4.dp))
                Text(
                    "Включите «Отладку по USB» (Настройки → О телефоне → 7 раз нажать «Номер сборки» → Для разработчиков), подключите телефон и выполните:",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Surface(shape = androidx.compose.foundation.shape.RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
                    Text(
                        access.adbCommands, style = MaterialTheme.typography.bodySmall.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace),
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                    )
                }
                TextButton(onClick = {
                    val cm = context.getSystemService(android.content.ClipboardManager::class.java)
                    cm?.setPrimaryClip(android.content.ClipData.newPlainText("adb", access.adbCommands))
                    android.widget.Toast.makeText(context, "Команды скопированы", android.widget.Toast.LENGTH_SHORT).show()
                }) { Text("Скопировать команды") }
                Text(
                    "Пока ассистент не выбран, $name всё равно вызывается: слово «$name», кнопки громкости, плитка в шторке, виджет.",
                    style = captionStyle(),
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Готово") } },
    )
}

/** Нова не усыпляется экономией батареи: одно системное окно «Разрешить», без поиска в списке приложений. */
fun isBatteryExempt(context: Context): Boolean =
    context.getSystemService(android.os.PowerManager::class.java)?.isIgnoringBatteryOptimizations(context.packageName) == true

@android.annotation.SuppressLint("BatteryLife")
fun requestBatteryExemption(context: Context) {
    val direct = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    if (runCatching { context.startActivity(direct) }.isSuccess) return
    runCatching { context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

internal class VoiceStyle(val title: String, val subtitle: String, val pitch: Float, val rate: Float)

internal val VOICE_STYLES = listOf(
    VoiceStyle("Обычный", "Как задумано синтезатором", 1.0f, 1.0f),
    VoiceStyle("Мягкий", "Чуть выше и спокойнее", 1.15f, 0.92f),
    VoiceStyle("Бодрый", "Выше и быстрее", 1.2f, 1.15f),
    VoiceStyle("Низкий", "Ниже и размереннее", 0.8f, 0.95f),
    VoiceStyle("Деловой", "Ровно и быстро", 0.95f, 1.2f),
)

