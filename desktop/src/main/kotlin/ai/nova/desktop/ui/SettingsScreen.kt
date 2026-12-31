package ai.nova.desktop.ui

import ai.nova.desktop.assistantGenderValue

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Backup
import androidx.compose.material.icons.rounded.TableChart
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Feedback
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material.icons.rounded.NewReleases
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.automirrored.rounded.PlaylistPlay
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import ai.nova.core.ai.AIConfig
import ai.nova.core.ai.AIProviderFactory
import ai.nova.core.ai.AIProviderType
import ai.nova.core.assistant.Persona
import ai.nova.core.auth.AuthState
import ai.nova.core.backup.BackupCodec
import ai.nova.core.model.Routine
import ai.nova.desktop.AppVersion
import ai.nova.desktop.Autostart
import ai.nova.desktop.DesktopContainer
import ai.nova.desktop.MusicSource
import ai.nova.desktop.GlobalHotkey
import ai.nova.desktop.DesktopSettings
import ai.nova.desktop.UpdateChecker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.system.exitProcess
import java.awt.FileDialog
import java.awt.Frame
import java.io.File
import javax.swing.JFileChooser
import java.time.LocalDate

/** Разделы настроек — слева списком, как в «Параметрах» Windows 11. */
enum class SettingsSection(val title: String, val subtitle: String, val icon: ImageVector) {
    ACCOUNT("Аккаунт", "Связка с телефоном по QR-коду", Icons.Rounded.QrCode2),
    PROFILE("Профиль", "Имя, город, день рождения, размеры", Icons.Rounded.Person),
    VOICE("Голос и речь", "Русский голос Нова, микрофон", Icons.Rounded.RecordVoiceOver),
    AI("AI", "Облачный помощник для свободных вопросов", Icons.Rounded.AutoAwesome),
    REMINDERS("Напоминания и запуск", "Окно поверх программ, звук, автозапуск", Icons.Rounded.NotificationsActive),
    HOTKEYS("Горячие клавиши", "Вызов Нова из любой программы", Icons.Rounded.Keyboard),
    ROUTINES("Сценарии", "Несколько команд одной фразой", Icons.AutoMirrored.Rounded.PlaylistPlay),
    MUSIC("Музыка", "Своя папка, Звук или Яндекс Музыка", Icons.Rounded.LibraryMusic),
    GOOGLE("Google", "Таблица с записями, как на телефоне", Icons.Rounded.TableChart),
    APPEARANCE("Оформление", "Тема и цвет", Icons.Rounded.Palette),
    BACKUP("Резервная копия", "Перенос с телефона и обратно", Icons.Rounded.Backup),
    ABILITIES("Что умеет Нова", "Команды и примеры", Icons.Rounded.Lightbulb),
    ABOUT("О программе", "Версия, обновления, журнал", Icons.Rounded.Info),
}

