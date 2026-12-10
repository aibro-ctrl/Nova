package ai.nova.app.ui.components

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ai.nova.app.AppContainer
import ai.nova.app.ui.theme.NovaRadius
import ai.nova.app.ui.theme.NovaSpace
import ai.nova.app.update.UpdateState
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Обновление на главной — только когда оно действительно есть.
 *
 * Раньше карточка стояла на главной всегда: даже без новой версии она занимала место и выглядела
 * как ещё один обязательный блок. Теперь она появляется на время доступного обновления и говорит
 * крупно и по делу: что устанавливается, сколько осталось и что можно отложить.
 */
@Composable
fun UpdateHomeCard(c: AppContainer, modifier: Modifier = Modifier) {
    val state by c.updates.state.collectAsStateWithLifecycle()
    val info = when (val s = state) {
        is UpdateState.Available -> s.info
        is UpdateState.Downloading -> s.info
        is UpdateState.Installing -> s.info
        else -> null
    } ?: return
    // «Позже» прячет карточку до следующего запуска и не возвращает её при переходах между экранами.
    var dismissed by remember(info.version) { mutableStateOf(c.updates.isUpdateDismissed(info.version)) }
    if (dismissed) return

    fun postpone() {
        c.updates.dismissUpdate(info.version)
        dismissed = true
    }

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val primary = MaterialTheme.colorScheme.primary
    val tertiary = MaterialTheme.colorScheme.tertiary
    val foreground = MaterialTheme.colorScheme.onPrimary
    val shape = RoundedCornerShape(NovaRadius.sheet)
    val pulse by rememberInfiniteTransition(label = "update-pulse").animateFloat(
        initialValue = 0.18f,
        targetValue = 0.45f,
        animationSpec = infiniteRepeatable(tween(1600), RepeatMode.Reverse),
        label = "update-border",
    )

    fun startUpdate() {
        if (!c.updates.canInstall() && !c.updates.canInstallSilently()) {
            runCatching { context.startActivity(c.updates.installPermissionIntent()) }
        } else {
            c.appScope.launch { c.updates.downloadAndInstall(info) }
        }
    }

    Box(
        modifier
            .fillMaxWidth()
            .padding(horizontal = NovaSpace.screen, vertical = NovaSpace.s)
            .shadow(18.dp, shape)
            .clip(shape)
            .background(Brush.linearGradient(listOf(primary, tertiary)))
            .border(1.2.dp, Color.White.copy(alpha = pulse), shape),
    ) {
        // Мягкие световые круги — карточка не выглядит ещё одной строкой настроек.
        Box(
            Modifier.align(Alignment.TopEnd).offset(x = 54.dp, y = (-62).dp).size(170.dp)
                .background(Color.White.copy(alpha = 0.10f), CircleShape),
        )
        Box(
            Modifier.align(Alignment.BottomStart).offset(x = (-46).dp, y = 54.dp).size(130.dp)
                .background(Color.White.copy(alpha = 0.08f), CircleShape),
        )
        Column(Modifier.padding(horizontal = 18.dp, vertical = 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        "Новая версия ${info.version}",
                        style = MaterialTheme.typography.titleMedium,
                        color = foreground,
                    )
                    Text(
                        "Сейчас установлена ${c.updates.currentVersion}",
                        style = MaterialTheme.typography.bodySmall,
                        color = foreground.copy(alpha = 0.78f),
                    )
                }
                IconButton(onClick = { postpone() }, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Rounded.Close, contentDescription = "Позже", tint = foreground.copy(alpha = 0.85f))
                }
            }
            Spacer(Modifier.height(12.dp))
            when (val s = state) {
                is UpdateState.Downloading -> {
                    Text(
                        "Скачиваю · ${(s.progress * 100).toInt()}%",
                        style = MaterialTheme.typography.bodyMedium,
                        color = foreground,
                    )
                    LinearProgressIndicator(
                        progress = { s.progress },
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp).height(5.dp).clip(CircleShape),
                        color = foreground,
                        trackColor = foreground.copy(alpha = 0.22f),
                    )
                }
                is UpdateState.Installing -> Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = foreground,
                    )
                    Spacer(Modifier.width(10.dp))
                    Text("Устанавливаю — приложение откроется заново", style = MaterialTheme.typography.bodyMedium, color = foreground)
                }
                else -> {
                    Text(
                        "Обновление уже готово. Можно продолжать пользоваться Новой — установка займёт меньше минуты.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = foreground.copy(alpha = 0.92f),
                    )
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Button(
                            onClick = { startUpdate() },
                            colors = ButtonDefaults.buttonColors(containerColor = foreground, contentColor = primary),
                        ) { Text("Обновить") }
                        TextButton(onClick = { postpone() }) {
                            Text("Позже", color = foreground)
                        }
                    }
                }
            }
        }
    }
}

