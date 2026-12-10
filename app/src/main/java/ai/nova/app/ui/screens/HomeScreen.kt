package ai.nova.app.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Cake
import androidx.compose.material.icons.rounded.Event
import androidx.compose.material.icons.rounded.StickyNote2
import androidx.compose.material.icons.rounded.DocumentScanner
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.horizontalScroll
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ai.nova.app.camera.PhotoSnapActivity
import ai.nova.app.ui.components.AssistantOrb
import ai.nova.app.ui.components.OrbMode
import ai.nova.app.ui.components.BackupNudgeCard
import ai.nova.app.ui.components.CrashCard
import ai.nova.app.ui.components.MemoryBadge
import ai.nova.app.ui.components.PrimaryButton
import ai.nova.app.ui.components.SecondaryButton
import ai.nova.app.ui.components.SectionLabel
import ai.nova.app.ui.components.SetupCard
import ai.nova.app.ui.components.UpdateHomeCard
import ai.nova.app.ui.components.bodySecondaryStyle
import ai.nova.app.ui.components.groupColor
import ai.nova.app.ui.components.messageText
import ai.nova.app.ui.components.pressScale
import ai.nova.app.ui.theme.LocalNovaDecor
import ai.nova.app.ui.theme.NovaSize
import ai.nova.app.ui.theme.NovaRadius
import ai.nova.app.ui.theme.NovaSpace
import ai.nova.app.voice.VoiceState
import ai.nova.core.model.MessageRole
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Примеры команд: нажатие выполняет команду. Порядок меняется при каждом запуске — так человек узнаёт новое. */
private val suggestionPool = listOf(
    "Какая погода?",
    "Что у меня на сегодня?",
    "Напомни через 10 минут выключить плиту",
    "Расход 500 ₽ на продукты",
    "Курс доллара",
    "Включи радио",
    "Таймер на 5 минут",
    "Добавь в покупки молоко и хлеб",
    "Новости",
    "Давай в города",
    "Расскажи сказку",
    "Кто такой Гагарин?",
    "Что ты умеешь?",
    "Сколько будет 15% от 2000",
    "Ближайшая аптека",
    "Где поесть",
    "Включи песню Queen",
    "Сколько заряда",
    "Время в Токио",
    "Сколько дней до нового года",
    "Подбрось монетку",
    "Что ты обо мне знаешь?",
    "Итоги недели",
    "Сколько я потратила в этом месяце",
    "Купи кроссовки до 5000",
    "Что ты помнишь о покупках?",
)

/** Подсказки меняются каждые 30 секунд: в один ряд помещается десять, а фраз больше. */
private val suggestionPages: List<List<String>> by lazy {
    val order = suggestionPool.shuffled()
    val perPage = 10
    List((order.size + perPage - 1) / perPage) { page ->
        List(perPage) { i -> order[(page * perPage + i) % order.size] }
    }
}

/** Короткие примеры для пустого чата — списком, а не чипами. */
internal val chatSuggestions = listOf("Что ты умеешь?", "Какая погода?", "Что у меня на сегодня?", "Расход 500 ₽ на продукты")

/**
 * Состояние голосового помощника — то, что видит человек.
 *
 * Шесть состояний вместо одного пульсирующего шара: понятно, слушают вас сейчас,
 * распознают сказанное, думают или уже отвечают.
 */
internal enum class VoiceStage { IDLE, LISTENING, RECOGNISING, PROCESSING, ANSWERING, ERROR }

internal data class VoiceUi(
    val stage: VoiceStage,
    /** Короткое состояние для шапки чата: «Слушаю», «Думаю». */
    val title: String,
    /** Фраза под сферой на главной — она же подсказка, что делать. */
    val status: String,
    val heard: String,
    val level: Float,
) {
    val active get() = stage == VoiceStage.LISTENING || stage == VoiceStage.RECOGNISING ||
        stage == VoiceStage.PROCESSING || stage == VoiceStage.ANSWERING
}

