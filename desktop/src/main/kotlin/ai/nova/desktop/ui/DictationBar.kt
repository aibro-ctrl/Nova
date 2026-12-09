package ai.nova.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.rememberWindowState
import ai.nova.desktop.Dictation
import ai.nova.desktop.DesktopContainer
import java.awt.GraphicsEnvironment

private const val BAR_WIDTH = 780
private const val BAR_HEIGHT = 380

/**
 * Полоска диктовки поверх всех окон: видно, что Нова слышит, и куда пойдёт текст.
 *
 * Окно не забирает фокус во время диктовки — иначе Ctrl+V вставлял бы текст в саму Нову, а не в
 * письмо или документ, где человек работает. После окончания окно остаётся с полным текстом и
 * становится обычным — его можно прокрутить, выделить и закрыть.
 */
@Composable
fun DictationBar(c: DesktopContainer, dark: Boolean, accent: Accent) {
    val state by c.dictation.state.collectAsState()
    if (state is Dictation.State.Idle) return
    val area = GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds
    val windowState = rememberWindowState(
        size = DpSize(BAR_WIDTH.dp, BAR_HEIGHT.dp),
        position = WindowPosition(((area.x + (area.width - BAR_WIDTH) / 2)).dp, (area.y + 40).dp),
    )
    Window(
        onCloseRequest = { c.dictation.toggle() },
        state = windowState,
        title = "Диктовка",
        undecorated = true,
        transparent = true,
        resizable = true,
        alwaysOnTop = true,
        // Во время записи фокус остаётся в чужом окне; готовый текст можно листать и выделять.
        focusable = state is Dictation.State.Done,
    ) {
        NovaTheme(dark, accent) { DictationBody(state) { c.dictation.toggle() } }
    }
}

@Composable
private fun DictationBody(state: Dictation.State, onStop: () -> Unit) {
    val level = (state as? Dictation.State.Listening)?.level ?: 0f
    val mode = when (state) {
        is Dictation.State.Listening -> OrbMode.LISTENING
        is Dictation.State.Error -> OrbMode.ERROR
        else -> OrbMode.THINKING
    }
    val title = when (state) {
        is Dictation.State.Listening -> "Диктовка"
        is Dictation.State.Done -> if (state.saved) "Диктовка · сохранено в заметки" else "Диктовка"
        is Dictation.State.Error -> "Диктовка не получилась"
        else -> "Диктовка"
    }
    val live = when (state) {
        is Dictation.State.Listening -> listOf(state.said, state.partial)
            .filter { it.isNotBlank() }.joinToString(" ").trim()
        else -> ""
    }
    val body = when (state) {
        is Dictation.State.Preparing ->
            state.percent?.let { "Готовлю слух… $it%" } ?: "Готовлю слух…"
        is Dictation.State.Listening -> live.ifBlank { "Говорите — текст появится там, где стоит курсор, и здесь целиком." }
        is Dictation.State.Done -> state.text
        is Dictation.State.Error -> state.message
        Dictation.State.Idle -> ""
    }
    val hint = when (state) {
        is Dictation.State.Listening -> "Ctrl+Alt+D — закончить. После паузы остановлюсь сама."
        is Dictation.State.Done -> "Ctrl+Alt+D — закрыть. Полный текст сохранён в заметках Нова."
        is Dictation.State.Error -> "Нажмите Ctrl+Alt+D, чтобы попробовать ещё раз."
        else -> "Секунду…"
    }
    val scroll = rememberScrollState()
    // Во время диктовки держим в поле зрения последние слова; готовый текст читаем с начала.
    LaunchedEffect(body) {
        if (state is Dictation.State.Listening) scroll.animateScrollTo(scroll.maxValue)
    }
    Box(
        Modifier.fillMaxWidth().fillMaxHeight()
            .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(18.dp))
            .padding(18.dp),
    ) {
        Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Orb(52.dp, level = level, mode = mode)
            Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                Text(
                    body,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f).fillMaxWidth()
                        .verticalScroll(scroll)
                        .widthIn(max = (BAR_WIDTH - 140).dp),
                )
                Text(
                    hint,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            // Окно во время записи не берёт фокус, поэтому закрыть его можно только зная про кнопку.
            Box(
                Modifier.clip(RoundedCornerShape(50)).clickable { onStop() }.padding(6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Rounded.Close,
                    contentDescription = "Закончить диктовку",
                    tint = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
        if (state is Dictation.State.Listening) {
            LinearProgressIndicator(
                progress = { level.coerceIn(0f, 1f) },
                modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth(),
            )
        }
    }
}