@Composable
fun SettingsScreen(c: DesktopContainer, initial: SettingsSection = SettingsSection.PROFILE) {
    val p = palette
    val s by c.settings.state.collectAsState()
    var section by remember(initial) { mutableStateOf(initial) }
    Column(Modifier.fillMaxSize()) {
        // Разделы — чипами сверху, как вкладки-переключатели на телефоне.
        Column(Modifier.widthIn(max = 900.dp).fillMaxWidth().align(Alignment.CenterHorizontally).padding(horizontal = NovaSpace.screen, vertical = NovaSpace.l)) {
            Text("Настройки", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(start = NovaSpace.xs))
            androidx.compose.foundation.layout.FlowRow(
                Modifier.fillMaxWidth().padding(top = NovaSpace.m),
                horizontalArrangement = Arrangement.spacedBy(NovaSpace.s, Alignment.Start),
                verticalArrangement = Arrangement.spacedBy(NovaSpace.s),
            ) {
                // Google живёт внутри «Аккаунта»: это часть связки сервисов, а не отдельный раздел.
                SettingsSection.entries.filter { it != SettingsSection.GOOGLE }
                    .forEach { item -> SectionChip(item, item == section) { section = item } }
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            LazyColumn(
                Modifier.widthIn(max = 780.dp).fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 32.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                item(key = "title-${section.name}") { PageHeader(section.title, section.subtitle) }
                when (section) {
                    SettingsSection.ACCOUNT -> {
                        item { AccountSection(c) }
                        // Таблица и календарь — рядом с аккаунтом: раньше это был отдельный раздел-дубль.
                        item { GoogleSection(c, s) }
                    }
                    SettingsSection.PROFILE -> item { ProfileSection(c, s) }
                    SettingsSection.VOICE -> item { VoiceSection(c, s) }
                    SettingsSection.AI -> {
                        item { AiSection(c, s) }
                        item { LocalAiSection(c, s) }
                    }
                    SettingsSection.REMINDERS -> item { RemindersSection(c, s) }
                    SettingsSection.HOTKEYS -> item { HotkeysSection(c, s) }
                    SettingsSection.ROUTINES -> item { RoutinesSection(c, s) }
                    SettingsSection.MUSIC -> item { MusicSection(c, s) }
                    // Прямой заход в «Google» (например, по старой ссылке) показывает тот же «Аккаунт».
                    SettingsSection.GOOGLE -> {
                        item { AccountSection(c) }
                        item { GoogleSection(c, s) }
                    }
                    SettingsSection.APPEARANCE -> item { AppearanceSection(c, s) }
                    SettingsSection.BACKUP -> item { BackupSection(c, s) }
                    SettingsSection.ABILITIES -> item { AbilitiesSection(s) }
                    SettingsSection.ABOUT -> item { AboutSection(c, s) }
                }
            }
        }
    }
}

@Composable
private fun SectionChip(item: SettingsSection, selected: Boolean, onClick: () -> Unit) {
    val p = palette
    val src = remember { MutableInteractionSource() }
    val hovered by src.collectIsHoveredAsState()
    Row(
        Modifier.clip(RoundedCornerShape(NovaRadius.field))
            .background(
                when {
                    selected -> p.accent.copy(alpha = if (p.dark) 0.20f else 0.12f)
                    hovered -> p.surfaceHigh
                    else -> p.surface
                },
            )
            .border(1.dp, if (selected) Color.Transparent else p.outline, RoundedCornerShape(NovaRadius.field))
            .hoverable(src).clickable(onClick = onClick).padding(horizontal = NovaSpace.m, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(item.icon, null, tint = if (selected) p.accent else p.muted, modifier = Modifier.size(16.dp))
        Text(
            item.title, style = MaterialTheme.typography.labelLarge.copy(color = if (selected) p.accent else p.text),
            modifier = Modifier.padding(start = 6.dp), maxLines = 1,
        )
    }
}

/** Строка настройки с переключателем — короче, чем ToggleRow, для групп. */
@Composable
internal fun Hint(text: String, modifier: Modifier = Modifier) =
    Text(text, style = MaterialTheme.typography.bodySmall, modifier = modifier.padding(top = 8.dp))

@Composable
internal fun Banner(ok: Boolean, text: String) {
    val p = palette
    Row(
        Modifier.padding(top = 14.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp)).background((if (ok) p.success else p.danger).copy(alpha = 0.1f)).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(if (ok) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline, null, tint = if (ok) p.success else p.danger, modifier = Modifier.size(18.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(start = 10.dp))
    }
}

// ---------------------------------------------------------------- Горячие клавиши

/**
 * Сочетания задаются строкой: «Ctrl+Alt+Space». Состояние регистрации показываем честно —
 * если сочетание заняла другая программа, человек увидит это здесь, а не будет гадать.
 */
@Composable
private fun HotkeysSection(c: DesktopContainer, s: DesktopSettings.Values) {
    val state = GlobalHotkey.lastState
    val problem = GlobalHotkey.lastProblem
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Panel {
            SectionLabel("Из любой программы")
            HotkeyField(
                "Быстрый вопрос",
                s.hotkeyAsk,
                { v -> c.settings.update { it.copy(hotkeyAsk = v.take(40)) } },
                hint = "Нажали на поле — нажмите сочетание и подтвердите. По умолчанию Ctrl+Alt+Space.",
                onCaptureChange = { recording -> if (recording) GlobalHotkey.pause() else GlobalHotkey.resume() },
            )
            Spacer(Modifier.height(12.dp))
            HotkeyField(
                "Диктовка в активное окно",
                s.hotkeyDictate,
                { v -> c.settings.update { it.copy(hotkeyDictate = v.take(40)) } },
                hint = "По умолчанию Ctrl+Alt+D. Запишите сочетание так же — нажатием.",
                onCaptureChange = { recording -> if (recording) GlobalHotkey.pause() else GlobalHotkey.resume() },
            )
            when (state) {
                GlobalHotkey.State.ON -> Hint("Сочетания включены — Нова отвечает, даже когда свёрнута в трей.")
                GlobalHotkey.State.PARTIAL, GlobalHotkey.State.FAILED ->
                    Text(
                        problem ?: "Сочетания не включились. Смените их на другие — например, с Shift.",
                        style = MaterialTheme.typography.bodySmall.copy(color = palette.danger),
                        modifier = Modifier.padding(top = 8.dp),
                    )
                GlobalHotkey.State.UNSUPPORTED ->
                    Hint("Глобальные сочетания есть в версии для Windows. Здесь те же действия — в меню значка на панели задач.")
                GlobalHotkey.State.IDLE -> Hint("Сочетания включатся при следующем запуске Нова.")
            }
            Hint(
                "Сочетание записывается нажатием: нажмите на поле, зажмите Ctrl, Alt или Win и нажмите клавишу, " +
                    "потом «Сохранить». Нужен хотя бы Ctrl, Alt или Win — иначе сочетание перехватит обычный ввод. " +
                    "Пока идёт запись, глобальные сочетания отпускаются, поэтому можно записать даже то, что уже занято.",
            )
        }
    }
}

// ---------------------------------------------------------------- Профиль

@Composable
private fun ProfileSection(c: DesktopContainer, s: DesktopSettings.Values) {
    // Как на телефоне: пресет «Нова» — женские голоса, «Соло» — мужские. Своё имя род не меняет.
    fun setName(raw: String) {
        val name = raw.take(30)
        val gender = when {
            name.equals("Соло", ignoreCase = true) -> ai.nova.core.nlp.Gender.MASCULINE
            name.equals("Нова", ignoreCase = true) -> ai.nova.core.nlp.Gender.FEMININE
            else -> s.assistantGenderValue
        }
        val allowed = c.voice.nova.forGender(gender)
        val voice = if (allowed.any { it.id == s.novaVoice }) s.novaVoice else c.voice.nova.defaultFor(gender).id
        c.settings.update { it.copy(assistantName = name, assistantGender = gender.wire, novaVoice = voice) }
    }
    val activePreset = if (s.assistantGenderValue.isMasculine) "Соло" else "Нова"
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Panel {
            SectionLabel("Ассистент")
            Field(s.assistantName, ::setName, "Имя ассистента", "Нова")
            FlowChips(listOf("Нова", "Соло").map { it to it }, activePreset, ::setName, Modifier.padding(top = 10.dp))
            Hint("«Нова» — только женские голоса, «Соло» — только мужские. Если поменять имя, род голосов сохранится.")
        }
        Panel {
            SectionLabel("Обо мне")
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Field(s.userName, { v -> c.settings.update { it.copy(userName = v.take(40)) } }, "Как вас называть", "Например, Аня", modifier = Modifier.weight(1f))
                Field(s.city, { v -> c.settings.update { it.copy(city = v.take(60)) } }, "Город для погоды", "Например, Казань", modifier = Modifier.weight(1f))
            }
            Text(
                "Пол — чтобы обращаться в вашем роде",
                style = MaterialTheme.typography.labelMedium.copy(color = palette.muted),
                modifier = Modifier.padding(top = 12.dp, bottom = 6.dp),
            )
            FlowChips(
                ai.nova.core.nlp.Gender.entries.filter { it != ai.nova.core.nlp.Gender.NEUTRAL }.map { it.wire to it.label.replaceFirstChar { ch -> ch.uppercase() } },
                s.gender,
                { v -> c.settings.update { it.copy(gender = if (s.gender == v) "" else v) } },
            )
            val birthday = ai.nova.core.personal.Birthday.fromIso(s.birthday)
            val today = LocalDate.now()
            var birthdayText by remember(s.birthday) { androidx.compose.runtime.mutableStateOf(birthday?.text().orEmpty()) }
            var ageText by remember(s.birthday, s.ageYears) {
                androidx.compose.runtime.mutableStateOf(s.ageYears.takeIf { a -> a > 0 }?.toString().orEmpty())
            }
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp), modifier = Modifier.padding(top = 12.dp)) {
                Field(
                    birthdayText,
                    { v ->
                        birthdayText = v
                        val typed = v.trim()
                        if (typed.isEmpty()) c.settings.update { it.copy(birthday = "") }
                        else ai.nova.core.personal.Birthday.parse(typed)?.let { b -> c.settings.update { it.copy(birthday = b.iso(), ageYears = 0) } }
                    },
                    "День рождения",
                    "Например: 5 мая 1990",
                    modifier = Modifier.weight(1f),
                )
                Field(
                    if (birthday != null) "" else ageText,
                    { v ->
                        if (birthday == null) {
                            ageText = v.filter { it.isDigit() }.take(3)
                            ageText.toIntOrNull()?.takeIf { it in 1..120 }?.let { years ->
                                c.settings.update { it.copy(ageYears = years) }
                            }
                            if (ageText.isEmpty()) c.settings.update { it.copy(ageYears = 0) }
                        }
                    },
                    "Возраст",
                    if (birthday != null) "Считается из даты" else "Например: 35",
                    modifier = Modifier.weight(1f),
                )
            }
            val age = c.profile().age(today)
            if (age != null) Text(
                "Сейчас $age ${ai.nova.core.assistant.RuFormat.count(age, "год", "года", "лет")}.",
                style = MaterialTheme.typography.labelSmall.copy(color = palette.muted),
                modifier = Modifier.padding(top = 6.dp),
            )
            Hint("Можно и голосом: «называй меня Лёша», «я живу в Казани», «мой день рождения 5 мая 1990», «я мужчина».")
            Hint("Эти данные Нова берёт из профиля, а не из памяти: одна запись — никаких дублей.")
        }
        Panel {
            SectionLabel("Размеры для покупок")
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Field(s.shoeSize, { v -> c.settings.update { it.copy(shoeSize = v.trim().take(8)) } }, "Обувь", "42 или 42,5", modifier = Modifier.weight(1f))
                Field(s.topSize, { v -> c.settings.update { it.copy(topSize = v.trim().take(8)) } }, "Верх одежды", "S, M, L или 48", modifier = Modifier.weight(1f))
                Field(s.bottomSize, { v -> c.settings.update { it.copy(bottomSize = v.trim().take(8)) } }, "Низ одежды", "46 или M", modifier = Modifier.weight(1f))
            }
            Hint("Нужны, когда просите «найди кеды» или «найди джинсы»: Нова подставит ваш размер и не спросит его снова. Размеры приезжают и с телефона — профиль общий.")
        }
        Panel {
            SectionLabel("Характер")
            val gender = s.assistantGenderValue
            val chosen = Persona.of(s.persona)
            Segmented(Persona.entries.map { it.wire to it.titleFor(gender) }, s.persona, { v -> c.settings.update { it.copy(persona = v) } })
            Hint(chosen.hintFor(gender).replaceFirstChar { it.uppercase() } + ".")
            // Пример сразу показывает разницу: «деловой» и «шутливый» звучат по-разному на одном и том же деле.
            Hint("Так это звучит: «" + chosen.sampleFor(gender) + "»")
        }
    }
}