internal fun voiceUi(voice: VoiceState, name: String): VoiceUi {
    val stage = when (voice) {
        VoiceState.Idle -> VoiceStage.IDLE
        is VoiceState.Listening -> if (voice.partial.isBlank()) VoiceStage.LISTENING else VoiceStage.RECOGNISING
        is VoiceState.Thinking -> VoiceStage.PROCESSING
        is VoiceState.Speaking -> VoiceStage.ANSWERING
        is VoiceState.Error -> VoiceStage.ERROR
    }
    val title = when (voice) {
        VoiceState.Idle -> "Готов слушать"
        is VoiceState.Listening -> when {
            voice.followUp -> "Слушаю дальше"
            voice.hint != null -> voice.hint
            else -> "Слушаю"
        }
        is VoiceState.Thinking -> "Думаю"
        is VoiceState.Speaking -> "Говорит"
        is VoiceState.Error -> "Не получилось"
    }
    val status = when (voice) {
        VoiceState.Idle -> "Нажмите на сферу или скажите «$name»"
        is VoiceState.Listening -> voice.hint ?: if (voice.followUp) "Слушаю дальше…" else "Слушаю…"
        is VoiceState.Thinking -> "Думаю…"
        is VoiceState.Speaking -> "Говорю — скажите «стоп», чтобы прервать"
        is VoiceState.Error -> voice.message
    }
    val heard = when (voice) {
        is VoiceState.Listening -> voice.partial
        is VoiceState.Thinking -> voice.heard
        else -> ""
    }
    return VoiceUi(stage, title, status, heard, (voice as? VoiceState.Listening)?.level ?: 0f)
}

/**
 * Главная: приветствие, голос, сводка дня и вход в разговор.
 *
 * Порядок сверху вниз отвечает на три вопроса: кто передо мной, что можно сказать,
 * что у меня сегодня. Всё редкое (обновления, подсказки настройки) появляется только по поводу.
 */
