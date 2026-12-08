package ai.nova.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.rememberWindowState
import ai.nova.desktop.Dictation
import ai.nova.desktop.DesktopContainer
import java.awt.GraphicsEnvironment

private const val BAR_WIDTH = 640
private const val BAR_HEIGHT = 176

/**
 * Полоска диктовки поверх всех окон: видно, что Нова слышит, и куда пойдёт текст.
 *
 * Окно не забирает фокус — иначе Ctrl+V вставлял бы текст в саму Нову, а не в письмо или документ,
 * где человек работает. Закончить можно тем же сочетанием (Ctrl+Alt+D) или пунктом в трее.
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
        onCloseRequest = { c.dictation.stop() },
        state = windowState,
        title = "Диктовка",
        undecorated = true,
        transparent = true,
        resizable = false,
        alwaysOnTop = true,
        // Фокус остаётся в чужом окне: текст вставляется туда, а не в Нову.
        focusable = false,
    ) {
        NovaTheme(dark, accent) { DictationBody(state) { c.dictation.stop() } }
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
        is Dictation.State.Error -> "Диктовка не получилась"
        else -> "Диктовка"
    }
    val body = when (state) {
        is Dictation.State.Preparing ->
            state.percent?.let { "Готовлю слух… $it%" } ?: "Готовлю слух…"
        is Dictation.State.Listening -> state.partial.ifBlank { state.said }.ifBlank { "Говорите — текст появится там, где стоит курсор." }
        is Dictation.State.Error -> state.message
        Dictation.State.Idle -> ""
    }
    val hint = when (state) {
        is Dictation.State.Listening -> "Ctrl+Alt+D — закончить. Замолчите на пару секунд, и я остановлюсь сама."
        is Dictation.State.Error -> "Нажмите Ctrl+Alt+D, чтобы попробовать ещё раз."
        else -> "Секунду…"
    }
    Box(
        Modifier.fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(18.dp))
            .padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Orb(48.dp, level = level, mode = mode)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
                Text(
                    body,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = (BAR_WIDTH - 120).dp),
                )
                // Подсказка важнее текста: раньше она обрывалась на «…», и было непонятно, как закончить.
                Text(
                    hint,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                )
            }
            // Окно не берёт фокус, поэтому закрыть его сочетанием можно только зная про него — нужна кнопка.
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
