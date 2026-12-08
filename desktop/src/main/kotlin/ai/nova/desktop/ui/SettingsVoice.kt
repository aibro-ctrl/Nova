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

// ---------------------------------------------------------------- Голос

@Composable
internal fun VoiceSection(c: DesktopContainer, s: DesktopSettings.Values) {
    val p = palette
    val scope = rememberCoroutineScope()
    var testing by remember { mutableStateOf(false) }
    fun test() {
        if (testing) return
        testing = true
        scope.launch(Dispatchers.IO) {
            runCatching { c.voice.say("Привет! Я ${s.assistantName}. Так звучит мой голос.") }
            testing = false
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Panel {
            ToggleRow("Отвечать голосом", "${s.assistantName} произносит ответы на голосовые вопросы", s.voiceReplies) { v -> c.settings.update { it.copy(voiceReplies = v) } }
            ToggleRow("Диалоговый режим", "Если ${s.assistantName} спросила — сразу слушаю ответ, нажимать не нужно", s.dialogMode) { v -> c.settings.update { it.copy(dialogMode = v) } }
            ToggleRow(
                "Ждать имя «${s.assistantName}»",
                "Микрофон слушает в фоне: скажите «${s.assistantName}, …» и говорите дальше, не нажимая кнопок",
                s.wakeWord,
            ) { v ->
                c.settings.update { it.copy(wakeWord = v) }
                if (v) c.voice.startWakeWord() else c.voice.stopWakeWord()
            }
            ToggleRow(
                "Значок на рабочем столе",
                "Прозрачный кружок поверх окон: нажали — говорите, двойной щелчок открывает ${s.assistantName}",
                s.widgetOn,
            ) { v -> c.settings.update { it.copy(widgetOn = v) } }
            Hint("Микрофон — кнопка в чате или Ctrl+Пробел с любой вкладки. Речь распознаётся прямо на компьютере, без интернета.")
        }
        Panel {
            SectionLabel("Ответы и интернет")
            val mode = ai.nova.core.web.WebMode.of(s.webMode)
            FlowChips(
                options = ai.nova.core.web.WebMode.entries.map { it to it.title },
                selected = mode,
                onSelect = { picked -> c.settings.update { it.copy(webMode = picked.id) } },
            )
            Hint(mode.hint + " По умолчанию ${s.assistantName} отвечает своими знаниями и идёт в интернет только тогда, когда их не хватает.")
        }
        Panel {
            SectionLabel("Устройства")
            var devices by remember { mutableStateOf<Pair<List<AudioDevice>, List<AudioDevice>>?>(null) }
            var refresh by remember { mutableStateOf(0) }
            LaunchedEffect(refresh) { devices = withContext(Dispatchers.IO) { AudioDevices.inputs() to AudioDevices.outputs() } }
            val list = devices
            if (list == null) {
                Text("Ищу микрофоны и колонки…", style = MaterialTheme.typography.bodySmall)
            } else {
                Text("Микрофон", style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(bottom = 6.dp))
                Dropdown(list.first.map { it.id to it.label }, s.microphone, { v -> c.settings.update { it.copy(microphone = v) } })
                Text("Вывод звука", style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 14.dp, bottom = 6.dp))
                Dropdown(list.second.map { it.id to it.label }, s.speaker, { v -> c.settings.update { it.copy(speaker = v) } })
                GhostButton("Обновить список", { refresh++ }, icon = Icons.Rounded.Refresh, modifier = Modifier.padding(top = 12.dp))
            }
            Hint("С «Системой по умолчанию» Нова сама переходит на наушники или гарнитуру, когда их подключают.")
        }
        Panel {
            SectionLabel("Чей голос")
            Segmented(listOf("nova" to "Голос Нова — русский, как на телефоне", "windows" to "Голоса Windows"), s.voiceMode, { v -> c.settings.update { it.copy(voiceMode = v) } })
            if (s.voiceMode == "nova") {
                Hint("Встроенный синтез без интернета: говорит по-русски на любом компьютере. Один голос уже в программе, остальные скачиваются (~65 МБ).")
                Column(Modifier.padding(top = 12.dp)) {
                    NovaVoice.VOICES.forEachIndexed { i, v ->
                        if (i > 0) Divider(Modifier.padding(vertical = 2.dp))
                        VoiceRow(c, v, selected = c.voice.nova.effective(s.novaVoice) == v.id && c.voice.nova.isReady(v.id) || (s.novaVoice == v.id && !c.voice.nova.isReady(v.id))) {
                            c.settings.update { it.copy(novaVoice = v.id) }
                            scope.launch(Dispatchers.IO) { runCatching { c.voice.nova.warmUp(v.id) } }
                        }
                    }
                }
                Text("Скорость речи · ${s.novaSpeed}%", style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 16.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Slider(
                        s.novaSpeed.toFloat(), { v -> c.settings.update { it.copy(novaSpeed = (v / 5).toInt() * 5) } }, valueRange = 70f..150f,
                        modifier = Modifier.weight(1f),
                        colors = SliderDefaults.colors(thumbColor = p.accent, activeTrackColor = p.accent, inactiveTrackColor = p.surfaceHover),
                    )
                    GhostButton(if (testing) "Говорю…" else "Прослушать", ::test, icon = Icons.AutoMirrored.Rounded.VolumeUp, modifier = Modifier.padding(start = 12.dp))
                }
            } else {
                WindowsVoices(c, s, testing, ::test)
            }
        }
        Panel {
            SectionLabel("Распознавание речи")
            Text(
                if (c.voice.input.modelDir() != null) "Готово: русская модель на компьютере, без интернета."
                else "Модель (~45 МБ) скачается при первом нажатии на микрофон.",
                style = MaterialTheme.typography.bodyMedium,
            )
            Hint("Если микрофон не слышно: Параметры Windows → Конфиденциальность → Микрофон → разрешить приложениям.")
        }
    }
}

