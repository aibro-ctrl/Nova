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
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import ai.nova.app.ui.components.AssistantOrb
import ai.nova.app.ui.components.OrbMode
import ai.nova.app.ui.components.BackupNudgeCard
import ai.nova.app.ui.components.CrashCard
import ai.nova.app.ui.components.MemoryBadge
import ai.nova.app.ui.components.PrimaryButton
import ai.nova.app.ui.components.SecondaryButton
import ai.nova.app.ui.components.SetupCard
import ai.nova.app.ui.components.UpdateCard
import ai.nova.app.ui.components.bodySecondaryStyle
import ai.nova.app.ui.components.groupColor
import ai.nova.app.ui.components.messageText
import ai.nova.app.ui.components.pressScale
import ai.nova.app.ui.theme.NovaSize
import ai.nova.app.ui.theme.NovaRadius
import ai.nova.app.ui.theme.NovaSpace
import ai.nova.app.ui.theme.amberColor
import ai.nova.app.voice.VoiceState
import ai.nova.core.assistant.RuFormat
import ai.nova.core.model.MessageRole
import ai.nova.core.nlp.Money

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

/** Два ряда по десять подсказок: набор каждый раз новый, но ряды всегда полные. */
private val suggestionRows: List<List<String>> by lazy { suggestionPool.shuffled().chunked(10).take(2) }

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
    val online by vm.online.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val ui = voiceUi(voice, settings.assistantName)
    var setupShown by remember { mutableStateOf(false) }

    // Клавиатура сжимает весь экран, а не только поле ввода: строка с текстом остаётся над ней,
    // а голосовой блок при этом не уезжает под клавиатуру.
    Column(Modifier.fillMaxSize().imePadding()) {
        HomeHeader(
            name = settings.assistantName,
            cloud = vm.cloudActive(),
            online = online,
            useAI = settings.useAI,
            aiLabel = if (vm.aiConfigured()) settings.primaryProvider?.type?.title ?: "AI" else "AI: нет ключа",
            onMode = { openSettings("settings/ai") },
            onHistory = openHistory,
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
                UpdateCard(vm.c)
                SetupCard(vm.c, settings.assistantName, onVisible = { setupShown = it })

                OrbPanel(
                    ui = ui,
                    compact = setupShown,
                    viewport = viewport,
                    onTap = { if (ui.active) vm.stop() else onMic() },
                    onClearError = { vm.clearError() },
                )
                // Подсказки — два прокручиваемых ряда сразу над разговором: фраз много, а высоту они почти не занимают.
                SuggestionRows { vm.send(it); openChat(false) }
                // Разговор — заметный блок с заголовком и последними репликами: в чат заходят отсюда.
                if (history.isNotEmpty()) {
                    ConversationTeaser(history, settings.assistantName, onOpen = { openChat(false) })
                }
            }
        }
        SummaryStrip(
            summary = summary,
            onExpenses = openExpenses,
            onTasks = { openPlans(0) },
            onReminders = { openPlans(1) },
        )
        if (reply?.awaitingConfirmation == true) {
            ConfirmPrompt(onConfirm = { vm.confirm(it) })
        }
        HomeInputBar(onSend = { vm.send(it); openChat(false) })
    }
}

/** Верхняя строка: приветствие, имя, режим работы и история запросов. */
@Composable
private fun HomeHeader(
    name: String,
    cloud: Boolean,
    online: Boolean,
    useAI: Boolean,
    aiLabel: String,
    onMode: () -> Unit,
    onHistory: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(start = NovaSpace.screen, end = NovaSpace.s, top = NovaSpace.s, bottom = NovaSpace.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(greeting(), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                name,
                style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.SemiBold),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        val (icon, label) = when {
            !online && (useAI || cloud) -> Icons.Outlined.CloudOff to "Офлайн"
            cloud -> Icons.Outlined.AutoAwesome to "Облако Нова"
            !useAI -> Icons.Outlined.PhoneAndroid to "На устройстве"
            else -> Icons.Outlined.AutoAwesome to aiLabel
        }
        // Нагрузка на память — рядом с режимом работы: видно, почему офлайн-модель отказалась отвечать.
        MemoryBadge(Modifier.padding(end = 6.dp))
        ModeChip(label, icon, onMode)
        IconButton(onClick = onHistory) {
            Icon(Icons.Outlined.History, contentDescription = "История запросов", tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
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
            val full = (viewport * 0.40f).coerceIn(130.dp, 208.dp)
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

/** Примеры фраз: одно касание — и команда выполнена. Работают и без голоса. */
@Composable
private fun SuggestionRows(onSend: (String) -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(top = NovaSpace.m),
        verticalArrangement = Arrangement.spacedBy(NovaSpace.s),
    ) {
        suggestionRows.forEach { row ->
            LazyRow(
                contentPadding = PaddingValues(horizontal = NovaSpace.screen),
                horizontalArrangement = Arrangement.spacedBy(NovaSpace.s),
            ) {
                items(row) { s -> Suggestion(s) { onSend(s) } }
            }
        }
    }
}

/**
 * Сводка дня одной строкой: деньги, задачи, напоминания.
 *
 * Отдельного заголовка «Сегодня» больше нет, а без данных строки нет совсем — на экране
 * и без неё хватает подсказок.
 */
@Composable
private fun SummaryStrip(
    summary: HomeSummary,
    onExpenses: () -> Unit,
    onTasks: () -> Unit,
    onReminders: () -> Unit,
) {
    val parts = buildList {
        if (summary.todayExpensesMinor > 0) add(SummaryPart(Money.format(summary.todayExpensesMinor, "RUB"), onExpenses, accent = true))
        if (summary.activeTasks > 0) add(SummaryPart(RuFormat.count(summary.activeTasks, "задача", "задачи", "задач"), onTasks))
        if (summary.overdueTasks > 0) add(SummaryPart("просрочено ${summary.overdueTasks}", onTasks, warn = true))
        if (summary.activeReminders > 0) add(SummaryPart(RuFormat.count(summary.activeReminders, "напоминание", "напоминания", "напоминаний"), onReminders))
    }
    if (parts.isEmpty()) return
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = NovaSpace.screen),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        parts.forEachIndexed { i, part ->
            if (i > 0) Text("·", style = bodySecondaryStyle(), modifier = Modifier.padding(horizontal = NovaSpace.s))
            Text(
                part.text,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = when {
                    part.warn -> MaterialTheme.colorScheme.error
                    part.accent -> amberColor()
                    else -> MaterialTheme.colorScheme.onSurface
                },
                modifier = Modifier.clickable(onClick = part.action).heightIn(min = 36.dp).padding(vertical = NovaSpace.s),
            )
        }
    }
}

private data class SummaryPart(val text: String, val action: () -> Unit, val warn: Boolean = false, val accent: Boolean = false)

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
        modifier = Modifier.fillMaxWidth().padding(horizontal = NovaSpace.screen).clickable(onClick = onOpen),
    ) {
        Column(Modifier.padding(NovaSpace.l)) {
            history.takeLast(2).forEach { m ->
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
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).padding(start = NovaSpace.s),
                    )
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