@Composable
fun HomeScreen(
    vm: HomeViewModel,
    onMic: () -> Unit,
    openRecords: (Int) -> Unit,
    openPlans: (Int) -> Unit,
    openExpenses: () -> Unit,
    openSettings: (String?) -> Unit,
    openHistory: () -> Unit,
    openChat: (keyboard: Boolean) -> Unit,
) {
    val voice by vm.voice.collectAsStateWithLifecycle()
    val reply by vm.lastReply.collectAsStateWithLifecycle()
    val history by vm.history.collectAsStateWithLifecycle()
    val summary by vm.summary.collectAsStateWithLifecycle()
    val birthdays by vm.birthdayGroups.collectAsStateWithLifecycle()
    val online by vm.online.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val ui = voiceUi(voice, settings.assistantName)
    val context = LocalContext.current
    var setupShown by remember { mutableStateOf(false) }
    var showNotifications by remember { mutableStateOf(false) }
    var showBirthdays by remember { mutableStateOf(false) }

    // Клавиатура сжимает весь экран, а не только поле ввода: строка с текстом остаётся над ней,
    // а голосовой блок при этом не уезжает под клавиатуру.
    Column(Modifier.fillMaxSize().imePadding()) {
        HomeHeader(
            name = settings.assistantName,
            userName = settings.userName,
            cloud = vm.cloudActive(),
            online = online,
            useAI = settings.useAI,
            aiLabel = if (vm.aiConfigured()) settings.primaryProvider?.type?.title ?: "AI" else "AI: нет ключа",
            onMode = { openSettings("settings/ai") },
            onHistory = openHistory,
            onNotifications = { showNotifications = true },
            alertCount = summary.overdueTasks + summary.dueReminders,
        )
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val viewport = maxHeight
            // Сфера занимает середину экрана и сама подбирает размер под высоту окна, оставляя место
            // подсказкам и разговору: в обычном состоянии прокрутка не нужна, а с предупреждениями — список листается.
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min = viewport),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                // Предупреждения — только по факту: восстановление базы, микрофон, сбой, обновление.
                RecoveryCard()
                MicAccessCard(onEnable = onMic)
                CrashCard(settings.assistantName)
                BackupNudgeCard(vm.c, settings.assistantName) { openSettings(SettingsPage.BACKUP.route) }
                UpdateHomeCard(vm.c)
                SetupCard(vm.c, settings.assistantName, onVisible = { setupShown = it })

                OrbPanel(
                    ui = ui,
                    compact = setupShown,
                    viewport = viewport,
                    onTap = { if (ui.active) vm.stop() else onMic() },
                    onClearError = { vm.clearError() },
                )
                HomeQuickActions(
                    onPlan = {
                        vm.c.quickDraft.value = "Помоги составить план "
                        openChat(true)
                    },
                    onReadText = {
                        context.startActivity(PhotoSnapActivity.intent(context, front = false, ocr = true))
                    },
                    onTasks = { openPlans(0) },
                    onNotes = { openRecords(0) },
                )
                DailyOverviewCard(
                    summary = summary,
                    birthdayCount = birthdays.firstOrNull()?.names?.size ?: 0,
                    onTasks = { openPlans(0) },
                    onReminders = { openPlans(1) },
                    onBirthdays = { showBirthdays = true },
                    onIdeas = { openRecords(1) },
                )
                NovaRecommendationCard(
                    summary = summary,
                    name = settings.assistantName,
                    onOpenChat = { openChat(false) },
                    onSuggestion = { vm.send(it); openChat(false) },
                )
                // Разговор — заметный блок с заголовком и последними репликами: в чат заходят отсюда.
                // Блок остаётся на месте и без переписки, чтобы вход в историю не исчезал из вида.
                ConversationTeaser(history, settings.assistantName, onOpen = { openChat(false) })
            }
        }
        if (reply?.awaitingConfirmation == true) {
            ConfirmPrompt(onConfirm = { vm.confirm(it) })
        }
        HomeInputBar(onSend = { vm.send(it); openChat(false) })
    }
    if (showNotifications) {
        NovaNotificationsSheet(
            summary = summary,
            onDismiss = { showNotifications = false },
            onNotes = { showNotifications = false; openRecords(0) },
            onPlans = { showNotifications = false; openPlans(0) },
        )
    }
    if (showBirthdays) {
        BirthdaySheet(
            groups = birthdays,
            onDismiss = { showBirthdays = false },
            onOpenPlans = { showBirthdays = false; openPlans(1) },
        )
    }
}

/** Быстрые действия: универсальные сценарии, а не только финансы. */
@Composable
private fun HomeQuickActions(
    onPlan: () -> Unit,
    onReadText: () -> Unit,
    onTasks: () -> Unit,
    onNotes: () -> Unit,
) {
    SectionLabel("Популярные действия")
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = NovaSpace.screen),
        horizontalArrangement = Arrangement.spacedBy(NovaSpace.s),
    ) {
        QuickAction("План", Icons.Rounded.Event, onPlan)
        QuickAction("Прочитай текст", Icons.Rounded.DocumentScanner, onReadText)
        QuickAction("Задачи", Icons.Rounded.CheckCircle, onTasks)
        QuickAction("Заметки", Icons.Rounded.StickyNote2, onNotes)
    }
}

@Composable
private fun QuickAction(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit) {
    val decor = LocalNovaDecor.current
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(NovaRadius.card),
        color = decor.glassStrong,
        border = BorderStroke(1.dp, decor.glassBorder),
        modifier = Modifier.widthIn(min = 108.dp, max = 148.dp),
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(24.dp))
            Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.padding(top = 10.dp), maxLines = 2)
        }
    }
}