// ---------------------------------------------------------------- Напоминания и запуск

@Composable
private fun RemindersSection(c: DesktopContainer, s: DesktopSettings.Values) {
    val scope = rememberCoroutineScope()
    var autostart by remember { mutableStateOf(Autostart.isEnabled()) }
    var message by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Panel {
            SectionLabel("Как приходят напоминания")
            ToggleRow(
                "Окно поверх всех программ", "Карточка в углу экрана с кнопками «Готово», «+10 мин», «Завтра» — даже если уведомления Windows выключены",
                s.reminderPopup,
            ) { v -> c.settings.update { it.copy(reminderPopup = v) } }
            ToggleRow("Звуковой сигнал", "Короткая мелодия, когда приходит напоминание", s.reminderSound) { v -> c.settings.update { it.copy(reminderSound = v) } }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 10.dp)) {
                GhostButton("Показать пример", { c.alerts.show("Напоминание", "Так выглядит напоминание ${s.assistantName}", null, routine = false) }, icon = Icons.Rounded.NotificationsActive)
                GhostButton("Напомнить через минуту", {
                    scope.launch {
                        c.store.reminders.create("Проверка: напоминания работают", c.time.now().plusSeconds(60), null, c.time.zone().id)
                        message = true to "Через минуту придёт проверочное напоминание."
                    }
                })
            }
            message?.let { (ok, text) -> Banner(ok, text) }
        }
        Panel {
            SectionLabel("Запуск")
            if (Autostart.supported) {
                ToggleRow(
                    "Запускать вместе с Windows",
                    "${s.assistantName} тихо стартует в трее при входе — напоминания приходят, даже если вы её не открывали",
                    autostart,
                ) { v -> if (Autostart.set(v)) autostart = v else message = false to "Не получилось изменить автозапуск. Подробности — в журнале." }
            } else {
                Text("Автозапуск доступен в установленной программе (из установщика).", style = MaterialTheme.typography.bodyMedium)
            }
            Hint("Напоминания приходят, пока ${s.assistantName} запущена. Закрытие окна крестиком оставляет её в трее; полностью выйти — правой кнопкой по значку → «Выход».")
        }
    }
}

// ---------------------------------------------------------------- Сценарии

private val ROUTINE_TEMPLATES = listOf(
    "Доброе утро" to listOf("что у меня на сегодня", "какая погода"),
    "Начинаю работу" to listOf("какие задачи на сегодня", "что у меня на сегодня"),
    "Итоги дня" to listOf("итоги дня"),
    "Что купить" to listOf("что купить"),
)

