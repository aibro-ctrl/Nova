package ai.nova.app.ui.screens

import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.draw.clip
import androidx.compose.material.icons.rounded.Check
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.graphics.luminance
import ai.nova.app.settings.AccentColor
import androidx.compose.material3.Surface
import androidx.compose.foundation.verticalScroll
import android.Manifest
import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Place
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.LocationCity
import androidx.compose.material.icons.rounded.Badge
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Backup
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.Event
import androidx.compose.material.icons.rounded.TableChart
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Contacts
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Payments
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.Alarm
import androidx.compose.material.icons.rounded.Face
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ai.nova.app.AppContainer
import ai.nova.app.BuildConfig
import ai.nova.app.device.BackgroundLauncher
import ai.nova.app.security.KeystoreSecretStore
import ai.nova.app.settings.SttMode
import ai.nova.app.settings.ThemeMode
import ai.nova.app.ui.components.ConfirmDialog
import ai.nova.app.ui.components.Group
import ai.nova.app.ui.components.GroupDivider
import ai.nova.app.ui.components.Hint
import ai.nova.app.ui.components.NovaField
import ai.nova.app.ui.components.NovaScreen
import ai.nova.app.ui.components.MoreToggle
import ai.nova.app.ui.components.Pill
import ai.nova.app.ui.components.Pills
import ai.nova.app.ui.components.PrimaryButton
import ai.nova.app.ui.components.PromptDialog
import ai.nova.app.ui.components.RowItem
import ai.nova.app.ui.components.SecondaryButton
import ai.nova.app.ui.components.SectionLabel
import ai.nova.app.ui.components.SwitchItem
import ai.nova.app.ui.components.ValueItem
import ai.nova.app.ui.components.UpdateCard
import ai.nova.app.update.UpdateState
import ai.nova.app.ui.components.rememberResumeTick
import ai.nova.app.voice.VoskModelManager
import ai.nova.app.voice.WakeWordService
import ai.nova.core.ai.AIProviderType
import ai.nova.core.auth.AuthState
import ai.nova.core.sync.SyncStatus
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import ai.nova.app.ui.components.captionStyle
import ai.nova.app.ui.components.bodySecondaryStyle
import androidx.compose.material.icons.rounded.OpenInNew

// ------------------------------------------------------------------ О приложении

/** Итог сверки установленной сборки с опубликованной в релизе. */
private sealed interface CheckState {
    data object Idle : CheckState
    data object Running : CheckState
    data object Same : CheckState
    data object Different : CheckState
    data object NoRelease : CheckState
    data class Failed(val message: String) : CheckState
}