/** Сводка дня без финансового акцента: задачи, напоминания, ближайшие дни рождения и идеи. */
@Composable
private fun DailyOverviewCard(
    summary: HomeSummary,
    birthdayCount: Int,
    onTasks: () -> Unit,
    onReminders: () -> Unit,
    onBirthdays: () -> Unit,
    onIdeas: () -> Unit,
) {
    val decor = LocalNovaDecor.current
    Column(Modifier.fillMaxWidth().padding(top = NovaSpace.l, start = NovaSpace.screen, end = NovaSpace.screen)) {
        Text("Твой день", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(bottom = NovaSpace.s))
        Surface(
            shape = RoundedCornerShape(NovaRadius.card),
            color = decor.glass,
            border = BorderStroke(1.dp, decor.glassBorder),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 12.dp)) {
                DayStat(Icons.Rounded.CheckCircle, summary.activeTasks.toString(), "Задачи", Modifier.weight(1f), onTasks)
                DayStat(Icons.Rounded.Event, summary.activeReminders.toString(), "Напом.", Modifier.weight(1f), onReminders)
                DayStat(Icons.Rounded.Cake, birthdayCount.toString(), "Дни рождения", Modifier.weight(1f), onBirthdays)
                DayStat(Icons.Rounded.Lightbulb, summary.ideas.toString(), "Идеи", Modifier.weight(1f), onIdeas)
            }
        }
    }
}

/** Лист с именинниками: на главной цифра — количество записей на ближайшую дату. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BirthdaySheet(
    groups: List<BirthdayGroup>,
    onDismiss: () -> Unit,
    onOpenPlans: () -> Unit,
) {
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val today = LocalDate.now()
    val dateFormat = remember { DateTimeFormatter.ofPattern("d MMMM", Locale("ru")) }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = state,
        shape = RoundedCornerShape(NovaRadius.sheet),
        containerColor = LocalNovaDecor.current.glassStrong,
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = NovaSpace.xl).padding(bottom = 28.dp)) {
            Text("Дни рождения", style = MaterialTheme.typography.headlineSmall)
            Text(
                if (groups.isEmpty()) "Пока никого не знаю" else "Ближайшие именинники",
                style = bodySecondaryStyle(),
                modifier = Modifier.padding(top = 2.dp, bottom = 12.dp),
            )
            if (groups.isEmpty()) {
                Text(
                    "Скажите «день рождения мамы 5 мая» или разрешите доступ к контактам — и Нова напомнит заранее.",
                    style = bodySecondaryStyle(),
                )
            }
            groups.take(24).forEach { group ->
                val days = group.daysUntil(today)
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(NovaRadius.small))
                        .clickable(onClick = onOpenPlans).padding(vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Rounded.Cake, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
                    Column(Modifier.weight(1f).padding(start = 12.dp)) {
                        Text(group.names.joinToString(", "), style = MaterialTheme.typography.titleSmall)
                        Text(
                            when (days) {
                                0L -> "Сегодня"
                                1L -> "Завтра"
                                else -> "Через ${group.daysUntil(today)} дн. · ${group.date.format(dateFormat)}"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            }
            if (groups.isNotEmpty()) {
                TextButton(onClick = onOpenPlans, modifier = Modifier.padding(top = 8.dp)) {
                    Text("Открыть напоминания")
                }
            }
        }
    }
}

@Composable
private fun DayStat(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    value: String,
    label: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Column(
        modifier.clip(RoundedCornerShape(NovaRadius.small)).clickable(onClick = onClick).padding(vertical = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
        Text(value, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 3.dp), maxLines = 1)
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, textAlign = TextAlign.Center)
    }
}

/** Персональная рекомендация Nova — короткая и основанная на реальных цифрах. */
@Composable
private fun NovaRecommendationCard(
    summary: HomeSummary,
    name: String,
    onOpenChat: () -> Unit,
    onSuggestion: (String) -> Unit,
) {
    val decor = LocalNovaDecor.current
    val text = when {
        summary.overdueTasks > 0 -> "У тебя ${summary.overdueTasks} просроченных задач. Давай разберём, что перенести на сегодня."
        summary.activeTasks > 0 -> "Активных задач: ${summary.activeTasks}. Могу помочь расставить приоритеты или разбить большую задачу на шаги."
        summary.activeReminders > 0 -> "Напоминаний сегодня: ${summary.activeReminders}. Я рядом, если нужно что-то перенести."
        summary.notes + summary.ideas > 0 -> "В записях ${summary.notes} заметок и ${summary.ideas} идей. Могу связать их в план или найти нужное."
        else -> "Спроси меня о чём угодно: объясню, переведу, помогу с планом, найду информацию или запишу мысль."
    }
    Surface(
        onClick = onOpenChat,
        shape = RoundedCornerShape(NovaRadius.card),
        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
        border = BorderStroke(1.dp, decor.glassBorder),
        modifier = Modifier.fillMaxWidth().padding(top = NovaSpace.l, start = NovaSpace.screen, end = NovaSpace.screen),
    ) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AssistantOrb(OrbMode.IDLE, 0f, size = 48.dp)
                Column(Modifier.weight(1f).padding(start = 12.dp)) {
                    Text("Nova рекомендует", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface, maxLines = 4, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
                }
            }
            SuggestionChips(onSuggestion)
        }
    }
}

