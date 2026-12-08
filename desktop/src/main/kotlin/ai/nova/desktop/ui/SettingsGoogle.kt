package ai.nova.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Backup
import androidx.compose.material.icons.rounded.TableChart
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material.icons.rounded.NewReleases
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PlaylistPlay
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import ai.nova.core.ai.AIConfig
import ai.nova.core.ai.AIProviderFactory
import ai.nova.core.ai.AIProviderType
import ai.nova.core.assistant.Persona
import ai.nova.core.backup.BackupCodec
import ai.nova.core.model.Routine
import ai.nova.desktop.AppVersion
import ai.nova.desktop.Autostart
import ai.nova.desktop.DesktopContainer
import ai.nova.desktop.MusicSource
import ai.nova.desktop.GlobalHotkey
import ai.nova.desktop.DesktopSettings
import ai.nova.desktop.UpdateChecker
import ai.nova.desktop.llm.LocalLlm
import ai.nova.desktop.llm.HuggingFaceCatalog
import ai.nova.desktop.llm.LocalModelBook
import ai.nova.desktop.llm.LocalModels
import ai.nova.desktop.voice.AudioDevice
import ai.nova.desktop.voice.AudioDevices
import ai.nova.desktop.voice.NovaVoice
import ai.nova.desktop.voice.SpeechOutput
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.system.exitProcess
import java.awt.FileDialog
import java.awt.Frame
import java.io.File
import javax.swing.JFileChooser
import java.time.LocalDate

// ---------------------------------------------------------------- Оформление

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
/**
 * Google Таблица: те же три значения, что на телефоне, — ссылка на таблицу, адрес веб-приложения
 * Apps Script и код доступа. Записи дублируются в лист «Нова» и приходят обратно с других устройств.
 */
@Composable
internal fun GoogleSection(c: DesktopContainer, s: DesktopSettings.Values) {
    val p = palette
    val scope = rememberCoroutineScope()
    var token by remember { mutableStateOf(c.sheets.token()) }
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    val configured = ai.nova.core.sync.SheetsSync.spreadsheetId(s.sheetsId) != null && s.sheetsUrl.isNotBlank() && token.isNotBlank()
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Panel {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Google Таблица", style = MaterialTheme.typography.titleLarge)
                    Text(
                        "Записи, расходы и напоминания дублируются в лист «Нова» и возвращаются с других устройств. " +
                            "Своих ключей Google Нова не просит: данные кладёт веб-приложение в вашей таблице.",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
                ToggleSwitch(s.sheetsOn && configured) { v ->
                    if (v && !configured) {
                        result = false to "Сначала заполните три поля ниже и нажмите «Проверить связь»."
                    } else {
                        c.settings.update { it.copy(sheetsOn = v) }
                        if (v) scope.launch { busy = true; val r = withContext(Dispatchers.IO) { c.sheets.sync() }; result = report(r); busy = false }
                    }
                }
            }
            Divider(Modifier.padding(vertical = 16.dp))
            Field(
                s.sheetsId, { v -> c.settings.update { it.copy(sheetsId = v.trim()) }; result = null },
                "Ссылка на таблицу", "docs.google.com/spreadsheets/d/…", modifier = Modifier.fillMaxWidth(),
            )
            Field(
                s.sheetsUrl, { v -> c.settings.update { it.copy(sheetsUrl = v.trim()) }; result = null },
                "Адрес веб-приложения", "https://script.google.com/macros/s/…/exec",
                modifier = Modifier.fillMaxWidth().padding(top = 14.dp),
            )
            Field(
                token, { v -> token = v; result = null }, "Код доступа",
                "Тот же код, что на телефоне",
                secret = true, modifier = Modifier.fillMaxWidth().padding(top = 14.dp),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 18.dp)) {
                AccentButton(if (busy) "Проверяю…" else "Проверить связь", {
                    c.sheets.setToken(token)
                    busy = true; result = null
                    scope.launch {
                        val r = withContext(Dispatchers.IO) { c.sheets.test() }
                        result = if (r.ok) true to "Связь есть: веб-приложение отвечает." else false to r.error.orEmpty()
                        busy = false
                    }
                }, enabled = !busy && s.sheetsId.isNotBlank() && s.sheetsUrl.isNotBlank() && token.isNotBlank())
                GhostButton(if (busy) "…" else "Синхронизировать сейчас", {
                    c.sheets.setToken(token)
                    busy = true; result = null
                    scope.launch {
                        val r = withContext(Dispatchers.IO) { c.sheets.sync() }
                        result = report(r)
                        if (r.ok) c.settings.update { it.copy(sheetsOn = true) }
                        busy = false
                    }
                }, enabled = !busy && configured)
            }
            result?.let { (ok, text) -> Banner(ok, text) }
            val last = s.sheetsLastSyncAt
            Text(
                if (last > 0) "Последняя синхронизация: " + lastSyncText(last) else "Ещё не синхронизировали.",
                style = MaterialTheme.typography.bodySmall, color = p.muted, modifier = Modifier.padding(top = 12.dp),
            )
            Text(
                "Код доступа хранится зашифрованным в папке данных и никуда больше не отправляется. " +
                    "Скрипт и инструкция лежат в репозитории: docs/google-sheets-sync.md.",
                style = MaterialTheme.typography.labelSmall, color = p.muted, modifier = Modifier.padding(top = 6.dp),
            )
        }
    }
}

private fun report(r: ai.nova.desktop.SheetsSyncDesktop.Report): Pair<Boolean, String> = when {
    !r.ok -> false to (r.error ?: "Не получилось")
    else -> true to buildString {
        append("Отправлено: ").append(r.sent)
        append(", принято с других устройств: ").append(r.pulled)
        if (r.tooLong > 0) append(". Не влезло в ячейку: ").append(r.tooLong)
        append('.')
    }
}

private fun lastSyncText(millis: Long): String =
    java.time.Instant.ofEpochMilli(millis).atZone(java.time.ZoneId.systemDefault())
        .format(java.time.format.DateTimeFormatter.ofPattern("dd.MM в HH:mm"))