@Composable
internal fun AboutPage(c: AppContainer, onBack: () -> Unit) {
    val s by c.settings.settings.collectAsStateWithLifecycle()
    val update by c.updates.state.collectAsStateWithLifecycle()
    val appContext = androidx.compose.ui.platform.LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    NovaScreen(title = "О приложении", onBack = onBack) {
        item(key = "update") {
            SectionLabel("Обновления")
            UpdateCard(c)
            var whatsNew by remember { mutableStateOf(false) }
            val notes = remember { ai.nova.app.ui.WhatsNew(appContext) }
            Group {
                RowItem(
                    title = "Что нового",
                    subtitle = "История последних ${ai.nova.app.ui.Changelog.releases.size} версий · ${ai.nova.app.ui.Changelog.latest.version}: ${ai.nova.app.ui.Changelog.latest.title}",
                    icon = Icons.Rounded.AutoAwesome,
                    onClick = { whatsNew = true },
                )
                GroupDivider()
                ValueItem("Версия", c.updates.currentVersion)
                GroupDivider()
                // Исходники открыты: сборка с изменённым кодом может выглядеть как Нова. Настоящая — только с этим отпечатком.
                val fingerprint = remember { ai.nova.app.security.AppSignature.fingerprint(appContext) }
                RowItem(
                    title = "Подпись приложения",
                    subtitle = fingerprint?.let { "SHA-256 ключа: $it. Сверьте с docs/SIGNING.md в репозитории — у сборки из другого источника отпечаток другой" }
                        ?: "Не удалось прочитать подпись",
                    icon = Icons.Rounded.Shield,
                    trailing = {
                        if (fingerprint != null) TextButton(onClick = {
                            val cm = appContext.getSystemService(android.content.ClipboardManager::class.java)
                            cm?.setPrimaryClip(android.content.ClipData.newPlainText("signature", fingerprint))
                        }) { Text("Копировать") }
                    },
                )
                GroupDivider()
                // Отпечаток ключа один и тот же во всех релизах — так и должно быть, иначе Android не поставит
                // обновление. Поэтому рядом показываем сумму самой сборки: она новая в каждом релизе.
                var checksum by remember { mutableStateOf<String?>(null) }
                var check by remember { mutableStateOf<CheckState>(CheckState.Idle) }
                LaunchedEffect(Unit) { checksum = ai.nova.app.security.AppSignature.checksum(appContext) }
                RowItem(
                    title = "Контрольная сумма сборки",
                    subtitle = when {
                        checksum == null -> "Считаю SHA-256 установленного приложения…"
                        else -> "SHA-256: $checksum. Меняется в каждом релизе — сверьте с SHA256SUMS.txt в релизе на GitHub"
                    },
                    icon = Icons.Rounded.Fingerprint,
                    trailing = {
                        if (checksum != null) TextButton(onClick = {
                            val cm = appContext.getSystemService(android.content.ClipboardManager::class.java)
                            cm?.setPrimaryClip(android.content.ClipData.newPlainText("checksum", checksum))
                        }) { Text("Копировать") }
                    },
                )
                GroupDivider()
                RowItem(
                    title = "Сверить с GitHub",
                    subtitle = when (val c = check) {
                        CheckState.Idle -> "Проверить, что установленное приложение совпадает с опубликованным в релизе"
                        CheckState.Running -> "Сверяю…"
                        CheckState.Same -> "Совпадает: установлена сборка из официального релиза"
                        CheckState.Different -> "Не совпадает: сборка отличается от опубликованной. Если релиз пересобрали — скачайте приложение заново; если нет — не вводите коды и пароли"
                        CheckState.NoRelease -> "Этой версии нет среди релизов (превью-сборка) — сверять не с чем"
                        is CheckState.Failed -> c.message
                    },
                    icon = Icons.Rounded.VerifiedUser,
                    onClick = {
                        if (check == CheckState.Running) return@RowItem
                        check = CheckState.Running
                        scope.launch {
                            val mine = checksum ?: ai.nova.app.security.AppSignature.checksum(appContext)
                            check = c.updates.publishedChecksum().fold(
                                onSuccess = { published ->
                                    when {
                                        published == null -> CheckState.NoRelease
                                        mine != null && published.equals(mine, ignoreCase = true) -> CheckState.Same
                                        else -> CheckState.Different
                                    }
                                },
                                onFailure = { CheckState.Failed(it.message ?: "Не удалось проверить") },
                            )
                        }
                    },
                )
                GroupDivider()
                SwitchItem("Обновлять автоматически", "Проверять раз в 12 часов, скачивать и устанавливать новые версии", s.autoUpdate) { v ->
                    scope.launch { c.settings.setAutoUpdate(v) }
                }
                GroupDivider()
                var mirror by remember { mutableStateOf(c.updates.mirror) }
                var editMirror by remember { mutableStateOf(false) }
                RowItem(
                    title = "Зеркало",
                    subtitle = mirror.ifBlank { "не задано — GitHub напрямую" },
                    icon = Icons.Rounded.Language,
                    trailing = { TextButton(onClick = { editMirror = true }) { Text("Изменить") } },
                )
                if (editMirror) {
                    // В некоторых сетях api.github.com подменяется — тогда помогает зеркало.
                    TextDialog(
                        "Зеркало GitHub", mirror,
                        hint = "Если обновления не проверяются из-за блокировки, укажите адрес зеркала: он подставляется перед адресом GitHub.",
                        onDismiss = { editMirror = false },
                    ) { v -> mirror = v; c.updates.mirror = v; editMirror = false }
                }
                GroupDivider()
                RowItem(
                    title = "Проверить обновления",
                    subtitle = when (val u = update) {
                        UpdateState.Checking -> "Проверяю…"
                        UpdateState.UpToDate -> "Установлена последняя версия"
                        is UpdateState.Error -> u.message
                        else -> c.updates.lastCheckedAt.takeIf { it > 0 }?.let {
                            "Проверено " + DateTimeFormatter.ofPattern("d MMM, HH:mm", java.util.Locale("ru")).withZone(ZoneId.systemDefault()).format(java.time.Instant.ofEpochMilli(it))
                        }
                    },
                    icon = Icons.Rounded.SystemUpdate,
                    onClick = { scope.launch { c.updates.check() } },
                )
            }
            if (whatsNew) {
                ai.nova.app.ui.components.WhatsNewSheet(ai.nova.app.ui.Changelog.releases) {
                    notes.markSeen()
                    whatsNew = false
                }
            }
        }
        item(key = "feedback") {
            val context = LocalContext.current
            // Счётчик перечитываем при каждом возвращении на экран: новые фразы появляются после разговора с Новой.
            var phrases by remember(rememberResumeTick()) { mutableStateOf(ai.nova.app.diagnostics.Diagnostics.unknownPhrases(context)) }
            var showPhrases by remember { mutableStateOf(false) }
            var journal by remember(rememberResumeTick()) { mutableStateOf(c.journal.entries()) }
            SectionLabel("Помочь улучшить ${s.assistantName}")
            Group {
                RowItem(
                    title = "Непонятые фразы: ${phrases.size}",
                    subtitle = if (phrases.isEmpty()) "Здесь появятся фразы, которые ${s.assistantName} не поняла. Хранятся только на телефоне"
                    else "Список — источник новых правил: посмотрите, что именно не понято. Последняя: «${phrases.last().take(60)}»",
                    icon = Icons.Rounded.Lightbulb,
                    onClick = { if (phrases.isNotEmpty()) showPhrases = true },
                    trailing = {
                        if (phrases.isNotEmpty()) TextButton(onClick = {
                            val body = phrases.joinToString("\n") { "- $it" }
                            runCatching { context.startActivity(ai.nova.app.diagnostics.Diagnostics.issueIntent("Непонятые фразы (${phrases.size})", body)) }
                                .onFailure { runCatching { context.startActivity(ai.nova.app.diagnostics.Diagnostics.shareIntent("Непонятые фразы", body)) } }
                        }) { Text("Отправить") }
                    },
                )
                if (phrases.isNotEmpty()) {
                    GroupDivider()
                    RowItem(title = "Очистить список", onClick = { ai.nova.app.diagnostics.Diagnostics.clearUnknown(context); phrases = emptyList() })
                }
                GroupDivider()
                RowItem(
                    title = "Журнал действий: ${journal.size}",
                    subtitle = if (journal.isEmpty()) "Здесь будет видно, что и когда ${s.assistantName} выполнила. Только на телефоне"
                    else journal.first().label(),
                    icon = Icons.Rounded.Check,
                    onClick = { if (journal.isNotEmpty()) showPhrases = false },
                    trailing = {
                        if (journal.isNotEmpty()) TextButton(onClick = { c.journal.clear(); journal = emptyList() }) { Text("Очистить") }
                    },
                )
                if (journal.isNotEmpty()) {
                    GroupDivider()
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                        journal.take(6).forEach { e ->
                            Text(e.label(), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 2.dp))
                        }
                    }
                }
            }
            if (showPhrases && phrases.isNotEmpty()) {
                androidx.compose.material3.AlertDialog(
                    onDismissRequest = { showPhrases = false },
                    confirmButton = { TextButton(onClick = { showPhrases = false }) { Text("Закрыть") } },
                    title = { Text("Непонятые фразы") },
                    text = {
                        Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                            phrases.takeLast(40).reversed().forEach { p ->
                                Text("«$p»", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 3.dp))
                            }
                        }
                    },
                )
            }
        }
        item(key = "security") {
            SectionLabel("Безопасность")
            Group {
                listOf(
                    "Локальная база зашифрована (SQLCipher, AES-256), ключ защищён Android Keystore.",
                    "API-ключи и токены хранятся только в зашифрованном виде и не синхронизируются.",
                    "Облачные данные защищены Row Level Security: доступны только вашему аккаунту.",
                    "Голос в фоне и офлайн-распознавание работают на устройстве; в AI отправляется только текст команды.",
                    "Секреты и тексты команд не пишутся в журналы.",
                ).forEachIndexed { i, t ->
                    if (i > 0) GroupDivider()
                    RowItem(title = t)
                }
            }
        }

    }
}
