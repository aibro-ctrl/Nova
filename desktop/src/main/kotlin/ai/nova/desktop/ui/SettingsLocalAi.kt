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

/**
 * Локальная модель: своя нейросеть на компьютере, как на телефоне. Без ключей и без интернета —
 * первый раз скачивается сборка llama.cpp и файл модели (0,8–1,9 ГБ), дальше всё работает офлайн.
 */
@Composable
internal fun LocalAiSection(c: DesktopContainer, s: ai.nova.desktop.DesktopSettings.Values) {
    val p = palette
    val state by c.llm.state.collectAsState()
    // Список не кэшируем: человек добавил модель — она должна появиться сразу.
    val models = c.localModels
    val selected = LocalModels.byId(s.localModelId, c.customModels)
    val unsupported = c.llm.unsupported()
    val downloaded = c.llm.modelDownloaded(selected)
    var adding by remember { mutableStateOf(false) }
    var toast by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Локальная модель", style = MaterialTheme.typography.titleLarge)
                Text(
                    "Своя нейросеть на этом компьютере: отвечает без интернета и без ключей, ничего не отправляет наружу.",
                    style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 2.dp),
                )
            }
            ToggleSwitch(s.localModelOn && unsupported == null) { on ->
                if (on) c.enableLocalModel(selected) else c.disableLocalModel()
            }
        }
        Divider(Modifier.padding(vertical = 16.dp))
        Text("Модель", style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(bottom = 6.dp))
        Dropdown(
            models.map { it.id to "${it.title} · ${it.sizeText}" }, selected.id,
            { id ->
                val m = LocalModels.byId(id, c.customModels)
                c.settings.update { it.copy(localModelId = id) }
                // Переключили на другую модель, пока включена — перезапускаем сервер с ней.
                if (s.localModelOn) c.enableLocalModel(m)
            },
        )
        Text(
            if (selected.ram > 0) "${selected.about} Нужно ${selected.ramText} и ${selected.sizeText} на диске."
            else "${selected.about} ${if (selected.fromDisk) "Файл: ${selected.localPath}" else "Размер: ${selected.sizeText}"}",
            style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 10.dp),
        )
        // Своя модель — это файл или репозиторий, который человек добавил сам: его можно и убрать.
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 12.dp)) {
            GhostButton("Добавить модель", { adding = true }, icon = Icons.Rounded.Add)
            GhostButton("Свой файл .gguf", {
                pickGgufFile()?.let { file ->
                    val model = LocalModelBook.fromFile(file)
                    toast = if (c.addCustomModel(model)) true to "Добавила «${model.title}». Осталось включить."
                    else false to "Больше ${LocalModelBook.LIMIT} моделей не полагается — уберите лишние."
                }
            }, icon = Icons.Rounded.FolderOpen)
        }
        if (selected.custom) {
            GhostButton("Убрать «${selected.title}» из списка", {
                c.removeCustomModel(selected)
                toast = true to "Убрала из списка. Файл на диске остался."
            }, danger = true, modifier = Modifier.padding(top = 8.dp))
        }
        toast?.let { (ok, text) ->
            Text(
                text,
                style = MaterialTheme.typography.bodySmall.copy(color = if (ok) p.success else p.danger),
                modifier = Modifier.padding(top = 8.dp),
            )
        }

        if (unsupported != null) {
            Text(unsupported, style = MaterialTheme.typography.bodySmall.copy(color = p.danger), modifier = Modifier.padding(top = 14.dp))
            return@Panel
        }

        when (val st = state) {
            is LocalLlm.State.Working -> {
                Text(st.title, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 16.dp))
                if (st.total > 0) {
                    val fraction = (st.done.toFloat() / st.total).coerceIn(0f, 1f)
                    Box(
                        Modifier.padding(top = 8.dp).fillMaxWidth().clip(RoundedCornerShape(4.dp)).background(p.surfaceHover),
                    ) {
                        Box(Modifier.fillMaxWidth(fraction).clip(RoundedCornerShape(4.dp)).background(p.accent).padding(vertical = 3.dp))
                    }
                    Text(
                        "${(fraction * 100).toInt()}% · ${mb(st.done)} из ${mb(st.total)}",
                        style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp),
                    )
                } else {
                    Text("Это может занять пару минут.", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp))
                }
            }

            is LocalLlm.State.Ready -> Row(
                Modifier.padding(top = 14.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(p.success.copy(alpha = 0.1f)).padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.CheckCircle, null, tint = p.success, modifier = Modifier.size(18.dp))
                Text(
                    "${st.model.title} работает. Нова отвечает без интернета и не отправляет данные наружу.",
                    style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(start = 10.dp),
                )
            }

            is LocalLlm.State.Failed -> Row(
                Modifier.padding(top = 14.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(p.danger.copy(alpha = 0.1f)).padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.ErrorOutline, null, tint = p.danger, modifier = Modifier.size(18.dp))
                Text(st.message, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(start = 10.dp))
            }

            LocalLlm.State.Off -> Unit
        }

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 18.dp)) {
            if (!downloaded) {
                GhostButton("Скачать заранее", { c.downloadLocalModel(selected) }, icon = Icons.Rounded.Download)
            } else {
                GhostButton("Удалить с диска", { c.deleteLocalModel(selected) }, danger = true)
            }
            Text(
                if (downloaded) "Файл модели уже скачан." else "При включении модель скачается сама — заранее скачивать не обязательно.",
                style = MaterialTheme.typography.bodySmall,
            )
        }
        Text(
            "Модель хранится в папке данных Нова рядом с базой. Здесь же лежит llama.cpp — сервер, который её запускает: " +
                "ставится из готового архива, компилятор не нужен. Свой файл .gguf работает с того места, где он лежит.",
            style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 14.dp),
        )
    }
    if (adding) AddModelDialog(
        c,
        onDismiss = { adding = false },
        onAdded = { model ->
            toast = if (c.addCustomModel(model)) true to "Добавила «${model.title}». Осталось включить."
            else false to "Больше ${LocalModelBook.LIMIT} моделей не полагается — уберите лишние."
            adding = false
        },
    )
}