/** Центр уведомлений Nova: только реальные события из сводки, без выдуманных сообщений. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NovaNotificationsSheet(
    summary: HomeSummary,
    onDismiss: () -> Unit,
    onNotes: () -> Unit,
    onPlans: () -> Unit,
) {
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = state,
        shape = RoundedCornerShape(NovaRadius.sheet),
        containerColor = LocalNovaDecor.current.glassStrong,
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = NovaSpace.xl).padding(bottom = 28.dp)) {
            Text("Уведомления", style = MaterialTheme.typography.headlineSmall)
            Text("События, на которые стоит обратить внимание", style = bodySecondaryStyle(), modifier = Modifier.padding(top = 2.dp, bottom = 4.dp))
            Text(
                "Точка на колокольчике — есть просроченные задачи или напоминания, срок которых уже наступил.",
                style = bodySecondaryStyle(),
                modifier = Modifier.padding(bottom = 12.dp),
            )
            NotificationRow(
                title = "Задачи",
                text = when {
                    summary.overdueTasks > 0 -> "${summary.overdueTasks} просрочено · ${summary.activeTasks} активных"
                    summary.activeTasks > 0 -> "${summary.activeTasks} активных задач"
                    else -> "Активных задач нет"
                },
                icon = Icons.Rounded.CheckCircle,
                onClick = onPlans,
            )
            NotificationRow(
                title = "Напоминания",
                text = when {
                    summary.dueReminders > 0 -> "${summary.dueReminders} ждут внимания"
                    summary.activeReminders > 0 -> "${summary.activeReminders} запланировано"
                    else -> "Всё спокойно"
                },
                icon = Icons.Rounded.Event,
                onClick = onPlans,
            )
            NotificationRow(
                title = "Записи и идеи",
                text = "${summary.notes} заметок · ${summary.ideas} идей",
                icon = Icons.Rounded.StickyNote2,
                onClick = onNotes,
            )
        }
    }
}

@Composable
private fun NotificationRow(title: String, text: String, icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit) {
    val decor = LocalNovaDecor.current
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(NovaRadius.card),
        color = decor.glassStrong,
        border = BorderStroke(1.dp, decor.glassBorder),
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
    ) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Icon(Icons.Rounded.ArrowForward, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
        }
    }
}

/** Верхняя строка: приветствие, имя, режим работы и история запросов. */
@Composable
private fun HomeHeader(
    name: String,
    userName: String,
    cloud: Boolean,
    online: Boolean,
    useAI: Boolean,
    aiLabel: String,
    onMode: () -> Unit,
    onHistory: () -> Unit,
    onNotifications: () -> Unit,
    alertCount: Int,
) {
    val hello = if (userName.isBlank()) greeting() else "${greeting()}, ${userName.trim()}"
    Row(
        Modifier.fillMaxWidth().padding(start = NovaSpace.screen, end = NovaSpace.s, top = NovaSpace.s, bottom = NovaSpace.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(hello, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                name,
                style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.SemiBold),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Box {
            IconButton(onClick = onNotifications, modifier = Modifier.size(38.dp)) {
                Icon(
                    Icons.Outlined.Notifications,
                    contentDescription = if (alertCount > 0) "Уведомления: $alertCount требуют внимания" else "Уведомления",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (alertCount > 0) {
                Box(
                    Modifier.align(Alignment.TopEnd).padding(top = 6.dp, end = 6.dp).size(8.dp)
                        .clip(CircleShape).background(MaterialTheme.colorScheme.primary),
                )
            }
        }
        IconButton(onClick = onHistory, modifier = Modifier.size(38.dp)) {
            Icon(Icons.Outlined.History, contentDescription = "История запросов", tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    Row(
        Modifier.fillMaxWidth().padding(start = NovaSpace.screen, end = NovaSpace.screen, bottom = NovaSpace.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val (icon, label) = when {
            !online && (useAI || cloud) -> Icons.Outlined.CloudOff to "Офлайн"
            cloud -> Icons.Outlined.AutoAwesome to "Облако Нова"
            !useAI -> Icons.Outlined.PhoneAndroid to "На устройстве"
            else -> Icons.Outlined.AutoAwesome to aiLabel
        }
        MemoryBadge(Modifier.padding(end = 6.dp))
        Spacer(Modifier.weight(1f))
        ModeChip(label, icon, onMode)
    }
}

/**
 * Сфера главной — та же, что была: нажатие слушает или останавливает.
 *
 * Подпись показываем только когда есть что сказать (слушаю, думаю, отвечаю, ошибка).
 * В покое экран молчит: подсказок и так хватает в примерах фраз.
 */
@Composable
private fun OrbPanel(
    ui: VoiceUi,
    compact: Boolean,
    viewport: androidx.compose.ui.unit.Dp,
    onTap: () -> Unit,
    onClearError: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val mode = when (ui.stage) {
        VoiceStage.IDLE -> OrbMode.IDLE
        VoiceStage.LISTENING, VoiceStage.RECOGNISING -> OrbMode.LISTENING
        VoiceStage.PROCESSING -> OrbMode.THINKING
        VoiceStage.ANSWERING -> OrbMode.SPEAKING
        VoiceStage.ERROR -> OrbMode.ERROR
    }
    Column(
        Modifier.fillMaxWidth().padding(vertical = NovaSpace.s),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.clip(CircleShape)
                .clickable(interactionSource = interaction, indication = null, onClick = onTap)
                .pressScale(interaction)
                .semantics { contentDescription = if (ui.active) "Остановить" else "Слушать" },
        ) {
            // Размер считается от свободной высоты: сфера никогда не выталкивает остальное за экран.
            val full = (viewport * 0.30f).coerceIn(124.dp, 180.dp)
            AssistantOrb(mode, ui.level, size = if (compact) (full * 0.66f).coerceAtLeast(112.dp) else full)
        }
        if (ui.stage != VoiceStage.IDLE) {
            Text(
                ui.status,
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
                color = if (ui.stage == VoiceStage.ERROR) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = NovaSpace.xl, end = NovaSpace.xl, top = NovaSpace.s)
                    .clickable(enabled = ui.stage == VoiceStage.ERROR, onClick = onClearError),
            )
        }
        AnimatedVisibility(ui.heard.isNotBlank()) {
            Text(
                ui.heard,
                style = MaterialTheme.typography.titleMedium,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = NovaSpace.xl, vertical = NovaSpace.xs),
            )
        }
    }
}

/** Подсказки внутри карточки «Nova рекомендует»: меняются каждые 30 секунд. */
@Composable
private fun SuggestionChips(onSend: (String) -> Unit) {
    var page by remember { mutableStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            kotlinx.coroutines.delay(30_000)
            page = (page + 1) % suggestionPages.size
        }
    }
    val row = suggestionPages[page.coerceIn(0, suggestionPages.lastIndex)]
    LazyRow(
        Modifier.fillMaxWidth().padding(top = NovaSpace.m),
        horizontalArrangement = Arrangement.spacedBy(NovaSpace.xs),
    ) {
        items(row) { s -> Suggestion(s, gradient = true) { onSend(s) } }
    }
}

/**
 * Разговор: заголовок, две последние реплики и явный вход в чат.
 *
 * Это единственный путь в переписку с главной, поэтому блок заметный, а не строкой-подсказкой.
 */
@Composable
private fun ConversationTeaser(history: List<ai.nova.core.model.ConversationMessage>, name: String, onOpen: () -> Unit) {
    Text(
        "Разговор",
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.fillMaxWidth().padding(start = NovaSpace.screen, end = NovaSpace.screen, top = NovaSpace.m, bottom = NovaSpace.s),
    )
    Surface(
        shape = RoundedCornerShape(NovaRadius.card),
        color = groupColor(),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
        modifier = Modifier.fillMaxWidth().padding(horizontal = NovaSpace.screen).heightIn(min = 200.dp).clickable(onClick = onOpen),
    ) {
        Column(Modifier.padding(NovaSpace.l)) {
            if (history.isEmpty()) {
                Text(
                    "Здесь появится переписка с помощником. Можно начать словами или голосом.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                history.takeLast(6).forEach { m ->
                    val mine = m.role == MessageRole.USER
                    Row(Modifier.padding(bottom = NovaSpace.xs)) {
                        Text(
                            if (mine) "Вы" else name,
                            style = MaterialTheme.typography.labelMedium,
                            color = if (mine) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary,
                            modifier = Modifier.widthIn(min = 44.dp),
                        )
                        Text(
                            messageText(m.content),
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 6,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f).padding(start = NovaSpace.s),
                        )
                    }
                }
            }
            Text(
                "Открыть разговор",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(top = NovaSpace.xs),
            )
        }
    }
}

/** Подтверждение действия до его выполнения: без него Нова не удаляет и не отправляет. */
@Composable
private fun ConfirmPrompt(onConfirm: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = NovaSpace.screen, vertical = NovaSpace.s),
        horizontalArrangement = Arrangement.spacedBy(NovaSpace.s),
    ) {
        PrimaryButton("Да, подтверждаю", { onConfirm(true) }, Modifier.weight(1f))
        SecondaryButton("Отмена", { onConfirm(false) }, Modifier.weight(1f))
    }
}

