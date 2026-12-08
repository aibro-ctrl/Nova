package ai.nova.desktop.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollbarStyle
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.utf16CodePoint
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog

/** Карточка: поверхность с тонкой рамкой и скруглением 16. */
@Composable
fun Panel(modifier: Modifier = Modifier, padding: Dp = 20.dp, content: @Composable ColumnScope.() -> Unit) {
    val p = palette
    Column(
        modifier.clip(RoundedCornerShape(16.dp)).background(p.surface).border(1.dp, p.outline, RoundedCornerShape(16.dp)).padding(padding),
        content = content,
    )
}

@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) =
    Text(text, style = MaterialTheme.typography.labelMedium, color = palette.muted, modifier = modifier.padding(bottom = NovaSpace.s))

/** Заголовок страницы с подзаголовком и действиями справа. */
@Composable
fun PageHeader(title: String, subtitle: String? = null, actions: @Composable RowScope.() -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(bottom = NovaSpace.l), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.headlineMedium)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodyMedium.copy(color = palette.muted), modifier = Modifier.padding(top = 4.dp))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically, content = actions)
    }
}

/** Кнопка с градиентом (главное действие). */
@Composable
fun AccentButton(text: String, onClick: () -> Unit, enabled: Boolean = true, icon: ImageVector? = null, modifier: Modifier = Modifier) {
    val p = palette
    Row(
        modifier.heightIn(min = 42.dp).clip(RoundedCornerShape(NovaRadius.button))
            .background(if (enabled) p.accent else p.surfaceHover)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = NovaSpace.l, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (icon != null) Icon(icon, null, tint = if (enabled) p.onAccent else p.faint, modifier = Modifier.size(18.dp))
        Text(text, style = MaterialTheme.typography.labelLarge.copy(color = if (enabled) p.onAccent else p.faint))
    }
}

/** Вторичная кнопка: прозрачная с рамкой. */
@Composable
fun GhostButton(text: String, onClick: () -> Unit, icon: ImageVector? = null, danger: Boolean = false, enabled: Boolean = true, modifier: Modifier = Modifier) {
    val p = palette
    val src = remember { MutableInteractionSource() }
    val hovered by src.collectIsHoveredAsState()
    val color = if (danger) p.danger else p.text
    Row(
        modifier.heightIn(min = 42.dp).clip(RoundedCornerShape(NovaRadius.button))
            .background(if (hovered && enabled) p.surfaceHover else Color.Transparent)
            .border(1.dp, p.outline, RoundedCornerShape(NovaRadius.button))
            .hoverable(src).clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = NovaSpace.l, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (icon != null) Icon(icon, null, tint = if (enabled) color else p.faint, modifier = Modifier.size(17.dp))
        Text(text, style = MaterialTheme.typography.labelLarge.copy(color = if (enabled) color else p.faint))
    }
}

/** Круглая кнопка-значок с подсветкой при наведении. */
@Composable
fun IconCircle(icon: ImageVector, description: String, onClick: () -> Unit, size: Dp = 36.dp, tint: Color? = null, background: Color? = null, enabled: Boolean = true) {
    val p = palette
    val src = remember { MutableInteractionSource() }
    val hovered by src.collectIsHoveredAsState()
    Box(
        Modifier.size(size).clip(CircleShape)
            .background(background ?: if (hovered && enabled) p.surfaceHover else Color.Transparent)
            .hoverable(src).clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, description, tint = tint ?: if (enabled) p.muted else p.faint, modifier = Modifier.size(size * 0.5f)) }
}

