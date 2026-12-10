package ai.nova.app.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ai.nova.app.ui.components.AssistantOrb
import ai.nova.app.ui.components.LinkText
import ai.nova.app.ui.components.OrbMode
import ai.nova.app.ui.components.MarkdownText
import ai.nova.app.ui.components.PrimaryButton
import ai.nova.app.ui.components.SecondaryButton
import ai.nova.app.ui.components.SpeakingWave
import ai.nova.app.ui.components.ThinkingPulse
import ai.nova.app.ui.components.bodySecondaryStyle
import ai.nova.app.ui.components.captionStyle
import ai.nova.app.ui.components.groupColor
import ai.nova.app.ui.components.pressScale
import android.Manifest
import android.content.pm.PackageManager
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import ai.nova.app.ui.components.rememberResumeTick
import ai.nova.app.ui.theme.NovaSize
import ai.nova.app.ui.theme.LocalNovaDecor
import ai.nova.app.ui.theme.NovaRadius
import ai.nova.app.ui.theme.NovaSpace
import ai.nova.app.ui.theme.amberColor
import ai.nova.app.ui.theme.successColor
import ai.nova.core.assistant.RuFormat
import ai.nova.core.model.MessageRole
import java.time.LocalTime
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

@Composable
fun ChatScreen(vm: HomeViewModel, onMic: () -> Unit, onBack: () -> Unit, keyboard: Boolean, onOpenRecord: (ai.nova.core.model.RecordType) -> Unit = {}) {
    val voice by vm.voice.collectAsStateWithLifecycle()
    val reply by vm.lastReply.collectAsStateWithLifecycle()
    val draft by vm.draft.collectAsStateWithLifecycle()
    val history by vm.fullHistory.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val ui = voiceUi(voice, settings.assistantName)
    var input by rememberSaveable { mutableStateOf("") }
    // Ярлык с значка («Расход», «Задача», «Заметка») подставляет начало фразы.
    LaunchedEffect(Unit) { vm.c.quickDraft.value?.let { input = it; vm.c.quickDraft.value = null } }
    val listState = rememberLazyListState()
    val zone = remember { java.time.ZoneId.systemDefault() }
    // Разговоры по дням: над каждым днём — «Сегодня», «Вчера» или дата.
    val byDay = remember(history) { history.groupBy { it.createdAt.atZone(zone).toLocalDate() } }
    val lastId = remember(history) { history.lastOrNull()?.id }
    // Последний ответ всегда внизу: список вырос, поднялась клавиатура, начали печатать.
    LaunchedEffect(listState) {
        snapshotFlow { listState.layoutInfo.totalItemsCount to listState.layoutInfo.viewportSize.height }
            .collectLatest { (count, _) -> if (count > 0) listState.scrollToItem(count - 1) }
    }
    // Ответ печатается на глазах: держим низ списка, пока человек сам не отлистал вверх.
    LaunchedEffect(draft) {
        if (draft.isBlank()) return@LaunchedEffect
        val info = listState.layoutInfo
        val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: return@LaunchedEffect
        if (lastVisible >= info.totalItemsCount - 1 && info.totalItemsCount > 0) {
            listState.scrollToItem(info.totalItemsCount - 1)
        }
    }

    Column(Modifier.fillMaxSize().imePadding()) {
        ChatHeader(settings.assistantName, ui, onBack)
        HorizontalDivider(thickness = 0.6.dp, color = MaterialTheme.colorScheme.outlineVariant)
        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(top = NovaSpace.m, bottom = NovaSpace.s),
        ) {
            if (history.isEmpty()) {
                item(key = "empty") { ChatEmpty(settings.assistantName) { vm.send(it) } }
            }
            byDay.forEach { (day, messages) ->
                item(key = "day-$day") { DayHeader(day) }
                items(messages, key = { it.id }) { m ->
                    val z = m.createdAt.atZone(zone)
                    val time = remember(m.id) { "%02d:%02d".format(z.hour, z.minute) }
                    // Волна — только под тем ответом, который Нова произносит прямо сейчас.
                    val reading = ui.stage == VoiceStage.ANSWERING && m.id == lastId && m.role != MessageRole.USER
                    MessageBubble(m.content, m.role == MessageRole.USER, time, fresh = m.id == lastId, reading = reading)
                }
            }
            // Готовый ответ уже в истории — живой пузырь убираем сразу, иначе текст виден дважды
            // и копия пропадает только через мгновение, когда очистится черновик.
            val answered = history.lastOrNull()?.role == MessageRole.ASSISTANT
            // Пока модель молчит — точки: ответ ещё ищется и готовится.
            if (ui.stage == VoiceStage.PROCESSING && draft.isBlank() && !answered) {
                item(key = "thinking") { ThinkingBubble() }
            }
            if (!answered && draft.isNotBlank() &&
                (ui.stage == VoiceStage.PROCESSING || ui.stage == VoiceStage.ANSWERING)
            ) {
                item(key = "live-answer") { LiveAnswerBubble(draft, reading = ui.stage == VoiceStage.ANSWERING) }
            }
            reply?.let { r ->
                val created = r.outcomes.mapNotNull { it.record }.firstOrNull()
                if (r.awaitingConfirmation || r.provider != null || (r.offline && settings.useAI) || created != null) {
                    item(key = "reply-meta") {
                        ReplyMeta(r, settings.useAI, onConfirm = { vm.confirm(it) }, onOpenRecord = onOpenRecord)
                    }
                }
            }
        }
        AnimatedVisibility(ui.heard.isNotBlank()) {
            Text(
                ui.heard,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth().padding(horizontal = NovaSpace.xl, vertical = NovaSpace.s),
            )
        }
        ChatInputBar(
            value = input,
            onChange = { input = it },
            active = ui.active,
            autoFocus = keyboard,
            onSend = { if (input.isNotBlank()) { vm.send(input.trim()); input = "" } },
            onMic = { if (ui.active) vm.stop() else onMic() },
        )
    }
}