@Composable
private fun RoutinesSection(c: DesktopContainer, s: DesktopSettings.Values) {
    val scope = rememberCoroutineScope()
    val routines by remember { c.store.routines.observe() }.collectAsState(emptyList())
    var trigger by remember { mutableStateOf("") }
    var commands by remember { mutableStateOf("") }
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Panel {
            SectionLabel("Мои сценарии")
            if (routines.isEmpty()) Text(
                "Сценарий — несколько команд одной фразой. Скажите в чате: «когда я говорю „доброе утро“ — расскажи план на день и погоду». Или добавьте ниже.",
                style = MaterialTheme.typography.bodyMedium.copy(color = palette.muted),
            )
            routines.forEachIndexed { i, r ->
                if (i > 0) Divider(Modifier.padding(vertical = 2.dp))
                ListRow("«${r.trigger}»", r.commands.joinToString(" · "), trailing = {
                    IconCircle(Icons.Rounded.Close, "Удалить сценарий", { scope.launch { c.store.routines.delete(r.id) } }, size = 28.dp)
                })
            }
            val missing = ROUTINE_TEMPLATES.filter { t -> routines.none { Routine.normalize(it.trigger) == Routine.normalize(t.first) } }
            if (missing.isNotEmpty()) {
                Text("Готовые", style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 14.dp, bottom = 6.dp))
                FlowChips(missing.map { it.first to "+ ${it.first}" }, "", { name ->
                    missing.firstOrNull { it.first == name }?.let { (t, cmds) -> scope.launch { c.store.routines.save(t, cmds) } }
                })
            }
        }
        Panel {
            SectionLabel("Новый сценарий")
            Field(trigger, { trigger = it }, "Фраза", "Например: я дома")
            Field(commands, { commands = it }, "Что сделать — команды через запятую или с новой строки", "что у меня на сегодня, какая погода", lines = 3, modifier = Modifier.padding(top = 12.dp))
            val list = commands.split(',', '\n', ';').map { it.trim() }.filter { it.isNotEmpty() }
            Row(Modifier.padding(top = 14.dp)) {
                AccentButton("Сохранить сценарий", {
                    scope.launch { c.store.routines.save(trigger.trim(), list); trigger = ""; commands = "" }
                }, enabled = trigger.isNotBlank() && list.isNotEmpty())
            }
            Hint("Потом просто скажите или напишите фразу — ${s.assistantName} выполнит команды по очереди. Можно и по времени: «каждый день в 8 утра выполняй доброе утро».")
        }
        Panel {
            SectionLabel("Итоги недели")
            Text(
                "Что рассказывать в итогах — на главном экране и по просьбе «итоги недели». Снимайте галочки с того, что не нужно.",
                style = MaterialTheme.typography.bodyMedium,
            )
            val picked = ai.nova.core.review.ReviewSection.parse(s.reviewSections)
            Column(Modifier.padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                ai.nova.core.review.ReviewSection.entries.forEach { section ->
                    val on = section in picked
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable {
                            val next = if (on) picked - section else picked + section
                            // Пустой набор вернул бы «всё»: не даём выключить последний раздел.
                            if (next.isNotEmpty()) c.settings.update { v -> v.copy(reviewSections = ai.nova.core.review.ReviewSection.encode(next)) }
                        }.padding(vertical = 6.dp, horizontal = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            Modifier.size(20.dp).clip(CircleShape)
                                .background(if (on) palette.accent else palette.surfaceHigh)
                                .then(if (on) Modifier else Modifier.border(1.dp, palette.outline, CircleShape)),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (on) Icon(Icons.Rounded.Check, null, tint = palette.onAccent, modifier = Modifier.size(14.dp))
                        }
                        Column(Modifier.padding(start = 10.dp)) {
                            Text(section.title, style = MaterialTheme.typography.bodyMedium)
                            Text(section.hint, style = MaterialTheme.typography.labelSmall.copy(color = palette.muted))
                        }
                    }
                }
            }
            Hint("Последняя строка — короткое пожелание — остаётся всегда.")
        }
    }
}

// ---------------------------------------------------------------- Музыка

@Composable
private fun MusicSection(c: DesktopContainer, s: DesktopSettings.Values) {
    val p = palette
    val source = MusicSource.of(s.musicSource)
    val folder = if (s.musicFolder.isBlank()) File(System.getProperty("user.home"), "Music") else File(s.musicFolder)
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Panel {
            SectionLabel("Откуда играть")
            Segmented(
                MusicSource.entries.map { it.id to it.title },
                source.id,
                { id -> c.settings.update { it.copy(musicSource = id) } },
            )
            Text(source.hint, style = MaterialTheme.typography.bodySmall, color = p.muted, modifier = Modifier.padding(top = 8.dp))
            if (source == MusicSource.ZVUK || source == MusicSource.YANDEX) {
                Text(
                    "Сервис откроется в браузере, где вы уже вошли в аккаунт: плейлисты и любимое — оттуда. " +
                        "Вход в аккаунт делает сам сайт, пароль Нова не спрашивает и не хранит.",
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
        }
        Panel {
            SectionLabel("Папка с музыкой")
            Text(
                if (s.musicFolder.isBlank()) "Сейчас: системная «Музыка» — ${folder.path}" else "Сейчас: ${folder.path}",
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                "Вложенные папки учитываются: можно разложить по исполнителям и альбомам — Нова найдёт трек внутри. " +
                    "Файлы открываются плеером по умолчанию, как двойным щелчком в проводнике.",
                style = MaterialTheme.typography.bodySmall,
                color = p.muted,
                modifier = Modifier.padding(top = 6.dp),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 12.dp)) {
                GhostButton("Выбрать папку", {
                    val dialog = JFileChooser(folder).apply {
                        fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
                        dialogTitle = "Папка с музыкой"
                    }
                    if (dialog.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
                        dialog.selectedFile?.let { dir -> c.settings.update { it.copy(musicFolder = dir.path) } }
                    }
                })
                if (s.musicFolder.isNotBlank()) {
                    GhostButton("Системная папка", { c.settings.update { it.copy(musicFolder = "") } })
                }
            }
            Hint(
                "Скажите: «включи мою музыку» — открою источник, «включи песню Кино — группа крови» — найду трек " +
                    "в папке или на сервисе.",
            )
        }
        Panel {
            SectionLabel("Где искать видео")
            val ask = "ask"
            Segmented(
                listOf(ask to "Спрашивать") + ai.nova.core.assistant.VideoPlatform.entries.map { it.id to it.title },
                s.videoPlatform.ifBlank { ask },
                { id -> c.settings.update { it.copy(videoPlatform = if (id == ask) "" else id) } },
            )
            Hint(
                "Выберите площадку — Нова не будет переспрашивать. «Спрашивать»: один раз уточнит и запомнит ответ. " +
                    "Сказать иначе можно всегда: «найди видео в рутубе про рыбалку».",
            )
        }
    }
}

