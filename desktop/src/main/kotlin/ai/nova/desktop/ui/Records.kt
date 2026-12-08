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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.StickyNote2
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ai.nova.core.assistant.RuFormat
import ai.nova.core.model.MemoryItem
import ai.nova.core.model.Note
import ai.nova.core.model.NoteKind
import ai.nova.core.search.SearchHit
import ai.nova.desktop.DesktopContainer
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZoneId

/** Категории памяти — те же, что на телефоне. */
private val MEMORY_CATEGORIES = listOf("other" to "Разное", "preference" to "Предпочтение", "fact" to "Факт", "goal" to "Цель", "person" to "Люди")
private fun categoryRu(c: String) = MEMORY_CATEGORIES.firstOrNull { it.first == c }?.second ?: c.replaceFirstChar { it.uppercase() }

/** Вкладка «Записи» — как на телефоне: заметки, идеи, память о вас, здоровье и поиск по всему. */
@Composable
fun RecordsScreen(c: DesktopContainer) {
    val p = palette
    val notes by remember { c.store.notes.observe(NoteKind.NOTE) }.collectAsState(emptyList())
    val ideas by remember { c.store.notes.observe(NoteKind.IDEA) }.collectAsState(emptyList())
    val memories by remember { c.store.memories.observe() }.collectAsState(emptyList())
    val name = c.settings.state.collectAsState().value.assistantName
    var segment by remember { mutableStateOf(0) }
    var query by remember { mutableStateOf("") }
    var hits by remember { mutableStateOf<List<SearchHit>>(emptyList()) }
    var editing by remember { mutableStateOf<Note?>(null) }
    var creating by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<Note?>(null) }
    var memory by remember { mutableStateOf<MemoryItem?>(null) }
    var newMemory by remember { mutableStateOf(false) }
    // Массовое выделение: «Выбрать» превращает карточки в отметки, удаление — одним действием.
    var selecting by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
    var deletingMany by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(query) {
        if (query.isBlank()) { hits = emptyList(); return@LaunchedEffect }
        delay(250)
        hits = runCatching { c.search.search(query, limit = 40, minScore = 0.2) }.getOrDefault(emptyList())
    }
    val list = if (segment == 1) ideas else notes
    WithToast { toast ->
        Page {
            LazyVerticalGrid(
                GridCells.Adaptive(300.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(14.dp),
                contentPadding = PaddingValues(bottom = 24.dp),
            ) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Column {
                        PageHeader(
                            "Записи",
                            if (selecting) {
                                "Выбрано ${RuFormat.count(selected.size, "запись", "записи", "записей")}"
                            } else {
                                "${RuFormat.count(notes.size, "заметка", "заметки", "заметок")} · ${RuFormat.count(ideas.size, "идея", "идеи", "идей")} · ${memories.size} в памяти"
                            },
                        ) {
                            if (selecting) {
                                GhostButton("Снять выделение", { selected = emptySet() }, enabled = selected.isNotEmpty())
                                GhostButton("Удалить", { deletingMany = true }, icon = Icons.Rounded.DeleteOutline, danger = true, enabled = selected.isNotEmpty())
                                GhostButton("Готово", { selecting = false; selected = emptySet() }, icon = Icons.Rounded.Close)
                            } else {
                                when (segment) {
                                    0, 1 -> AccentButton(if (segment == 1) "Новая идея" else "Новая заметка", { creating = true }, icon = Icons.Rounded.Add)
                                    2 -> AccentButton("Запомнить", { newMemory = true }, icon = Icons.Rounded.Add)
                                    else -> Unit
                                }
                                if (segment == 0 || segment == 1) {
                                    if (list.isNotEmpty()) GhostButton("Выбрать", { selecting = true }, icon = Icons.Rounded.CheckCircle)
                                }
                            }
                        }
                        Field(
                            query, { query = it }, null, "Найти во всех записях: заметки, идеи, задачи, память",
                            trailing = { Icon(Icons.Rounded.Search, null, tint = p.faint, modifier = Modifier.size(18.dp)) },
                        )
                        if (query.isBlank()) {
                            Segmented(
                                listOf(0 to "Заметки · ${notes.size}", 1 to "Идеи · ${ideas.size}", 2 to "Память · ${memories.size}"),
                                segment, { segment = it }, Modifier.padding(top = 14.dp, bottom = 4.dp),
                            )
                        }
                    }
                }
                if (query.isNotBlank()) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Panel {
                            SectionLabel(if (hits.isEmpty()) "Ничего не нашла" else "Найдено: ${hits.size}")
                            hits.forEachIndexed { i, h ->
                                if (i > 0) Divider(Modifier.padding(vertical = 4.dp))
                                Column(Modifier.padding(vertical = 6.dp)) {
                                    Text(h.doc.title, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(
                                        listOf(h.doc.type.titleRu, h.doc.body.take(160)).filter { it.isNotBlank() }.joinToString(" · "),
                                        style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                } else when (segment) {
                    0, 1 -> {
                        if (list.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
                            EmptyState(
                                if (segment == 1) Icons.Rounded.Lightbulb else Icons.AutoMirrored.Rounded.StickyNote2,
                                if (segment == 1) "Идей пока нет" else "Заметок пока нет",
                                if (segment == 1) "Нажмите «Новая идея» или скажите: «$name, у меня идея — …»" else "Нажмите «Новая заметка» или скажите: «запиши заметку …»",
                            )
                        }
                        items(list, key = { it.id }) { n ->
                            NoteCard(
                                n,
                                onOpen = { editing = n },
                                onDelete = { deleting = n },
                                selected = if (selecting) n.id in selected else null,
                                onSelect = {
                                    selected = if (n.id in selected) selected - n.id else selected + n.id
                                },
                            )
                        }
                    }
                    else -> item(span = { GridItemSpan(maxLineSpan) }) {
                        if (memories.isEmpty()) {
                            EmptyState(Icons.Rounded.Psychology, "Пока ничего не запомнила", "Нажмите «Запомнить» или скажите: «$name, запомни, что я люблю зелёный чай»")
                        } else {
                            Panel {
                                SectionLabel("Что ${name} помнит о вас")
                                memories.forEachIndexed { i, m ->
                                    if (i > 0) Divider(Modifier.padding(vertical = 2.dp))
                                    ListRow(m.content, categoryRu(m.category), onClick = { memory = m })
                                }
                            }
                        }
                    }
                }
            }
        }
        if (creating || editing != null) NoteEditor(
            editing, if (segment == 1) NoteKind.IDEA else NoteKind.NOTE,
            onSave = { kind, title, content ->
                val e = editing
                scope.launch {
                    runCatching {
                        if (e == null) c.store.notes.create(kind, title, content) else c.store.notes.update(e.copy(kind = kind, title = title, content = content))
                    }.onSuccess { toast(true to if (e == null) "Записала." else "Сохранила.") }
                        .onFailure { toast(false to "Не получилось сохранить: ${it.message}") }
                }
            },
            onDelete = { n -> deleting = n },
            onDismiss = { creating = false; editing = null },
        )
        if (deletingMany) {
            val ids = selected.toList()
            ConfirmDialog(
                "Удалить ${RuFormat.count(ids.size, "запись", "записи", "записей")}?",
                "Выбранные записи исчезнут — разом, без по одной.",
                "Удалить",
                onConfirm = {
                    scope.launch {
                        var failed = 0
                        ids.forEach { id -> runCatching { c.store.notes.delete(id) }.onFailure { failed++ } }
                        val count = RuFormat.count(ids.size, "запись", "записи", "записей")
                        toast(if (failed == 0) true to "Удалила: $count." else false to "Не всё удалилось: $failed")
                    }
                    deletingMany = false
                    selecting = false
                    selected = emptySet()
                },
                onDismiss = { deletingMany = false },
            )
        }
        deleting?.let { n ->
            ConfirmDialog(
                "Удалить запись?", "«${n.title.ifBlank { n.content.take(40) }}» исчезнет из записей.", "Удалить",
                onConfirm = { scope.launch { c.store.notes.delete(n.id); toast(true to "Удалила.") }; editing = null },
                onDismiss = { deleting = null },
            )
        }
        if (newMemory || memory != null) MemoryEditor(
            memory,
            onSave = { text, cat ->
                val m = memory
                scope.launch {
                    if (m == null) c.store.memories.create(text, cat) else c.store.memories.update(m.copy(content = text, category = cat))
                    toast(true to "Запомнила.")
                }
            },
            onDelete = { m -> scope.launch { c.store.memories.delete(m.id); toast(true to "Забыла.") } },
            onDismiss = { newMemory = false; memory = null },
        )
    }
}

/** Строка списка: заголовок, подпись, клик — открыть. */
@Composable
internal fun ListRow(title: String, subtitle: String?, onClick: (() -> Unit)? = null, trailing: (@Composable () -> Unit)? = null) {
    val p = palette
    val src = remember { MutableInteractionSource() }
    val hovered by src.collectIsHoveredAsState()
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(if (hovered && onClick != null) p.surfaceHigh else androidx.compose.ui.graphics.Color.Transparent)
            .hoverable(src).then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(horizontal = 8.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            if (!subtitle.isNullOrBlank()) Text(subtitle, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 2.dp))
        }
        if (trailing != null) trailing()
    }
}