/** Шапка чата: имя, живой статус и возврат. */
@Composable
private fun ChatHeader(name: String, ui: VoiceUi, onBack: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(start = NovaSpace.xs, end = NovaSpace.l, top = NovaSpace.s, bottom = NovaSpace.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Назад") }
        AssistantOrb(
            when (ui.stage) {
                VoiceStage.LISTENING, VoiceStage.RECOGNISING -> OrbMode.LISTENING
                VoiceStage.PROCESSING -> OrbMode.THINKING
                VoiceStage.ANSWERING -> OrbMode.SPEAKING
                VoiceStage.ERROR -> OrbMode.ERROR
                else -> OrbMode.IDLE
            },
            0f,
            size = 42.dp,
        )
        Column(Modifier.weight(1f).padding(start = NovaSpace.m)) {
            Text(name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            // Слова «Думаю» и «Говорю» не пишем: процесс и так виден по роботу и волне.
            val note = when (ui.stage) {
                VoiceStage.IDLE -> "На связи"
                VoiceStage.LISTENING, VoiceStage.RECOGNISING -> ui.title
                VoiceStage.ERROR -> ui.title
                VoiceStage.PROCESSING -> "Думаю…"
                VoiceStage.ANSWERING -> "Говорю…"
            }
            Text(
                note,
                style = captionStyle(),
                color = if (ui.stage == VoiceStage.ERROR) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Пустой чат: вместо тишины — готовые фразы. */
@Composable
private fun ChatEmpty(name: String, onSend: (String) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = NovaSpace.xl, vertical = NovaSpace.l), horizontalAlignment = Alignment.CenterHorizontally) {
        AssistantOrb(OrbMode.IDLE, 0f, size = 112.dp)
        Text("Разговор с $name", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(top = NovaSpace.s))
        Text(
            "Напишите или скажите, что нужно сделать: «расход 500 ₽ на продукты», «что у меня завтра», «включи радио».",
            style = bodySecondaryStyle(),
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = NovaSpace.s),
        )
        Column(Modifier.padding(top = NovaSpace.l), verticalArrangement = Arrangement.spacedBy(NovaSpace.s)) {
            chatSuggestions.forEach { s -> Suggestion(s, Modifier.fillMaxWidth()) { onSend(s) } }
        }
    }
}

/** Служебная строка под ответом: что записано, где ответ, можно ли открыть раздел. */
@Composable
private fun ReplyMeta(
    r: ai.nova.core.assistant.AssistantReply,
    useAI: Boolean,
    onConfirm: (Boolean) -> Unit,
    onOpenRecord: (ai.nova.core.model.RecordType) -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = NovaSpace.xl, vertical = NovaSpace.s)) {
        if (r.awaitingConfirmation) {
            Row(horizontalArrangement = Arrangement.spacedBy(NovaSpace.s)) {
                PrimaryButton("Да, подтверждаю", { onConfirm(true) })
                SecondaryButton("Отмена", { onConfirm(false) })
            }
        }
        val ok = r.provider != null
        val meta = when {
            r.offline && useAI -> "AI не ответил${r.aiError?.let { " ($it)" } ?: ""} — выполнено на устройстве. Подробности: Настройки → AI"
            ok -> "Ответ: ${r.provider}"
            else -> null
        }
        val created = r.outcomes.mapNotNull { it.record }.firstOrNull()
        if (created != null) {
            val decor = LocalNovaDecor.current
            Surface(
                shape = RoundedCornerShape(NovaRadius.card),
                color = decor.glassStrong,
                border = BorderStroke(1.dp, decor.glassBorder),
                modifier = Modifier.fillMaxWidth().padding(top = NovaSpace.s),
            ) {
                Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = successColor(), modifier = Modifier.size(18.dp))
                    Column(Modifier.weight(1f).padding(start = 8.dp)) {
                        Text("Операция записана", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(created.type.titleRu, style = MaterialTheme.typography.titleSmall)
                    }
                    TextButton(onClick = { onOpenRecord(created.type) }) { Text("Открыть", style = MaterialTheme.typography.labelLarge) }
                }
            }
        }
        meta?.let { text ->
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = NovaSpace.xs)) {
                Icon(
                    if (ok) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline,
                    contentDescription = null,
                    tint = if (ok) successColor() else MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(14.dp),
                )
                Text(text, style = captionStyle(), modifier = Modifier.padding(start = 6.dp))
            }
        }
    }
}