@Composable
private fun AppearanceSection(c: DesktopContainer, s: DesktopSettings.Values) {
    val p = palette
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Panel {
            SectionLabel("Тема")
            Segmented(listOf<Pair<Boolean?, String>>(null to "Авто по теме", false to "Светлая", true to "Тёмная"), s.darkTheme, { v -> c.settings.update { it.copy(darkTheme = v) } })
        }
        Panel {
            SectionLabel("Значок на рабочем столе")
            ToggleRow("Показывать значок", "Сфера поверх всех окон: нажал — поговорил, не открывая программу", s.widgetOn) { v ->
                c.settings.update { it.copy(widgetOn = v) }
            }
            Divider(Modifier.padding(vertical = 12.dp))
            Text("Размер", style = MaterialTheme.typography.labelMedium)
            Segmented(
                listOf(140 to "Маленький", 176 to "Обычный", 240 to "Крупный"),
                listOf(140, 176, 240).minByOrNull { kotlin.math.abs(it - s.widgetSize) }!!,
                { v -> c.settings.update { it.copy(widgetSize = v) } },
                Modifier.padding(top = 8.dp),
            )
            Text(
                "Размер меняется и перетаскиванием края значка, и правым щелчком по нему.",
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.padding(top = 6.dp),
            )
            Divider(Modifier.padding(vertical = 12.dp))
            ToggleRow(
                "Мягкий фон под сферой",
                "По умолчанию фона нет: на рабочем столе виден только орб. Включите, если сфера теряется на светлых обоях",
                s.widgetBackdrop,
            ) { v -> c.settings.update { it.copy(widgetBackdrop = v) } }
        }
        Panel {
            SectionLabel("Фон из своих фото")
            ToggleRow(
                "Фон темы",
                "Рисунок выбранной темы — такой же, как в мобильном приложении",
                s.themeBackground,
            ) { v -> c.settings.update { it.copy(themeBackground = v) } }
            Divider(Modifier.padding(vertical = 12.dp))
            val photo = s.backgroundPhoto
            Text(
                if (photo.isBlank() || s.themeBackground) "Сейчас — фон выбранной темы. Своё фото можно поставить ниже: оно заменит рисунок." else "Сейчас: ${File(photo).name}",
                style = MaterialTheme.typography.bodyMedium,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 12.dp)) {
                AccentButton("Выбрать фото", {
                    val dialog = JFileChooser(File(System.getProperty("user.home"), "Pictures")).apply {
                        dialogTitle = "Фото для фона"
                        fileFilter = javax.swing.filechooser.FileNameExtensionFilter(
                            "Изображения", "jpg", "jpeg", "png", "webp", "gif", "bmp",
                        )
                    }
                    if (dialog.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
                        dialog.selectedFile?.let { f -> c.settings.update { it.copy(backgroundPhoto = f.path, themeBackground = false) } }
                    }
                })
                if (photo.isNotBlank()) {
                    GhostButton("Без фото", { c.settings.update { it.copy(backgroundPhoto = "", themeBackground = true) } }, danger = true)
                }
            }
            Hint("Подменяется только фон: карточки, текст и кнопки остаются как были, поэтому фото не спорит с интерфейсом.")
        }
        Panel {
            SectionLabel("Стиль ${s.assistantName}")
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Accent.entries.forEach { a ->
                    val selected = Accent.of(s.accent) == a
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(NovaRadius.card))
                            .background(if (selected) p.accent.copy(alpha = 0.12f) else Color.Transparent)
                            .border(1.dp, if (selected) p.accent.copy(alpha = 0.55f) else p.outline, RoundedCornerShape(NovaRadius.card))
                            .clickable { c.settings.update { it.copy(accent = a.id) } }
                            .padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            Modifier.size(width = 64.dp, height = 42.dp).clip(RoundedCornerShape(12.dp))
                                .background(
                                    Brush.linearGradient(
                                        listOf(
                                            Color(if (p.dark) a.bgDark else a.bgLight),
                                            Color(if (p.dark) a.dark else a.light),
                                            Color(a.glow),
                                        ),
                                    ),
                                ),
                        )
                        Column(Modifier.weight(1f).padding(start = 12.dp)) {
                            Text(a.title, style = MaterialTheme.typography.titleSmall)
                            Text(
                                a.subtitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = p.muted,
                                maxLines = 2,
                                modifier = Modifier.padding(top = 2.dp),
                            )
                        }
                        if (selected) Icon(Icons.Rounded.Check, "Выбрано", tint = p.accent, modifier = Modifier.size(20.dp))
                    }
                }
            }
            Hint("Семь характеров Нова меняют фон, стекло, карточки и свечение — как на телефоне. «Как в системе», «Светлая» и «Тёмная» переключают светлоту.")
        }
    }
}

// ---------------------------------------------------------------- Резервная копия

@Composable
private fun BackupSection(c: DesktopContainer, s: DesktopSettings.Values) {
    val scope = rememberCoroutineScope()
    var password by remember { mutableStateOf("") }
    var repeat by remember { mutableStateOf("") }
    var includeChat by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    val validNew = password.length >= BackupCodec.MIN_PASSWORD && password == repeat
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Panel {
            Text(
                "Копия — один файл, зашифрованный вашим паролем. Тот же формат, что на телефоне: сделайте копию в телефоне (Настройки → Резервная копия) " +
                    "и восстановите её здесь — заметки, задачи, напоминания, траты и память появятся на компьютере. И наоборот.",
                style = MaterialTheme.typography.bodyMedium,
            )
            Field(password, { password = it }, "Пароль копии", "Не меньше ${BackupCodec.MIN_PASSWORD} знаков", secret = true, modifier = Modifier.padding(top = 14.dp))
            Field(repeat, { repeat = it }, "Повторите пароль (для новой копии)", "", secret = true, modifier = Modifier.padding(top = 12.dp))
            if (repeat.isNotEmpty() && repeat != password) Hint("Пароли не совпадают")
            ToggleRow("Включить переписку с ${s.assistantName}", "История чата тоже попадёт в файл", includeChat) { includeChat = it }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 10.dp)) {
                AccentButton(if (busy) "Подождите…" else "Сохранить в файл", {
                    val file = chooseFile(save = true, "nova-${LocalDate.now()}.${BackupCodec.EXTENSION}") ?: return@AccentButton
                    busy = true; message = null
                    scope.launch {
                        message = runCatching {
                            withContext(Dispatchers.IO) { file.writeBytes(c.backup.export(password.toCharArray(), includeChat)) }
                        }.fold(
                            { true to "Готово: ${file.name}. Храните файл там, где он переживёт компьютер (облако, флешка). Пароль не потеряйте." },
                            { false to "Не удалось сохранить: ${it.message ?: it::class.simpleName}" },
                        )
                        busy = false
                    }
                }, enabled = validNew && !busy, icon = Icons.Rounded.Backup)
                GhostButton("Восстановить из файла", {
                    val file = chooseFile(save = false, null) ?: return@GhostButton
                    busy = true; message = null
                    scope.launch {
                        message = try {
                            val report = withContext(Dispatchers.IO) {
                                if (file.length() > 60L * 1024 * 1024) error("файл слишком большой")
                                c.backup.restore(file.readBytes(), password.toCharArray())
                            }
                            val skipped = if (report.skippedNewerLocal > 0) " Пропущено ${report.skippedNewerLocal}: здесь уже есть более новые версии." else ""
                            true to "Восстановлено записей: ${report.total}.$skipped"
                        } catch (e: BackupCodec.BackupException) {
                            false to (e.message ?: "Не удалось восстановить.")
                        } catch (e: Exception) {
                            false to "Не удалось восстановить: ${e.message ?: e::class.simpleName}"
                        }
                        busy = false
                    }
                }, enabled = password.length >= BackupCodec.MIN_PASSWORD && !busy, icon = Icons.Rounded.FolderOpen)
            }
            message?.let { (ok, text) -> Banner(ok, text) }
            Hint("Восстановление не стирает данные: запись из копии берётся, только если она новее той, что уже есть. API-ключи в копию не входят никогда.")
        }
    }
}

