package ai.nova.desktop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.rememberWindowState
import ai.nova.desktop.DesktopContainer
import ai.nova.desktop.SystemPaste
import ai.nova.desktop.voice.VoiceController
import kotlinx.coroutines.launch
import java.awt.GraphicsEnvironment

private const val QUICK_WIDTH = 680
private const val QUICK_HEIGHT = 300

/**
 * Быстрое окно поверх всех программ: Ctrl+Alt+Пробел — спросил, получил ответ, закрыл.
 *
 * Главное отличие от основного окна — ничего не нужно искать: окно появляется там, где человек
 * работает, и текст ответа можно сразу вставить в открытое письмо или документ.
 */
@Composable
fun QuickAsk(
    c: DesktopContainer,
    dark: Boolean,
    accent: Accent,
    open: Boolean,
    seed: String?,
    targetWindow: Long?,
    onClose: () -> Unit,
    onOpenApp: () -> Unit,
) {
    if (!open) return
    val area = GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds
    val state = rememberWindowState(
        size = DpSize(QUICK_WIDTH.dp, QUICK_HEIGHT.dp),
        position = WindowPosition(
            ((area.x + (area.width - QUICK_WIDTH) / 2).coerceAtLeast(area.x)).dp,
            (area.y + 90).dp,
        ),
    )
    Window(
        onCloseRequest = onClose,
        state = state,
        title = "Нова",
        undecorated = true,
        transparent = true,
        resizable = false,
        alwaysOnTop = true,
    ) {
        NovaTheme(dark, accent) { QuickAskBody(c, seed, targetWindow, onClose, onOpenApp) }
    }
}

@Composable
private fun QuickAskBody(
    c: DesktopContainer,
    seed: String?,
    targetWindow: Long?,
    onClose: () -> Unit,
    onOpenApp: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val focus = remember { FocusRequester() }
    var input by remember { mutableStateOf("") }
    var answer by remember { mutableStateOf("") }
    var working by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }
    val voice by c.voice.state.collectAsState()

    // Текст из буфера подставляем сразу: «спросить про скопированное» — самый частый сценарий на ПК.
    LaunchedEffect(seed) { if (!seed.isNullOrBlank()) input = seed }
    LaunchedEffect(Unit) { focus.requestFocus() }
    // Голосовой ответ приходит через тот же движок — показываем его в окне, а не только слышим.
    LaunchedEffect(Unit) {
        c.lastReply.collect { r -> r?.let { answer = it.text } }
    }

    fun send() {
        val text = input.trim()
        if (text.isEmpty() || working) return
        working = true
        note = null
        scope.launch {
            c.send(text)?.let { answer = it.text }
            working = false
            input = ""
        }
    }

    val listening = voice is VoiceController.State.Listening || voice is VoiceController.State.Preparing
    val caption = when (val v = voice) {
        is VoiceController.State.Listening -> v.partial.ifBlank { "Слушаю…" }
        is VoiceController.State.Thinking -> "Думаю…"
        is VoiceController.State.Preparing -> "Готовлю слух…"
        is VoiceController.State.Speaking -> "Говорю…"
        is VoiceController.State.Error -> v.message
        VoiceController.State.Idle -> null
    }

    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(20.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.fillMaxWidth().padding(18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    modifier = Modifier.weight(1f).focusRequester(focus).onPreviewKeyEvent { e ->
                        if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        when (e.key) {
                            Key.Escape -> { onClose(); true }
                            Key.Enter -> { send(); true }
                            else -> false
                        }
                    },
                    placeholder = { Text("Спросите Нову или скажите голосом…") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { send() }),
                    shape = RoundedCornerShape(14.dp),
                )
                Spacer(Modifier.width(6.dp))
                IconButton(onClick = { c.voice.toggle() }) {
                    Icon(
                        if (listening) Icons.Rounded.Stop else Icons.Rounded.Mic,
                        contentDescription = "Голос",
                        tint = MaterialTheme.colorScheme.onSurface,
                    )
                }
                // Закрыть окно можно и мышью: раньше был только Esc, а окно без рамки — крестика нет.
                IconButton(onClick = onClose) {
                    Icon(Icons.Rounded.Close, contentDescription = "Закрыть", tint = MaterialTheme.colorScheme.onSurface)
                }
            }

            (caption ?: note)?.let { text ->
                Text(
                    text,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp, start = 4.dp),
                )
            }

            if (answer.isNotBlank()) {
                Spacer(Modifier.height(12.dp))
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth().heightIn(max = 150.dp),
                ) {
                    Text(
                        answer,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(12.dp).verticalScroll(rememberScrollState()),
                    )
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    GhostButton("Скопировать", {
                        note = if (SystemPaste.write(answer)) "Скопировала" else "Не получилось скопировать"
                    }, icon = Icons.Rounded.ContentCopy)
                    GhostButton("Вставить в окно", {
                        note = if (SystemPaste.paste(answer, targetWindow)) "Вставила в активное окно" else "Скопировала — вставьте сами (Ctrl+V)"
                    }, icon = Icons.Rounded.ContentPaste)
                    Spacer(Modifier.weight(1f))
                    GhostButton("Открыть Нова", onOpenApp, icon = Icons.AutoMirrored.Rounded.OpenInNew)
                }
            } else {
                Spacer(Modifier.height(10.dp))
                Text(
                    "Ctrl+Alt+Пробел — открыть, Esc — закрыть. Shift+Enter — перенос строки.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