/** Поле ввода в стиле Нова: подпись сверху, мягкий фон, рамка-акцент при фокусе. [onSubmit] — Enter. */
@Composable
fun Field(
    value: String, onChange: (String) -> Unit, label: String?, placeholder: String = "", secret: Boolean = false,
    modifier: Modifier = Modifier, lines: Int = 1, onSubmit: (() -> Unit)? = null, focusRequester: FocusRequester? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val p = palette
    val src = remember { MutableInteractionSource() }
    val focused by src.collectIsFocusedAsState()
    val border by animateColorAsState(if (focused) p.accent.copy(alpha = 0.8f) else p.outline, tween(150))
    Column(modifier) {
        if (label != null) Text(label, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(bottom = 6.dp))
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(NovaRadius.field)).background(p.surfaceHigh).border(1.dp, border, RoundedCornerShape(NovaRadius.field))
                .padding(horizontal = 14.dp, vertical = 11.dp),
            verticalAlignment = if (lines > 1) Alignment.Top else Alignment.CenterVertically,
        ) {
            Box(Modifier.weight(1f).then(if (lines > 1) Modifier.heightIn(min = (20 * lines).dp) else Modifier)) {
                if (value.isEmpty()) Text(placeholder, style = MaterialTheme.typography.bodyMedium.copy(color = p.faint))
                BasicTextField(
                    value, onChange, singleLine = lines == 1, maxLines = if (lines == 1) 1 else 30,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = p.text),
                    cursorBrush = SolidColor(p.accent), visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
                    interactionSource = src,
                    modifier = Modifier.fillMaxWidth()
                        .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
                        .onPreviewKeyEvent { e ->
                            val enter = e.key == Key.Enter || e.key == Key.NumPadEnter
                            if (onSubmit != null && enter && e.type == KeyEventType.KeyDown && (lines == 1 || e.isCtrlPressed)) { onSubmit(); true } else false
                        },
                )
            }
            if (trailing != null) { Spacer(Modifier.width(8.dp)); trailing() }
        }
    }
}

/**
 * Поле сочетания клавиш: нажали на него — оно ждёт, пока вы нажмёте сочетание, и просит подтвердить.
 *
 * Раньше сюда писали текст руками («Ctrl+Alt+Space»), и опечатка молча выключала сочетание.
 * Теперь сочетание просто нажимают: поле показывает, что уже зажато, берёт клавишу и ждёт
 * «Сохранить» (или Enter). Esc — отмена, прежнее значение остаётся.
 *
 * [onCaptureChange] сообщает «начали/закончили запись»: пока идёт запись, глобальные сочетания
 * отпускаются, иначе занятое системой сочетание до окна не доходит.
 */
@Composable
fun HotkeyField(
    label: String,
    value: String,
    onSave: (String) -> Unit,
    hint: String? = null,
    onCaptureChange: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val p = palette
    var capturing by remember { mutableStateOf(false) }
    var captured by remember { mutableStateOf<String?>(null) }
    var live by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }
    val focus = remember { FocusRequester() }

    fun stop() {
        if (capturing) onCaptureChange(false)
        capturing = false
        captured = null
        live = ""
        message = null
    }
    fun start() {
        if (capturing) return
        onCaptureChange(true)
        capturing = true
        captured = null
        live = ""
        message = null
    }

    // Захваченное сочетание читаем один раз на кадр: значение состояния меняется из обработчика клавиш.
    val pending = captured
    LaunchedEffect(capturing) { if (capturing) runCatching { focus.requestFocus() } }

    Column(modifier) {
        Text(label, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(bottom = 6.dp))
        Row(
            Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(NovaRadius.field))
                .background(if (capturing) p.surfaceHover else p.surfaceHigh)
                .border(1.dp, if (capturing) p.accent.copy(alpha = 0.8f) else p.outline, RoundedCornerShape(NovaRadius.field))
                .then(if (capturing) Modifier.focusRequester(focus).focusable() else Modifier.clickable { start() })
                .onPreviewKeyEvent { e -> if (capturing) captureKey(e, { live = it }, { captured = it }, { message = it }) else false }
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val shown = when {
                pending != null -> pending
                capturing -> live.ifBlank { "Нажмите сочетание…" }
                else -> value
            }
            Text(
                shown,
                style = MaterialTheme.typography.bodyMedium.copy(
                    color = when {
                        message != null -> p.danger
                        capturing && pending == null -> p.muted
                        else -> p.text
                    },
                    fontWeight = if (pending != null) FontWeight.SemiBold else null,
                ),
                modifier = Modifier.weight(1f),
            )
            when {
                pending != null -> {
                    GhostButton("Отмена", { stop() })
                    Spacer(Modifier.width(8.dp))
                    AccentButton("Сохранить", { onSave(pending); stop() })
                }
                capturing -> GhostButton("Отмена", { stop() })
                else -> Text("Изменить", style = MaterialTheme.typography.labelLarge.copy(color = p.accent))
            }
        }
        val note = when {
            message != null -> message
            pending != null -> "Enter — сохранить, Esc — отмена."
            capturing -> "Зажмите Ctrl, Alt или Win и нажмите клавишу. Esc — отмена."
            else -> hint
        }
        if (note != null) {
            Text(
                note,
                style = MaterialTheme.typography.bodySmall,
                color = if (message != null) p.danger else p.muted,
                modifier = Modifier.padding(top = 6.dp),
            )
        }
    }
}