/** Системное окно выбора файла Windows. null — пользователь отменил. */
private fun chooseFile(save: Boolean, suggested: String?): File? {
    val dialog = FileDialog(null as Frame?, if (save) "Сохранить копию" else "Открыть копию", if (save) FileDialog.SAVE else FileDialog.LOAD)
    if (suggested != null) dialog.file = suggested
    if (!save) dialog.setFilenameFilter { _, name -> name.endsWith(".${BackupCodec.EXTENSION}") }
    dialog.isVisible = true
    val name = dialog.file ?: return null
    val f = File(dialog.directory, name)
    return if (save && !f.name.endsWith(".${BackupCodec.EXTENSION}")) File(f.path + ".${BackupCodec.EXTENSION}") else f
}

// ---------------------------------------------------------------- Что умеет

private val ABILITIES = listOf(
    "Расходы и доходы" to "«Потратила 850 на продукты», «зарплата пришла 80000», «сколько я потратила на кафе в этом месяце», «на что больше всего трачу»",
    "Задачи и списки" to "«Нужно сходить в зал в понедельник», «отметь задачу купить хлеб выполненной», «какие задачи на сегодня»",
    "Напоминания и таймеры" to "«Напомни через час выпить воды», «каждый понедельник в 9 напоминай про планёрку», «таймер на 5 минут». Повторы любые: «раз в 10 дней полить цветы», «каждый год 5 мая день рождения Маши». Если время не названо, Нова спросит день и час, а не поставит наугад",
    "Заметки, идеи, память" to "«Запиши заметку…», «у меня идея…», «добавь к идее…», «запомни, что я не ем сладкое», «найди всё про отпуск». В «Записях» есть массовое выделение и удаление",
    "Покупки на площадках" to "«Найди часы Samsung не дороже 5000» — Нова ищет в каталогах и в интернете и показывает список со ссылками; «следи за часами Samsung до 5000» — проверяет новинки каждый день, найденное — в «Планы → Отслеживания»; «что отслеживаешь», «перестань следить». В корзину и оплату Нова не лезет — только находит",
    "Список покупок" to "«Добавь в покупки молоко, хлеб и яйца», «что купить?», «купила молоко», «убери купленное»",
    "Долги, накопления, сроки" to "«Саша должен мне 500», «отложил 2000 на ремонт», «гарантия на телефон до 5 мая», «у Маши день рождения 12 октября»",
    "Здоровье и привычки" to "«Давление 120 на 80», «вес 68», «спала 7 часов», «выпила стакан воды», «какое у меня давление за неделю». Шаги и сон приезжают с телефона — графики в разделе «Здоровье»",
    "Профиль" to "«Называй меня Лёша», «я живу в Казани», «мой день рождения 5 мая 1990». Имя, город, день рождения и размеры одежды живут в профиле и приезжают на все устройства — в памяти они не дублируются. Размеры обуви, верха и низа — в настройках профиля или прямо в просьбе: «найди кроссовки 42 размера» — запомню",
    "Сценарии" to "«Когда я говорю „доброе утро“ — расскажи план и погоду», потом просто «доброе утро». В «Итогах недели» выбирается, что в них слышать",
    "Даты словами" to "«2 дня назад потратила 500 на такси», «в прошлую пятницу», «через 3 недели», «через час двадцать»",
    "Компьютер" to "«Открой калькулятор», «открой телеграм» (любая программа из меню «Пуск»), «открой загрузки», «сделай скриншот», «заблокируй компьютер», «сделай громче», «выключи звук», «пауза», «следующий трек», «какой заряд», «яркость 50», «открой настройки Wi-Fi»",
    "Интернет и файлы" to "«Открой youtube.com», «найди в интернете рецепт плова», «маршрут до вокзала», «включи музыку» — в браузере; «выгрузи траты в таблицу» — в «Загрузки»",
    "Музыка" to "«Включи музыку», «поставь на паузу», «следующий трек». Источник — в настройках: своя папка на компьютере (с вложенными), Звук или Яндекс Музыка в браузере, где вы уже вошли",
    "Будильник, помодоро, отдых" to "«Разбуди меня в 7», «будильник по будням в 8», «помодоро», «хватит работать», «давай подышим», «медитация на 5 минут»",
    "Задачи со временем" to "«Созвон сегодня в 19:00» — в 19:00 придёт напоминание. Выполнили раньше — напоминания не будет",
    "Быстрые ответы" to "Время и дата, время в других городах, сколько дней до даты, калькулятор и проценты, перевод единиц, монетка и кубик",
    "Игры и сказки" to "«Давай в города», «загадай число», «загадай загадку», «расскажи сказку про колобка»",
    "С интернетом" to "Погода, курсы валют, новости, справка из Википедии",
    "Google Таблица и календарь" to "«Выгрузи траты в таблицу», записи дублируются в лист «Нова» — как на телефоне. Включение и ссылка — в настройках, раздел «Google»",
    "Телефон рядом" to "«Найди телефон» — аппарат в другом конце квартиры зазвонит и мигнёт экраном. Работает через аккаунт: телефон и компьютер связаны по QR-коду в разделе «Аккаунт»",
    "Голос и диктовка" to "«Нова, …» без нажатия, ответы голосом, диктовка в любое окно по горячей клавише — текст печатается туда, где стоит курсор. Горячие клавиши задаются в настройках: нажмите на поле и введите сочетание",
    "Без интернета" to "Распознавание речи и локальные модели работают на компьютере: можно скачать модель в настройках AI и говорить с Новой без сети",
    "С AI" to "Любые вопросы, тексты и письма, планы и анализ трат, перевод, свободная речь — подключите AI в настройках",
)

