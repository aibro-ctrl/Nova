package ai.nova.app.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ai.nova.app.AppContainer
import ai.nova.app.update.UpdateState
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Обновления одним блоком: установленная версия, доступная версия и кнопки «Проверить»/«Обновить»
 * всегда рядом. Раньше проверка жила отдельной строкой ниже, и человек не видел результат проверки
 * и кнопку одновременно.
 */
@Composable
fun UpdateCard(c: AppContainer, modifier: Modifier = Modifier) {
    val state by c.updates.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val busy = state is UpdateState.Checking || state is UpdateState.Downloading || state is UpdateState.Installing
    val highlight = state is UpdateState.Available || state is UpdateState.Downloading || state is UpdateState.Installing
    val background = if (highlight) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant
    val foreground = if (highlight) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant

    Surface(
        shape = MaterialTheme.shapes.large,
        color = background,
        modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.SystemUpdate, contentDescription = null, tint = foreground)
                Column(Modifier.weight(1f).padding(start = 12.dp)) {
                    Text(
                        when (val s = state) {
                            is UpdateState.Available -> "Доступна версия ${s.info.version}"
                            is UpdateState.Downloading -> "Скачиваю ${s.info.version} · ${(s.progress * 100).toInt()}%"
                            is UpdateState.Installing -> "Устанавливаю ${s.info.version}…"
                            UpdateState.Checking -> "Проверяю обновления…"
                            UpdateState.UpToDate -> "Обновлений нет"
                            is UpdateState.Error -> "Не удалось проверить обновления"
                            UpdateState.Idle -> "Обновления"
                        },
                        style = MaterialTheme.typography.titleSmall,
                        color = foreground,
                    )
                    Text("Установлена ${c.updates.currentVersion}", style = MaterialTheme.typography.bodySmall, color = foreground.copy(alpha = 0.75f))
                    val note = when (val s = state) {
                        is UpdateState.Error -> s.message
                        UpdateState.UpToDate -> c.updates.lastCheckedAt.takeIf { it > 0 }?.let {
                            "Проверено " + DateTimeFormatter.ofPattern("d MMM, HH:mm", Locale.forLanguageTag("ru"))
                                .withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(it))
                        }
                        is UpdateState.Available -> "Нажмите «Обновить» — дальше всё произойдёт автоматически"
                        else -> null
                    }
                    if (note != null) {
                        Text(note, style = MaterialTheme.typography.bodySmall, color = foreground.copy(alpha = 0.85f), modifier = Modifier.padding(top = 2.dp))
                    }
                }
                if (!busy) {
                    TextButton(onClick = { c.appScope.launch { c.updates.check() } }) {
                        Text(if (state is UpdateState.Error) "Повторить" else "Проверить", color = foreground)
                    }
                }
            }
            (state as? UpdateState.Available)?.let { available ->
                Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = {
                        if (!c.updates.canInstall() && !c.updates.canInstallSilently()) {
                            runCatching { context.startActivity(c.updates.installPermissionIntent()) }
                        } else {
                            c.appScope.launch { c.updates.downloadAndInstall(available.info) }
                        }
                    }) { Text("Обновить до ${available.info.version}", color = foreground) }
                }
            }
            (state as? UpdateState.Downloading)?.let { d ->
                LinearProgressIndicator(progress = { d.progress }, modifier = Modifier.fillMaxWidth().padding(top = 10.dp))
            }
        }
    }
}
