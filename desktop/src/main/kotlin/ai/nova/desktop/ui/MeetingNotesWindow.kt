package ai.nova.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Article
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.rememberWindowState
import ai.nova.desktop.DesktopContainer
import ai.nova.desktop.MeetingNotes
import kotlinx.coroutines.delay

private const val NOTES_WIDTH = 620
private const val NOTES_HEIGHT = 520

/**
 * Окно записи встречи: одно нажатие — Нова слушает, второе — расшифровка превращается в заметку
 * с коротким резюме. Распознавание идёт на компьютере, звук никуда не отправляется.
 */
@Composable
fun MeetingNotesWindow(
    c: DesktopContainer,
    dark: Boolean,
    accent: Accent,
    open: Boolean,
    onClose: () -> Unit,
    onOpenNotes: () -> Unit,
) {
    if (!open) return
    val state = rememberWindowState(size = DpSize(NOTES_WIDTH.dp, NOTES_HEIGHT.dp), position = WindowPosition(Alignment.Center))
    Window(
        // Закрытие во время записи сохраняет её: случайно закрытое окно не должно терять разговор.
        onCloseRequest = {
            if (c.meeting.active) c.meeting.stopAndSave()
            onClose()
        },
        state = state,
        title = "Заметки встречи",
        resizable = true,
    ) {
        NovaTheme(dark, accent) { MeetingBody(c, onClose, onOpenNotes) }
    }
}

@Composable
private fun MeetingBody(c: DesktopContainer, onClose: () -> Unit, onOpenNotes: () -> Unit) {
    val state by c.meeting.state.collectAsState()
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface).padding(20.dp)) {
        when (val s = state) {
            MeetingNotes.State.Idle -> IdleBody(onStart = { c.meeting.start() }, onClose = onClose)
            is MeetingNotes.State.Preparing -> Center {
                CircularProgressIndicator()
                Text(
                    s.percent?.let { "Готовлю слух… $it%" } ?: "Загружаю модель речи…",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(top = 12.dp),
                )
            }
            is MeetingNotes.State.Recording -> RecordingBody(
                startedAt = s.startedAt,
                text = s.text,
                level = s.level,
                onStop = { c.meeting.stopAndSave() },
                onCancel = { c.meeting.discard() },
            )
            is MeetingNotes.State.Saving -> Center {
                CircularProgressIndicator()
                Text(
                    "Сохраняю расшифровку…",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(top = 12.dp),
                )
            }
            is MeetingNotes.State.Saved -> SavedBody(
                title = s.title,
                summary = s.summary,
                words = s.words,
                onOpenNotes = { c.meeting.reset(); onOpenNotes() },
                onClose = { c.meeting.reset(); onClose() },
            )
            is MeetingNotes.State.Error -> Center {
                Text(s.message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                Spacer(Modifier.height(14.dp))
                Button(onClick = { c.meeting.reset(); onClose() }) { Text("Понятно") }
            }
        }
    }
}

@Composable
private fun Center(content: @Composable () -> Unit) {
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        content()
    }
}

@Composable
private fun IdleBody(onStart: () -> Unit, onClose: () -> Unit) {
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("Заметки встречи", style = MaterialTheme.typography.headlineSmall)
        Text(
            "Нажмите «Начать» и просто разговаривайте: я запишу и расшифрую встречу, а потом сохраню заметку " +
                "с коротким резюме и договорённостями. Звук не покидает компьютер — распознавание идёт локально.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(onClick = onStart) {
                Icon(Icons.Rounded.Mic, contentDescription = null)
                Spacer(Modifier.height(0.dp))
                Text("  Начать запись")
            }
            GhostButton("Закрыть", onClose)
        }
        Spacer(Modifier.weight(1f))
        Text(
            "Совет: предупредите участников, что записываете встречу. Запись идёт до кнопки «Стоп» или час.",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun RecordingBody(startedAt: Long, text: String, level: Float, onStop: () -> Unit, onCancel: () -> Unit) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis()
            delay(1_000)
        }
    }
    val seconds = ((now - startedAt) / 1000).coerceAtLeast(0)
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Orb(44.dp, level = level, mode = OrbMode.LISTENING)
            Column {
                Text("Слушаю встречу", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Запись %d:%02d".format(seconds / 60, seconds % 60) + if (text.isBlank()) "" else " · ${text.split(Regex("\\s+")).count { it.isNotBlank() }} слов",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Box(
            Modifier.fillMaxWidth().weight(1f)
                .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(12.dp))
                .padding(12.dp),
        ) {
            Text(
                text.ifBlank { "Пока тишина. Говорите — текст появится здесь." },
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(onClick = onStop) {
                Icon(Icons.Rounded.Stop, contentDescription = null)
                Text("  Стоп и сохранить")
            }
            GhostButton("Отменить", onCancel)
        }
    }
}

@Composable
private fun SavedBody(title: String, summary: String?, words: Int, onOpenNotes: () -> Unit, onClose: () -> Unit) {
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Заметка готова", style = MaterialTheme.typography.headlineSmall)
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(
            if (summary != null) "Резюме и расшифровка — в заметке ($words слов)." else "Расшифровка сохранена ($words слов). Резюме не сделано: нужна настроенная модель.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (summary != null) {
            Box(
                Modifier.fillMaxWidth().weight(1f)
                    .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(12.dp))
                    .padding(12.dp),
            ) {
                Text(
                    summary,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                )
            }
        } else {
            Spacer(Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(onClick = onOpenNotes) {
                Icon(Icons.AutoMirrored.Rounded.Article, contentDescription = null)
                Text("  Открыть заметки")
            }
            GhostButton("Готово", onClose)
        }
    }
}