internal fun greeting(): String = when (LocalTime.now().hour) {
    in 5..11 -> "Доброе утро"
    in 12..16 -> "Добрый день"
    in 17..22 -> "Добрый вечер"
    else -> "Доброй ночи"
}

/** Данные вернули из отложенной копии: говорим об этом прямо, а не молчим. */
@Composable
internal fun RecoveryCard() {
    val stamp by ai.nova.app.data.DatabaseFactory.recovered.collectAsStateWithLifecycle()
    var hidden by remember { mutableStateOf(false) }
    val at = stamp ?: return
    if (hidden) return
    // «18 ноября, 15:19» — дата по-русски, чтобы не было «18 ноябрь».
    val when_ = remember(at) {
        val zone = java.time.ZoneId.systemDefault()
        val time = java.time.Instant.ofEpochMilli(at.toLong()).atZone(zone)
        RuFormat.dateFull(time.toLocalDate(), java.time.LocalDate.now(zone)).replaceFirstChar { it.uppercase() } +
            ", " + RuFormat.time(time.toLocalTime())
    }
    Surface(
        shape = RoundedCornerShape(NovaRadius.card),
        color = MaterialTheme.colorScheme.primaryContainer,
        modifier = Modifier.fillMaxWidth().padding(horizontal = NovaSpace.screen, vertical = NovaSpace.xs),
    ) {
        Column(Modifier.padding(start = NovaSpace.l, end = NovaSpace.s, top = NovaSpace.m, bottom = NovaSpace.xs)) {
            Text("Записи восстановлены", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onPrimaryContainer)
            Text(
                "После обновления база не открылась, поэтому Нова вернула данные из копии от $when_.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.padding(top = 2.dp, end = NovaSpace.s),
            )
            TextButton(onClick = { hidden = true }) { Text("Хорошо") }
        }
    }
}