@Composable
private fun AbilitiesSection(s: DesktopSettings.Values) {
    Panel {
        ABILITIES.forEachIndexed { i, (title, examples) ->
            if (i > 0) Divider(Modifier.padding(vertical = 4.dp))
            Column(Modifier.padding(vertical = 6.dp)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                Text(examples, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 3.dp))
            }
        }
        Hint(
            "Говорите или пишите ${s.assistantName} своими словами — команды понимаются и без AI, прямо на компьютере. " +
                "Звонки, SMS, фонарик и прочее телефонное работают только на телефоне.",
        )
        Hint(
            "Что видно и без команд: на главном экране — часы и нагрузка (процессор и память), в «Здоровье» — " +
                "графики шагов и сна с телефона, в «Планах» — календарь на месяц, в «Записях» — массовое выделение, " +
                "на рабочем столе — виджет Нова (правый клик: настройки, размер и фон).",
        )
    }
}

// ---------------------------------------------------------------- О программе

@Composable
private fun AboutSection(c: DesktopContainer, s: DesktopSettings.Values) {
    val scope = rememberCoroutineScope()
    val update by c.updates.state.collectAsState()
    var whatsNew by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Panel {
            SectionLabel("Обновления")
            Text("${s.assistantName} для Windows · версия ${AppVersion.full}", style = MaterialTheme.typography.bodyMedium)
            // Старая копия Nova (другая установка) живёт отдельно и продолжает предлагать обновление:
            // путь к программе сразу показывает, что запущено на самом деле.
            if (AppVersion.path.isNotBlank()) {
                Text("Программа: ${AppVersion.path}", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 2.dp))
            }
            Text(
                when (val u = update) {
                    UpdateChecker.State.Idle -> "Проверяю обновления раз в день при запуске."
                    UpdateChecker.State.Checking -> "Проверяю…"
                    UpdateChecker.State.UpToDate -> "Установлена последняя версия."
                    is UpdateChecker.State.Available -> "Вышла версия ${u.version}. Нажмите «Обновить» — сама скачает, поставит поверх и перезапустится. Записи и настройки сохранятся."
                    is UpdateChecker.State.Downloading -> "Скачиваю обновление ${u.version}: ${(u.progress * 100).toInt()}%"
                    is UpdateChecker.State.Installing -> "Устанавливаю ${u.version}. Нова закроется и откроется уже обновлённой."
                    is UpdateChecker.State.Failed -> u.message
                },
                style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp),
            )
            // Контрольная сумма сборки: меняется в каждом релизе. Именно её сверяют с SHA256SUMS.txt из релиза.
            val code = remember { ai.nova.desktop.DesktopInstaller.codeDigest() }
            if (code != null) {
                Text(
                    "Контрольная сумма сборки (SHA-256 файла ${code.second}): ${code.first}",
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
            if (update is UpdateChecker.State.Available) {
                Text(
                    "Если после установки версия наверху не изменилась — запущена другая копия Нова. " +
                        "Откройте «Программы и компоненты», удалите старую Nova и запустите новую с ярлыка.",
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 12.dp)) {
                (update as? UpdateChecker.State.Available)?.let { u ->
                    // Один клик: скачать → сверить SHA-256 → поставить → вернуться. Ничего не нужно искать руками.
                    AccentButton("Обновить до ${u.version}", {
                        scope.launch {
                            c.updates.install {
                                runCatching { c.close() }
                                exitProcess(0)
                            }
                        }
                    }, icon = Icons.Rounded.SystemUpdate)
                    GhostButton("Установщик", { openUrl(u.url) }, icon = Icons.Rounded.Download)
                }
                GhostButton("Проверить обновления", { scope.launch { c.updates.check() } }, icon = Icons.Rounded.SystemUpdate, enabled = update !is UpdateChecker.State.Checking)
                GhostButton(
                    "Что нового",
                    { whatsNew = true },
                    icon = Icons.Rounded.NewReleases,
                )
            }
        }
        if (whatsNew) {
            WhatsNewDialog(Changelog.releases, c.updates.current) { whatsNew = false }
        }
        Panel {
            SectionLabel("Связь с разработчиком")
            Text(
                "Пожелания, предложения или ошибки в ПО — откроется новая заявка на GitHub, её можно дополнить и отправить.",
                style = MaterialTheme.typography.bodySmall,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 12.dp)) {
                GhostButton(
                    "Написать разработчику",
                    { openUrl(feedbackUrl(AppVersion.current, System.getProperty("os.name").orEmpty())) },
                    icon = Icons.Rounded.Feedback,
                )
            }
        }
        Panel {
            SectionLabel("Данные")
            Text("Папка: ${c.dataDir.absolutePath}", style = MaterialTheme.typography.bodyMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 12.dp)) {
                GhostButton("Папка данных", { openPath(c.dataDir) }, icon = Icons.Rounded.FolderOpen)
                GhostButton("Журнал ошибок", { openPath(File(c.dataDir, "logs").takeIf { it.isDirectory } ?: c.dataDir) }, icon = Icons.Rounded.Description)
            }
        }
        Panel {
            SectionLabel("Безопасность")
            listOf(
                "Все данные хранятся только на этом компьютере, в вашей папке пользователя.",
                "Ключи AI зашифрованы средствами Windows (DPAPI): прочитать их может только ваша учётная запись.",
                "Распознавание и синтез речи работают на компьютере — звук никуда не отправляется.",
                "В AI уходит только текст вопроса и нужный контекст, и только если вы включили AI.",
                "Секреты и тексты команд не пишутся в журнал.",
            ).forEach { Text("• $it", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 2.dp)) }
        }
    }
}

/** Открыть папку в Проводнике. */
private fun openPath(dir: File) {
    runCatching { if (java.awt.Desktop.isDesktopSupported()) java.awt.Desktop.getDesktop().open(dir) }
}

/** Открыть ссылку в браузере. */
internal fun openUrl(url: String) {
    runCatching { if (java.awt.Desktop.isDesktopSupported()) java.awt.Desktop.getDesktop().browse(java.net.URI(url)) }
}

/** Ссылка на новую заявку в GitHub с версией и системой — как «Написать разработчику» на телефоне. */
internal fun feedbackUrl(version: String, os: String): String {
    fun enc(text: String) = java.net.URLEncoder.encode(text, Charsets.UTF_8.name()).replace("+", "%20")
    val title = "Пожелание или ошибка в Нова"
    val body = buildString {
        appendLine("Что хотелось бы изменить или что не работает:")
        appendLine()
        appendLine()
        appendLine("---")
        append("Нова $version · Windows${if (os.isNotBlank()) " · $os" else ""}")
    }
    return "https://github.com/aibro-ctrl/Nova/issues/new?title=${enc(title)}&body=${enc(body)}"
}