@Composable
private fun NoteEditor(note: Note?, defaultKind: NoteKind, onSave: (NoteKind, String, String) -> Unit, onDelete: (Note) -> Unit, onDismiss: () -> Unit) {
    var kind by remember { mutableStateOf(note?.kind ?: defaultKind) }
    var title by remember { mutableStateOf(note?.title.orEmpty()) }
    var content by remember { mutableStateOf(note?.content.orEmpty()) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    val canSave = title.isNotBlank() || content.isNotBlank()
    fun save() {
        if (!canSave) return
        val t = title.trim().ifBlank { content.trim().lineSequence().first().take(60) }
        onSave(kind, t, content.trim())
        onDismiss()
    }
    NovaDialog(if (note == null) (if (kind == NoteKind.IDEA) "Новая идея" else "Новая заметка") else "Запись", onDismiss, width = 620.dp) {
        Segmented(listOf(NoteKind.NOTE to "Заметка", NoteKind.IDEA to "Идея"), kind, { kind = it })
        Field(title, { title = it }, "Название", "Например, пароль от Wi-Fi на даче", modifier = Modifier.padding(top = 16.dp), focusRequester = focus)
        Field(content, { content = it }, "Текст", "Что записать", lines = 10, onSubmit = ::save, modifier = Modifier.padding(top = 14.dp))
        Row(Modifier.fillMaxWidth().padding(top = 20.dp), verticalAlignment = Alignment.CenterVertically) {
            if (note != null) GhostButton("Удалить", { onDelete(note) }, icon = Icons.Rounded.DeleteOutline, danger = true)
            Text("Ctrl+Enter — сохранить", style = MaterialTheme.typography.labelSmall, modifier = Modifier.weight(1f).padding(start = 12.dp))
            GhostButton("Отмена", onDismiss)
            Box(Modifier.width(10.dp))
            AccentButton("Сохранить", ::save, enabled = canSave)
        }
    }
}

@Composable
private fun MemoryEditor(item: MemoryItem?, onSave: (String, String) -> Unit, onDelete: (MemoryItem) -> Unit, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf(item?.content.orEmpty()) }
    var category by remember { mutableStateOf(item?.category ?: "other") }
    var askDelete by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    NovaDialog(if (item == null) "Запомнить" else "Память", onDismiss, width = 560.dp) {
        Field(text, { text = it }, "Что запомнить", "Например: я не ем сладкое", lines = 3, focusRequester = focus)
        Text("Категория", style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 14.dp, bottom = 6.dp))
        Segmented(MEMORY_CATEGORIES, if (MEMORY_CATEGORIES.any { it.first == category }) category else "other", { category = it })
        Row(Modifier.fillMaxWidth().padding(top = 20.dp), verticalAlignment = Alignment.CenterVertically) {
            if (item != null) GhostButton("Забыть", { askDelete = true }, icon = Icons.Rounded.DeleteOutline, danger = true)
            Box(Modifier.weight(1f))
            GhostButton("Отмена", onDismiss)
            Box(Modifier.width(10.dp))
            AccentButton("Сохранить", { onSave(text.trim(), category); onDismiss() }, enabled = text.isNotBlank())
        }
    }
    if (askDelete && item != null) ConfirmDialog("Забыть?", "«${item.content.take(80)}»", "Забыть", onConfirm = { onDelete(item); onDismiss() }, onDismiss = { askDelete = false })
}