/** Разрешение на микрофон не выдано (например, после переустановки) — предлагаем включить, текст работает всегда. */
@Composable
internal fun MicAccessCard(onEnable: () -> Unit) {
    val context = LocalContext.current
    val resume = rememberResumeTick()
    val granted = remember(resume) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    }
    if (granted) return
    Surface(
        shape = RoundedCornerShape(NovaRadius.card),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth().padding(horizontal = NovaSpace.screen, vertical = NovaSpace.xs),
    ) {
        Column(Modifier.padding(start = NovaSpace.l, end = NovaSpace.s, top = NovaSpace.m, bottom = NovaSpace.xs)) {
            Text("Микрофон выключен", style = MaterialTheme.typography.titleSmall)
            Text(
                "Разрешение на микрофон не выдано, поэтому голосом Нова не услышит. Написать текстом можно в любой момент.",
                style = captionStyle(),
                modifier = Modifier.padding(top = 2.dp, end = NovaSpace.s),
            )
            TextButton(onClick = onEnable) { Text("Включить микрофон") }
        }
    }
}

/** Индикатор режима работы: «На устройстве», «Облако Нова» — тонкая обводка, без заливки. */
@Composable
internal fun ModeChip(text: String, icon: ImageVector, onClick: () -> Unit) {
    Row(
        Modifier.clip(CircleShape).clickable(onClick = onClick)
            .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(6.dp))
        Text(
            text,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 124.dp),
        )
    }
}

/** Готовая фраза: нажатие выполняет команду. [gradient] — акцентная плашка главной, как у обновления. */
@Composable
internal fun Suggestion(text: String, modifier: Modifier = Modifier, gradient: Boolean = false, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(NovaRadius.pill)
    Surface(
        onClick = onClick,
        shape = shape,
        color = if (gradient) Color.Transparent else MaterialTheme.colorScheme.surfaceContainerHigh,
        interactionSource = interaction,
        modifier = modifier.pressScale(interaction),
    ) {
        val foreground = if (gradient) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
        Box(
            if (gradient) {
                Modifier.background(
                    Brush.linearGradient(listOf(MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.tertiary)),
                ).border(1.dp, Color.White.copy(alpha = 0.18f), shape)
            } else {
                Modifier
            },
        ) {
            Text(
                text,
                style = if (gradient) MaterialTheme.typography.labelMedium else MaterialTheme.typography.labelLarge,
                color = foreground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = if (gradient) 14.dp else NovaSpace.l, vertical = if (gradient) 7.dp else 10.dp)
                    .widthIn(max = 260.dp),
            )
        }
    }
}