/** Поле ввода на главной: текст можно отправить сразу, микрофон — один, в голосовом блоке. */
@Composable
private fun HomeInputBar(onSend: (String) -> Unit) {
    var input by rememberSaveable { mutableStateOf("") }
    val focus = remember { androidx.compose.ui.focus.FocusRequester() }
    Row(
        Modifier.fillMaxWidth()
            .padding(start = NovaSpace.screen, end = NovaSpace.screen, top = NovaSpace.s, bottom = NovaSpace.m),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier.weight(1f).heightIn(min = NovaSize.field)
                .clip(RoundedCornerShape(NovaRadius.field))
                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .padding(start = NovaSpace.l, end = NovaSpace.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.weight(1f).padding(vertical = 14.dp)) {
                if (input.isEmpty()) {
                    Text(
                        "Спросите или скажите",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                BasicTextField(
                    value = input,
                    onValueChange = { input = it },
                    maxLines = 4,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = {
                        if (input.isNotBlank()) { onSend(input.trim()); input = "" }
                    }),
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                )
            }
            // Одна и та же кнопка: пусто — приглушена, есть текст — отправляет.
            // Историю и чат открывает значок в шапке, второй такой же здесь только путал.
            IconButton(onClick = { if (input.isNotBlank()) { onSend(input.trim()); input = "" } }, enabled = input.isNotBlank()) {
                Icon(
                    Icons.AutoMirrored.Rounded.Send,
                    contentDescription = "Отправить",
                    tint = if (input.isNotBlank()) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                )
            }
        }
    }
}

/** Чат на весь экран: вся переписка, подтверждения, ввод текстом и голосом. */