/**
 * Разбор нажатия в поле сочетания. Возвращает true всегда, пока идёт запись: иначе клавиша
 * сработает как команда интерфейса (Space прокрутит список) вместо того, чтобы попасть в сочетание.
 */
private fun captureKey(
    e: androidx.compose.ui.input.key.KeyEvent,
    onLive: (String) -> Unit,
    onCaptured: (String) -> Unit,
    onProblem: (String?) -> Unit,
): Boolean {
    if (e.type != KeyEventType.KeyDown) return true
    if (e.key == Key.Escape) return false
    val ctrl = e.isCtrlPressed
    val alt = e.isAltPressed
    val shift = e.isShiftPressed
    val win = e.isMetaPressed
    val name = hotkeyKeyName(e)
    if (name == null) {
        // Нажали только модификатор — показываем, что уже зажато, и ждём клавишу.
        val prefix = listOfNotNull(
            "Ctrl".takeIf { ctrl }, "Alt".takeIf { alt }, "Shift".takeIf { shift }, "Win".takeIf { win },
        ).joinToString("+")
        onLive(if (prefix.isEmpty()) "" else "$prefix+…")
        return true
    }
    val combo = ai.nova.desktop.HotkeyCombo.describe(ctrl, alt, shift, win, name)
    if (combo == null) {
        onProblem("Нужен хотя бы Ctrl, Alt или Win — иначе сочетание перехватит обычный ввод. Попробуйте ещё раз.")
        return true
    }
    onProblem(null)
    onCaptured(combo)
    return true
}

/** Клавиши-модификаторы: их нажатие ничего не завершает, поле ждёт настоящую клавишу. */
private val MODIFIER_KEYS = setOf(
    Key.CtrlLeft, Key.CtrlRight, Key.AltLeft, Key.AltRight, Key.ShiftLeft, Key.ShiftRight, Key.MetaLeft, Key.MetaRight,
    Key.CapsLock, Key.NumLock, Key.ScrollLock, Key.Function,
)

/** Служебные клавиши так, как их понимает [ai.nova.desktop.HotkeyCombo.parse]. */
private val SPECIAL_KEYS = mapOf(
    Key.Spacebar to "SPACE", Key.Enter to "ENTER", Key.NumPadEnter to "ENTER", Key.Tab to "TAB",
    Key.DirectionLeft to "LEFT", Key.DirectionUp to "UP", Key.DirectionRight to "RIGHT", Key.DirectionDown to "DOWN",
    Key.Insert to "INSERT", Key.Delete to "DELETE", Key.MoveHome to "HOME", Key.MoveEnd to "END",
    Key.PageUp to "PAGEUP", Key.PageDown to "PAGEDOWN",
    Key.Minus to "MINUS", Key.Equals to "EQUALS", Key.Comma to "COMMA", Key.Period to "PERIOD",
    Key.Slash to "SLASH", Key.Semicolon to "SEMICOLON", Key.Apostrophe to "QUOTE", Key.Backslash to "BACKSLASH",
    Key.Grave to "BACKTICK", Key.LeftBracket to "LEFT_BRACKET", Key.RightBracket to "RIGHT_BRACKET",
)

private val FUNCTION_KEYS = listOf(
    Key.F1, Key.F2, Key.F3, Key.F4, Key.F5, Key.F6, Key.F7, Key.F8, Key.F9, Key.F10, Key.F11, Key.F12,
)

private val NUMPAD_KEYS = listOf(
    Key.NumPad0, Key.NumPad1, Key.NumPad2, Key.NumPad3, Key.NumPad4,
    Key.NumPad5, Key.NumPad6, Key.NumPad7, Key.NumPad8, Key.NumPad9,
)

private fun hotkeyKeyName(e: androidx.compose.ui.input.key.KeyEvent): String? {
    val key = e.key
    if (key in MODIFIER_KEYS) return null
    SPECIAL_KEYS[key]?.let { return it }
    FUNCTION_KEYS.indexOf(key).takeIf { it >= 0 }?.let { return "F${it + 1}" }
    NUMPAD_KEYS.indexOf(key).takeIf { it >= 0 }?.let { return "NUM$it" }
    val ch = e.utf16CodePoint
    return when {
        ch in 'a'.code..'z'.code || ch in 'A'.code..'Z'.code || ch in '0'.code..'9'.code ->
            ch.toChar().uppercaseChar().toString()
        else -> null
    }
}