/** Выбор файла модели: обычный системный диалог, как для фото фона. */
private fun pickGgufFile(): File? {
    val chooser = JFileChooser(File(System.getProperty("user.home"), "Downloads")).apply {
        dialogTitle = "Файл модели .gguf"
        fileSelectionMode = JFileChooser.FILES_ONLY
        fileFilter = javax.swing.filechooser.FileNameExtensionFilter("Модель GGUF", "gguf")
    }
    if (chooser.showOpenDialog(null) != JFileChooser.APPROVE_OPTION) return null
    return chooser.selectedFile?.takeIf { it.isFile }
}

/**
 * Своя модель с Hugging Face: вводится «автор/модель», показываются только файлы .gguf,
 * выбирается один — и он попадает в список. Никаких ключей: Hugging Face отдаёт файлы без авторизации.
 */
@Composable
internal fun AddModelDialog(c: DesktopContainer, onDismiss: () -> Unit, onAdded: (ai.nova.desktop.llm.LocalModel) -> Unit) {
    val p = palette
    val scope = rememberCoroutineScope()
    val catalog = remember { HuggingFaceCatalog() }
    var repo by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var files by remember { mutableStateOf<List<ai.nova.core.ai.ModelFile>>(emptyList()) }
    fun look() {
        val clean = catalog.normalize(repo)
        if (!clean.contains('/')) {
            error = "Нужно название вида «автор/модель», например bartowski/Qwen2.5-7B-Instruct-GGUF"
            return
        }
        busy = true
        error = null
        files = emptyList()
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { catalog.files(clean) } }
                .onSuccess { list ->
                    files = list
                    if (list.isEmpty()) error = "В «$clean» нет готовых файлов .gguf — нужна сборка со словом GGUF в названии"
                }
                .onFailure { error = it.message ?: "Не получилось спросить Hugging Face — проверьте интернет" }
            busy = false
        }
    }
    NovaDialog("Своя локальная модель", onDismiss, width = 620.dp) {
        Field(repo, { repo = it }, "Репозиторий Hugging Face", "bartowski/Qwen2.5-7B-Instruct-GGUF", onSubmit = ::look)
        Text(
            "Имя вида «автор/модель» — его видно в адресе страницы на huggingface.co. Ссылку можно вставить целиком.",
            style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp, start = 4.dp),
        )
        if (busy) Text("Спрашиваю список файлов…", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 12.dp))
        error?.let { Text(it, style = MaterialTheme.typography.bodySmall.copy(color = p.danger), modifier = Modifier.padding(top = 12.dp)) }
        if (files.isNotEmpty()) {
            Text("Файлы модели", style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 14.dp, bottom = 6.dp))
            // Файлов у крупных репозиториев много: список прокручивается, а не уезжает за край окна.
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 280.dp)) {
                items(files.size) { index ->
                    val file = files[index]
                    val model = LocalModelBook.fromRepo(file)
                    val src = remember(file.path) { MutableInteractionSource() }
                    val hovered by src.collectIsHoveredAsState()
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                            .background(if (hovered) p.surfaceHigh else Color.Transparent)
                            .hoverable(src).clickable { onAdded(model) }.padding(horizontal = 8.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(file.title, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
                            Text(
                                listOfNotNull(file.quant.takeIf { it.isNotBlank() }, "%.1f ГБ".format(java.util.Locale.US, file.size / 1024.0 / 1024 / 1024))
                                    .joinToString(" · "),
                                style = MaterialTheme.typography.bodySmall.copy(color = p.muted),
                            )
                        }
                        Icon(Icons.Rounded.Add, null, tint = p.accent, modifier = Modifier.size(18.dp))
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 18.dp), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End)) {
            GhostButton("Отмена", onDismiss)
            AccentButton(if (busy) "Ищу…" else "Найти файлы", ::look, enabled = !busy && repo.isNotBlank())
        }
    }
}

/** «806 МБ» — размер для строки прогресса. */
private fun mb(bytes: Long): String = when {
    bytes >= 1024L * 1024 * 1024 -> "%.1f ГБ".format(java.util.Locale.US, bytes / 1024.0 / 1024 / 1024)
    else -> "%.0f МБ".format(java.util.Locale.US, bytes / 1024.0 / 1024)
}