@Composable
private fun VoiceRow(c: DesktopContainer, v: NovaVoice.Voice, selected: Boolean, onSelect: () -> Unit) {
    val p = palette
    val scope = rememberCoroutineScope()
    val state by c.voice.nova.state(v.id).collectAsState()
    val ready = state is NovaVoice.State.Ready
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(enabled = ready, onClick = onSelect).padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(20.dp).clip(CircleShape).border(2.dp, if (selected && ready) p.accent else p.faint, CircleShape),
            contentAlignment = Alignment.Center,
        ) { if (selected && ready) Box(Modifier.size(10.dp).clip(CircleShape).background(p.accent)) }
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text(v.title, style = MaterialTheme.typography.bodyMedium)
            Text(
                when (val st = state) {
                    is NovaVoice.State.Downloading -> "Скачиваю… ${st.percent}%"
                    is NovaVoice.State.Failed -> "Не скачался: ${st.message}"
                    NovaVoice.State.Ready -> v.subtitle
                    NovaVoice.State.Missing -> "${v.subtitle} · не скачан, ${v.bytes / 1_000_000} МБ"
                },
                style = MaterialTheme.typography.bodySmall.copy(color = if (state is NovaVoice.State.Failed) p.danger else p.muted),
            )
        }
        when (state) {
            NovaVoice.State.Missing, is NovaVoice.State.Failed ->
                GhostButton("Скачать", { scope.launch(Dispatchers.IO) { if (c.voice.nova.download(v.id)) onSelect() } }, icon = Icons.Rounded.Download)
            is NovaVoice.State.Downloading -> Unit
            NovaVoice.State.Ready -> if (selected) Tag("Выбран", p.accent)
        }
    }
}

@Composable
private fun WindowsVoices(c: DesktopContainer, s: DesktopSettings.Values, testing: Boolean, test: () -> Unit) {
    val p = palette
    var voices by remember { mutableStateOf<List<SpeechOutput.Voice>?>(null) }
    LaunchedEffect(Unit) { voices = withContext(Dispatchers.IO) { c.voice.output.voices() } }
    val russian = voices?.filter { it.russian }.orEmpty()
    if (!c.voice.output.available) { Hint("Голоса Windows недоступны на этой системе."); return }
    Text("Голос Windows", style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 14.dp, bottom = 6.dp))
    when {
        voices == null -> Text("Ищу голоса…", style = MaterialTheme.typography.bodySmall)
        else -> Dropdown(
            listOf("" to (russian.firstOrNull()?.let { "Автоматически (${it.name})" } ?: "Автоматически")) + voices!!.map { it.name to "${it.name} · ${it.culture}" },
            s.voiceName, { v -> c.settings.update { it.copy(voiceName = v) } },
        )
    }
    if (voices != null && russian.isEmpty()) Text(
        "В Windows нет русского голоса — ответы будут читаться с английским акцентом. Выберите «Голос Нова» выше или добавьте русский: " +
            "Параметры → Время и язык → Язык и регион → Русский → Речь.",
        style = MaterialTheme.typography.bodySmall.copy(color = p.warning), modifier = Modifier.padding(top = 8.dp),
    )
    Text("Скорость речи", style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 14.dp))
    Row(verticalAlignment = Alignment.CenterVertically) {
        Slider(
            s.speechRate.toFloat(), { v -> c.settings.update { it.copy(speechRate = v.toInt()) } }, valueRange = -5f..5f, steps = 9,
            modifier = Modifier.weight(1f),
            colors = SliderDefaults.colors(thumbColor = p.accent, activeTrackColor = p.accent, inactiveTrackColor = p.surfaceHover),
        )
        GhostButton(if (testing) "Говорю…" else "Прослушать", test, icon = Icons.AutoMirrored.Rounded.VolumeUp, modifier = Modifier.padding(start = 12.dp))
    }
}