@Composable
private fun AiSection(c: DesktopContainer, s: ai.nova.desktop.DesktopSettings.Values) {
    val p = palette
    val scope = rememberCoroutineScope()
    val type = AIProviderType.fromId(s.aiProvider).takeIf { !it.builtIn } ?: AIProviderType.OPENAI
    var key by remember(type) { mutableStateOf(c.apiKey(type)) }
    var showKey by remember { mutableStateOf(false) }
    var testing by remember { mutableStateOf(false) }
    var result by remember(type) { mutableStateOf<Pair<Boolean, String>?>(null) }
    var models by remember(type) { mutableStateOf(type.suggestedModels) }
    var loadingModels by remember { mutableStateOf(false) }
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Облачный AI", style = MaterialTheme.typography.titleLarge)
                Text("Свободный разговор и сложные команды. Без AI Нова понимает команды сама, без интернета.", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 2.dp))
            }
            ToggleSwitch(s.aiEnabled) { v -> c.settings.update { it.copy(aiEnabled = v) } }
        }
        val signedIn = c.auth.state.collectAsState().value is AuthState.SignedIn
        if (signedIn && c.supabaseConfig().isConfigured) {
            Row(Modifier.padding(top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Облако Нова", style = MaterialTheme.typography.titleMedium)
                    Text(
                        if (s.novaCloud) "Ответы через сервер за пару секунд, как на телефоне. Локальная модель отдыхает."
                        else "Считает локальная модель: медленнее, зато без интернета и без отправки наружу.",
                        style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 2.dp),
                    )
                }
                ToggleSwitch(s.novaCloud) { v ->
                    c.settings.update { it.copy(novaCloud = v, aiEnabled = if (v) true else it.aiEnabled) }
                }
            }
        }
        Divider(Modifier.padding(vertical = 16.dp))
        Text("Провайдер", style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(bottom = 6.dp))
        Dropdown(
            AIProviderType.entries.filter { !it.builtIn }.map { it.id to it.title }, type.id,
            { id -> c.settings.update { it.copy(aiProvider = id, aiModel = "", aiEndpoint = "") }; result = null },
        )
        Field(
            key, { key = it; result = null }, "API-ключ", if (type == AIProviderType.CUSTOM) "Не нужен для своего сервера" else "Вставьте ключ из кабинета провайдера",
            secret = !showKey, modifier = Modifier.fillMaxWidth().padding(top = 14.dp),
            trailing = { IconCircle(if (showKey) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility, "Показать ключ", { showKey = !showKey }, size = 28.dp) },
        )
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp), modifier = Modifier.padding(top = 14.dp)) {
            Column(Modifier.weight(1f)) {
                Text("Модель", style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(bottom = 6.dp))
                val current = s.aiModel.ifBlank { type.defaultModel }
                Dropdown((listOf(current) + models).filter { it.isNotBlank() }.distinct().map { it to it }, current, { m -> c.settings.update { it.copy(aiModel = m) } })
            }
            if (type.endpointEditable) Field(
                s.aiEndpoint, { v -> c.settings.update { it.copy(aiEndpoint = v.trim()) } }, "Адрес сервера", type.defaultEndpoint, modifier = Modifier.weight(1f),
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 18.dp)) {
            AccentButton(if (testing) "Проверяю…" else "Сохранить и проверить", {
                if (!c.setApiKey(type, key)) { result = false to "Ключ не сохранился: нет доступа к папке данных. Подробности — в журнале."; return@AccentButton }
                testing = true; result = null
                scope.launch {
                    val cfg = c.aiConfig()
                    val err = withContext(Dispatchers.IO) { c.testAi(cfg) }
                    result = if (err == null) true to "Работает: ${cfg.type.title}, модель ${cfg.model}." else false to err
                    if (err == null && !c.settings.value.aiEnabled) c.settings.update { it.copy(aiEnabled = true) }
                    testing = false
                }
            }, enabled = !testing)
            GhostButton(if (loadingModels) "Загружаю…" else "Загрузить список моделей", {
                c.setApiKey(type, key)
                loadingModels = true
                scope.launch {
                    runCatching { withContext(Dispatchers.IO) { AIProviderFactory.listModels(c.http, AIConfig(type, s.aiEndpoint.ifBlank { null }, null, AIConfig.cleanApiKey(key))) } }
                        .onSuccess { list ->
                            if (list.isNotEmpty()) models = list.map { it.id }.sorted()
                            result = if (list.isEmpty()) false to "Провайдер не вернул ни одной модели." else true to "Моделей: ${list.size}. Выберите в списке."
                        }
                        .onFailure { result = false to (it.message ?: "Не удалось получить список") }
                    loadingModels = false
                }
            }, enabled = !loadingModels && !testing)
        }
        result?.let { (ok, text) ->
            Row(
                Modifier.padding(top = 14.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp)).background((if (ok) p.success else p.danger).copy(alpha = 0.1f)).padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(if (ok) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline, null, tint = if (ok) p.success else p.danger, modifier = Modifier.size(18.dp))
                Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(start = 10.dp))
            }
        }
        Text(
            "Ключ шифруется средствами Windows: прочитать его может только ваша учётная запись на этом компьютере. " +
                "Личные записи уходят провайдеру только как контекст для ответа.",
            style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 14.dp),
        )
    }
}


@Composable
internal fun ToggleSwitch(checked: Boolean, onChange: (Boolean) -> Unit) {
    val p = palette
    androidx.compose.material3.Switch(
        checked, onChange,
        colors = androidx.compose.material3.SwitchDefaults.colors(
            checkedTrackColor = p.accent, checkedThumbColor = androidx.compose.ui.graphics.Color.White,
            uncheckedTrackColor = p.surfaceHover, uncheckedThumbColor = p.muted, uncheckedBorderColor = androidx.compose.ui.graphics.Color.Transparent,
        ),
    )
}

/** Выпадающий список в стиле полей ввода. */
@Composable
fun <T> Dropdown(options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit, modifier: Modifier = Modifier) {
    val p = palette
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(p.surfaceHigh).border(1.dp, p.outline, RoundedCornerShape(12.dp))
                .clickable { open = true }.padding(horizontal = 14.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(options.firstOrNull { it.first == selected }?.second ?: selected.toString(), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f), maxLines = 1)
            Icon(Icons.Rounded.ExpandMore, null, tint = p.muted, modifier = Modifier.size(18.dp))
        }
        DropdownMenu(open, { open = false }, modifier = Modifier.background(p.surface).heightIn(max = 380.dp)) {
            options.forEach { (value, title) ->
                DropdownMenuItem(
                    text = { Text(title, style = MaterialTheme.typography.bodyMedium.copy(color = if (value == selected) p.accent else p.text)) },
                    onClick = { onSelect(value); open = false },
                )
            }
        }
    }
}