/**
 * Окно подтверждения поверх экрана (удаление и т. п.). [danger] — красная кнопка.
 */
@Composable
fun ConfirmDialog(title: String, text: String, confirm: String, onConfirm: () -> Unit, onDismiss: () -> Unit, danger: Boolean = true) {
    NovaDialog(title, onDismiss) {
        Text(text, style = MaterialTheme.typography.bodyMedium.copy(color = palette.muted))
        Row(Modifier.fillMaxWidth().padding(top = 22.dp), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End)) {
            GhostButton("Отмена", onDismiss)
            if (danger) GhostButton(confirm, { onConfirm(); onDismiss() }, danger = true) else AccentButton(confirm, { onConfirm(); onDismiss() })
        }
    }
}

/** Диалог в стиле Нова: затемнение, карточка по центру, Esc и клик мимо — закрыть. */
@Composable
fun NovaDialog(title: String, onDismiss: () -> Unit, width: Dp = 440.dp, content: @Composable ColumnScope.() -> Unit) {
    val p = palette
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier.width(width).clip(RoundedCornerShape(NovaRadius.sheet)).background(p.surface).border(1.dp, p.outline, RoundedCornerShape(NovaRadius.sheet))
                .padding(24.dp),
        ) {
            Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(bottom = 12.dp))
            content()
        }
    }
}

/** Короткое сообщение внизу экрана: «Сохранила», «Не поняла, когда напомнить». Исчезает само. */
@Composable
fun Toast(message: Pair<Boolean, String>?, onTimeout: () -> Unit, modifier: Modifier = Modifier) {
    val p = palette
    LaunchedEffect(message) { if (message != null) { kotlinx.coroutines.delay(if (message.first) 3500 else 6000); onTimeout() } }
    AnimatedVisibility(message != null, enter = fadeIn() + slideInVertically { it / 2 }, exit = fadeOut(), modifier = modifier) {
        val (ok, text) = message ?: (true to "")
        Row(
            Modifier.widthIn(max = 560.dp).clip(RoundedCornerShape(NovaRadius.field)).background(p.surface).border(1.dp, p.outline, RoundedCornerShape(NovaRadius.field))
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(if (ok) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline, null, tint = if (ok) p.success else p.warning, modifier = Modifier.size(18.dp))
            Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(start = 10.dp))
        }
    }
}

/**
 * Ответ Новы с простой разметкой: **жирный** термин и названия разделов, «#» — заголовок, «-» — пункт.
 * Полноценный Markdown на компьютере не нужен: модели отвечают именно этой разметкой.
 */
fun markdownAnnotated(text: String, linkColor: Color = Color(0xFF3FB6AC)): AnnotatedString = buildAnnotatedString {
    text.replace("\r\n", "\n").split('\n').forEachIndexed { index, raw ->
        if (index > 0) append('\n')
        val line = raw.trimEnd()
        val heading = MD_HEADING.find(line)
        val bullet = MD_BULLET.containsMatchIn(line)
        val body = when {
            heading != null -> heading.groupValues[2]
            bullet -> line.trimStart().replaceFirst(MD_BULLET, "")
            else -> line
        }
        if (bullet) append("•  ")
        var pos = 0
        // Сначала ссылки [название](адрес): так источник в ответе занимает строку заголовка,
        // а не длинный адрес, и открывается нажатием — как на телефоне.
        MD_LINK.findAll(body).forEach { m ->
            boldWithLinks(body.substring(pos, m.range.first), linkColor)
            withLink(LinkAnnotation.Url(m.groupValues[2], TextLinkStyles(SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline)))) {
                append(m.groupValues[1])
            }
            pos = m.range.last + 1
        }
        boldWithLinks(body.substring(pos), linkColor)
    }
}

private val MD_HEADING = Regex("^(#{1,6})\\s+(.*)$")
private val MD_BULLET = Regex("^\\s*[-*•]\\s+")
private val MD_BOLD = Regex("\\*\\*(.+?)\\*\\*")
private val MD_LINK = Regex("\\[([^\\]]+)\\]\\((https?://[^)\\s]+)\\)")