/**
 * Строка обновления в «О приложении»: та же геометрия, что у остальных пунктов группы.
 * Установленная версия, доступная версия и одно главное действие — в одной строке.
 */
@Composable
fun UpdateSettingsItem(c: AppContainer) {
    val state by c.updates.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val busy = state is UpdateState.Checking || state is UpdateState.Downloading || state is UpdateState.Installing
    val available = state as? UpdateState.Available

    fun startUpdate(info: ai.nova.app.update.UpdateInfo) {
        if (!c.updates.canInstall() && !c.updates.canInstallSilently()) {
            runCatching { context.startActivity(c.updates.installPermissionIntent()) }
        } else {
            c.appScope.launch { c.updates.downloadAndInstall(info) }
        }
    }

    RowItem(
        title = when (val s = state) {
            is UpdateState.Available -> "Доступна версия ${s.info.version}"
            is UpdateState.Downloading -> "Скачиваю ${s.info.version} · ${(s.progress * 100).toInt()}%"
            is UpdateState.Installing -> "Устанавливаю ${s.info.version}…"
            UpdateState.Checking -> "Проверяю обновления…"
            UpdateState.UpToDate -> "Обновления"
            is UpdateState.Error -> "Не удалось проверить обновления"
            UpdateState.Idle -> "Обновления"
        },
        subtitle = updateSubtitle(c, state),
        icon = Icons.Rounded.SystemUpdate,
        onClick = when {
            available != null -> ({ startUpdate(available.info) })
            !busy -> ({ c.appScope.launch { c.updates.check() } })
            else -> null
        },
        trailing = {
            when {
                busy -> CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                available != null -> TextButton(onClick = { startUpdate(available.info) }) { Text("Обновить") }
                else -> TextButton(onClick = { c.appScope.launch { c.updates.check() } }) {
                    Text(if (state is UpdateState.Error) "Повторить" else "Проверить")
                }
            }
        },
    )
}

private fun updateSubtitle(c: AppContainer, state: UpdateState): String {
    val installed = "Установлена ${c.updates.currentVersion}"
    return when (state) {
        is UpdateState.Available -> "$installed · нажмите «Обновить» — скачивание и установка пройдут автоматически"
        is UpdateState.Downloading -> "$installed · скачиваю ${(state.progress * 100).toInt()}%"
        is UpdateState.Installing -> "$installed · приложение откроется заново"
        UpdateState.Checking -> "$installed · проверяю GitHub"
        UpdateState.UpToDate -> {
            val checked = c.updates.lastCheckedAt.takeIf { it > 0 }?.let {
                " · проверено " + DateTimeFormatter.ofPattern("d MMM, HH:mm", Locale.forLanguageTag("ru"))
                    .withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(it))
            }.orEmpty()
            "$installed · обновлений нет$checked"
        }
        is UpdateState.Error -> "$installed · ${state.message}"
        UpdateState.Idle -> "$installed · проверка ещё не выполнялась"
    }
}