/** Подпись дня над сообщениями: «Сегодня», «Вчера», «Пятница, 12 сентября». */
@Composable
private fun DayHeader(day: java.time.LocalDate) {
    val today = java.time.LocalDate.now()
    val ru = java.util.Locale.forLanguageTag("ru")
    val text = when (day) {
        today -> "Сегодня"
        today.minusDays(1) -> "Вчера"
        else -> {
            val pattern = if (day.year == today.year) "EEEE, d MMMM" else "d MMMM yyyy"
            java.time.format.DateTimeFormatter.ofPattern(pattern, ru).format(day).replaceFirstChar { it.uppercase() }
        }
    }
    Box(Modifier.fillMaxWidth().padding(vertical = NovaSpace.m), contentAlignment = Alignment.Center) {
        Text(text, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/**
 * Сообщение: свой ответ справа с заливкой, ответ Новы слева на карточке.
 * Ответ Новы разбирается как Markdown, поэтому списки и ссылки приходят читаемыми.
 */
@Composable
private fun MessageBubble(text: String, mine: Boolean, time: String?, fresh: Boolean = false, reading: Boolean = false) {
    // Появление — только прозрачностью и сдвигом: AnimatedVisibility начинает элемент с нулевой высоты,
    // и LazyColumn теряет высоту всего разговора — список не прокручивается к последнему сообщению.
    val appear = remember { Animatable(if (fresh) 0f else 1f) }
    LaunchedEffect(Unit) { if (appear.value < 1f) appear.animateTo(1f, tween(200)) }
    Box(Modifier.graphicsLayer { alpha = appear.value; translationY = (1f - appear.value) * 24f }) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = NovaSpace.screen, vertical = NovaSpace.xs),
            horizontalAlignment = if (mine) Alignment.End else Alignment.Start,
        ) {
            if (mine) {
                LinkText(
                    text,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.widthIn(max = 300.dp)
                        .clip(RoundedCornerShape(NovaRadius.bubble, NovaRadius.bubble, 6.dp, NovaRadius.bubble))
                        .background(LocalNovaDecor.current.accentGradient)
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                )
            } else {
                // Карточки товаров лежат в истории служебными строками: показываем их отдельно, а из текста убираем.
                val decoded = remember(text) { ai.nova.core.shopping.ShoppingCards.decode(text) }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
                    AssistantOrb(OrbMode.IDLE, 0f, size = 30.dp)
                    Column(horizontalAlignment = Alignment.Start) {
                        MarkdownText(
                            decoded.text,
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.widthIn(max = 306.dp)
                                .clip(RoundedCornerShape(NovaRadius.bubble, NovaRadius.bubble, NovaRadius.bubble, 6.dp))
                                .background(LocalNovaDecor.current.glassStrong)
                                .border(1.dp, LocalNovaDecor.current.glassBorder, RoundedCornerShape(NovaRadius.bubble, NovaRadius.bubble, NovaRadius.bubble, 6.dp))
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                        )
                        if (decoded.products.isNotEmpty()) ProductCards(decoded.products)
                    }
                }
            }
            time?.let {
                Text(it, style = captionStyle(), modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp))
            }
            // Говорит вслух: волна под ответом — единственный признак, слова «говорю» не нужны.
            if (reading) {
                SpeakingWave(
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    height = 12.dp,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                )
            }
        }
    }
}

/**
 * Найденные товары под ответом: номер, название, цена, оценка и площадка.
 * Номер нужен для голоса: «положи второй в корзину». Касание открывает карточку товара.
 */
@Composable
private fun ProductCards(products: List<ai.nova.core.shopping.ShoppingProduct>) {
    val uri = androidx.compose.ui.platform.LocalUriHandler.current
    Column(Modifier.padding(top = NovaSpace.s).widthIn(max = 320.dp)) {
        products.forEachIndexed { index, product ->
            Row(
                Modifier.fillMaxWidth()
                    .padding(vertical = 3.dp)
                    .clip(RoundedCornerShape(NovaRadius.card))
                    .clickable { runCatching { uri.openUri(product.url) } }
                    .padding(horizontal = NovaSpace.m, vertical = NovaSpace.s),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "${index + 1}",
                    style = captionStyle(),
                    modifier = Modifier.width(20.dp),
                )
                ai.nova.app.ui.components.ProductThumb(
                    url = product.imageUrl,
                    contentDescription = product.title,
                )
                Spacer(Modifier.width(NovaSpace.s))
                Column(Modifier.weight(1f)) {
                    Text(
                        product.title,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(product.priceLabel, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                        product.ratingLabel?.let {
                            Text("  $it", style = captionStyle(), maxLines = 1)
                        }
                    }
                }
                Text(product.marketplace.title, style = captionStyle(), maxLines = 1)
            }
        }
    }
}

/**
 * Ответ печатается на глазах, как набранный: текст растёт в пузыре, а волна рядом означает,
 * что Нова его уже читает вслух. Так видно и работу, и речь — без слов «думаю» и «говорю».
 */