/** Жирный внутри куска строки: ссылки и выделения встречаются в одной строке. */
private fun AnnotatedString.Builder.boldWithLinks(part: String, linkColor: Color) {
    var pos = 0
    MD_BOLD.findAll(part).forEach { m ->
        append(part.substring(pos, m.range.first))
        withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(m.groupValues[1]) }
        pos = m.range.last + 1
    }
    append(part.substring(pos))
}

/** Строка настройки: название, пояснение, переключатель. */
@Composable
fun ToggleRow(title: String, subtitle: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    val p = palette
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { onChange(!checked) }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 16.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 2.dp))
        }
        Switch(
            checked, onChange,
            colors = SwitchDefaults.colors(
                checkedTrackColor = p.accent, checkedThumbColor = p.onAccent, uncheckedTrackColor = p.surfaceHover,
                uncheckedThumbColor = p.muted, uncheckedBorderColor = Color.Transparent,
            ),
        )
    }
}

/** Переключатель вариантов «таблетками». */
@Composable
fun <T> Segmented(options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit, modifier: Modifier = Modifier) {
    val p = palette
    Row(modifier.clip(RoundedCornerShape(NovaRadius.field)).background(p.surfaceHigh).border(1.dp, p.outline, RoundedCornerShape(NovaRadius.field)).padding(4.dp)) {
        options.forEach { (value, title) ->
            val on = value == selected
            Box(
                Modifier.clip(RoundedCornerShape(NovaRadius.small)).background(if (on) p.surface else Color.Transparent)
                    .then(if (on) Modifier.border(1.dp, p.outline, RoundedCornerShape(9.dp)) else Modifier)
                    .clickable { onSelect(value) }.padding(horizontal = 14.dp, vertical = 7.dp),
            ) { Text(title, style = MaterialTheme.typography.labelLarge.copy(color = if (on) p.text else p.muted)) }
        }
    }
}

/** Чипы с переносом строк — для длинных наборов вариантов (категории трат). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun <T> FlowChips(options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit, modifier: Modifier = Modifier) {
    val p = palette
    FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { (value, title) ->
            val on = value == selected
            Box(
                Modifier.clip(RoundedCornerShape(NovaRadius.small)).background(if (on) p.accent.copy(alpha = 0.16f) else p.surfaceHigh)
                    .border(1.dp, if (on) p.accent.copy(alpha = 0.6f) else p.outline, RoundedCornerShape(10.dp))
                    .clickable { onSelect(value) }.padding(horizontal = 12.dp, vertical = 6.dp),
            ) { Text(title, style = MaterialTheme.typography.labelLarge.copy(color = if (on) p.accent else p.text)) }
        }
    }
}

/** Маленькая плашка: «AI», «офлайн», «сегодня». */
@Composable
fun Tag(text: String, color: Color? = null) {
    val p = palette
    val c = color ?: p.muted
    Text(
        text, style = MaterialTheme.typography.labelSmall.copy(color = c),
        modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(c.copy(alpha = 0.12f)).padding(horizontal = 7.dp, vertical = 3.dp),
    )
}

/** Пустой экран: значок, заголовок, подсказка. */
@Composable
fun EmptyState(icon: ImageVector, title: String, hint: String, modifier: Modifier = Modifier) {
    val p = palette
    Column(modifier.fillMaxWidth().padding(vertical = 56.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(56.dp).clip(RoundedCornerShape(16.dp)).background(p.surfaceHigh), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = p.muted, modifier = Modifier.size(26.dp))
        }
        Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 16.dp))
        Text(hint, style = MaterialTheme.typography.bodyMedium.copy(color = p.muted), modifier = Modifier.padding(top = 6.dp))
    }
}

/** Тонкая полоса прокрутки в цвет темы (видна на длинных списках, ярче при наведении). */
@Composable
fun scrollbarStyle(): ScrollbarStyle {
    val p = palette
    return ScrollbarStyle(
        minimalHeight = 32.dp, thickness = 6.dp, shape = RoundedCornerShape(3.dp), hoverDurationMillis = 250,
        unhoverColor = p.text.copy(alpha = 0.14f), hoverColor = p.text.copy(alpha = 0.32f),
    )
}

/** Тонкая полоса-разделитель. */
@Composable
fun Divider(modifier: Modifier = Modifier) = Box(modifier.fillMaxWidth().height(1.dp).background(palette.outline))