@Composable
private fun NoteCard(n: Note, onOpen: () -> Unit, onDelete: () -> Unit, selected: Boolean? = null, onSelect: () -> Unit = {}) {
    val p = palette
    val src = remember { MutableInteractionSource() }
    val hovered by src.collectIsHoveredAsState()
    val idea = n.kind == NoteKind.IDEA
    val marked = selected == true
    Column(
        Modifier.fillMaxWidth().height(184.dp).clip(RoundedCornerShape(16.dp))
            .background(if (marked) p.accent.copy(alpha = 0.12f) else if (hovered) p.surfaceHigh else p.surface)
            .border(
                1.dp,
                if (marked) p.accent else if (hovered) p.accent.copy(alpha = 0.4f) else p.outline,
                RoundedCornerShape(16.dp),
            )
            .hoverable(src).clickable(onClick = if (selected != null) onSelect else onOpen).padding(18.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.height(28.dp)) {
            if (selected != null) {
                Icon(
                    if (marked) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                    if (marked) "Выбрано" else "Не выбрано",
                    tint = if (marked) p.accent else p.muted,
                    modifier = Modifier.size(20.dp),
                )
                Box(Modifier.width(8.dp))
            }
            Icon(if (idea) Icons.Rounded.Lightbulb else Icons.AutoMirrored.Rounded.StickyNote2, null, tint = if (idea) p.warning else p.accent, modifier = Modifier.size(18.dp))
            Text(
                n.title.ifBlank { "Без названия" }, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(start = 8.dp),
            )
            if (hovered && selected == null) IconCircle(Icons.Rounded.DeleteOutline, "Удалить", onDelete, size = 28.dp)
        }
        Text(
            n.content, style = MaterialTheme.typography.bodyMedium.copy(color = p.muted), maxLines = 5, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(top = 10.dp),
        )
        Text(RuFormat.date(n.updatedAt.atZone(ZoneId.systemDefault()).toLocalDate(), LocalDate.now()).removePrefix("в "), style = MaterialTheme.typography.labelSmall)
    }
}