@Composable
private fun LiveAnswerBubble(text: String, reading: Boolean) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = NovaSpace.screen, vertical = NovaSpace.xs),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.Top,
    ) {
        AssistantOrb(if (reading) OrbMode.LISTENING else OrbMode.THINKING, 0f, size = 30.dp)
        Column(horizontalAlignment = Alignment.Start) {
            MarkdownText(
                text,
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.widthIn(max = 306.dp)
                    .clip(RoundedCornerShape(NovaRadius.bubble, NovaRadius.bubble, NovaRadius.bubble, 6.dp))
                    .background(LocalNovaDecor.current.glassStrong)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
            )
            if (reading) {
                SpeakingWave(
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    height = 12.dp,
                    modifier = Modifier.padding(start = 14.dp, top = 4.dp),
                )
            }
        }
    }
}

/**
 * Нова думает: ответ ещё считается, текста нет — в пузыре идут круги, без слов.
 * Волна здесь врала: она означала «говорит», хотя человек слышал тишину.
 */
@Composable
private fun ThinkingBubble() {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = NovaSpace.screen, vertical = NovaSpace.xs),
        horizontalArrangement = Arrangement.Start,
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
            AssistantOrb(OrbMode.THINKING, 0f, size = 30.dp)
            Row(
                Modifier.clip(RoundedCornerShape(NovaRadius.bubble, NovaRadius.bubble, NovaRadius.bubble, 6.dp))
                    .background(LocalNovaDecor.current.glassStrong)
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ThinkingPulse(color = MaterialTheme.colorScheme.onSurfaceVariant, size = 16.dp)
                Text("Nova думает…", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun ChatInputBar(
    value: String,
    onChange: (String) -> Unit,
    active: Boolean,
    autoFocus: Boolean = false,
    onSend: () -> Unit,
    onMic: () -> Unit,
) {
    val focus = remember { androidx.compose.ui.focus.FocusRequester() }
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    LaunchedEffect(autoFocus) {
        if (autoFocus) {
            delay(250) // окно чата ещё выезжает
            runCatching { focus.requestFocus() }
            keyboard?.show()
        }
    }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = NovaSpace.screen).padding(top = NovaSpace.xs, bottom = NovaSpace.m),
        verticalAlignment = Alignment.Bottom,
    ) {
        Row(
            Modifier.weight(1f).heightIn(min = NovaSize.field)
                .clip(RoundedCornerShape(24.dp))
                .background(LocalNovaDecor.current.glassStrong)
                .border(1.dp, LocalNovaDecor.current.glassBorder, RoundedCornerShape(24.dp))
                .padding(start = NovaSpace.l, end = NovaSpace.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.weight(1f).padding(vertical = 14.dp)) {
                if (value.isEmpty()) {
                    Text("Сообщение Нове", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                BasicTextField(
                    value = value,
                    onValueChange = onChange,
                    maxLines = 5,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { onSend() }),
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                )
            }
            if (value.isNotBlank()) {
                IconButton(onClick = onSend) { Icon(Icons.AutoMirrored.Rounded.Send, contentDescription = "Отправить", tint = MaterialTheme.colorScheme.primary) }
            }
        }
        Spacer(Modifier.width(NovaSpace.s))
        RoundButton(if (active) Icons.Rounded.Stop else Icons.Rounded.Mic, if (active) "Остановить" else "Говорить", onMic)
    }
}

@Composable
private fun RoundButton(icon: ImageVector, description: String, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val stop = icon == Icons.Rounded.Stop
    val decor = LocalNovaDecor.current
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = if (stop) MaterialTheme.colorScheme.primary else decor.glassStrong,
        contentColor = if (stop) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(1.dp, decor.glassBorder),
        interactionSource = interaction,
        modifier = Modifier.size(52.dp).pressScale(interaction),
    ) {
        // Микрофон ↔ стоп — плавная смена значка.
        Crossfade(targetState = icon, label = "mic", modifier = Modifier.fillMaxSize()) { i ->
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Icon(i, contentDescription = description, modifier = Modifier.size(24.dp))
            }
        }
    }
}
