package ai.nova.desktop.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.ContextMenuArea
import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.WindowState
import androidx.compose.ui.window.rememberWindowState
import ai.nova.desktop.DesktopContainer
import ai.nova.desktop.voice.VoiceController
import java.awt.GraphicsEnvironment
import kotlin.math.roundToInt

/** Верхняя и нижняя границы размера значка: меньше не попасть мышью, больше — заслоняет работу. */
private const val WIDGET_MIN = 120
private const val WIDGET_MAX = 320

/** Высота окна чуть больше ширины: под сферой помещается подпись. */
private fun widgetHeight(width: Int): Int = width + 44

/**
 * Плавающий значок Нова на рабочем столе: прозрачный фон, только сфера и подпись.
 *
 * Нажал — Нова слушает, ещё раз — замолчала. Окно программы открывать не нужно: значок висит
 * поверх всех окон. Двойной щелчок открывает саму программу. Фокус значок не забирает,
 * поэтому можно продолжать работать в других окнах.
 */
@Composable
fun DesktopWidget(c: DesktopContainer, dark: Boolean, accent: Accent, onOpen: () -> Unit) {
    val settings by c.settings.state.collectAsState()
    if (!settings.widgetOn) return
    val area = GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds
    // Ширину значка человек задаёт сам: перетаскиванием края или в настройках. Окно создаётся
    // один раз — пересоздание на каждое изменение настроек заставляло рабочий стол перерисовываться.
    val width = settings.widgetSize.coerceIn(WIDGET_MIN, WIDGET_MAX)
    val height = widgetHeight(width)
    val state = rememberWindowState(
        size = DpSize(width.dp, height.dp),
        position = settings.widgetX?.let { x -> settings.widgetY?.let { y -> WindowPosition(x.dp, y.dp) } }
            ?: WindowPosition((area.x + area.width - width - 24).dp, (area.y + area.height - height - 24).dp),
    )
    // Размер из настроек (меню значка или настройки программы) применяем к окну.
    androidx.compose.runtime.LaunchedEffect(width) {
        if (kotlin.math.abs(state.size.width.value - width) > 1f) state.size = DpSize(width.dp, height.dp)
    }
    // Значок растянули краем окна — запоминаем новый размер, но не затираем размер из настроек.
    androidx.compose.runtime.LaunchedEffect(state.size.width) {
        val actual = state.size.width.value.toInt().coerceIn(WIDGET_MIN, WIDGET_MAX)
        val saved = c.settings.state.value.widgetSize.coerceIn(WIDGET_MIN, WIDGET_MAX)
        if (kotlin.math.abs(actual - saved) > 1) c.settings.update { it.copy(widgetSize = actual) }
    }
    Window(
        onCloseRequest = { c.settings.update { it.copy(widgetOn = false) } },
        state = state,
        title = settings.assistantName,
        undecorated = true,
        // Прозрачный фон — значок без рамки: видна только сфера. На части видеокарт Windows
        // прозрачность не рисуется, поэтому у сферы есть своя мягкая подложка.
        transparent = true,
        // Размер меняется перетаскиванием края окна — как у обычного окна на рабочем столе.
        resizable = true,
        // Фокус не забираем: человек разговаривает, продолжая работать в других программах.
        focusable = false,
        alwaysOnTop = true,
    ) {
        // Место значка хранится в dp (как WindowPosition), а окно двигается в пикселях.
        // Делим на масштаб экрана, иначе на мониторе с увеличением значок уезжал бы после перезапуска.
        val density = LocalDensity.current.density
        DisposableEffect(Unit) {
            onDispose {
                c.settings.update {
                    it.copy(
                        widgetX = (window.x / density).roundToInt(),
                        widgetY = (window.y / density).roundToInt(),
                    )
                }
            }
        }
        NovaTheme(dark, accent) { WidgetBody(c, onOpen, window, state, width, settings.widgetBackdrop) }
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalComposeUiApi::class)
@Composable
private fun WidgetBody(
    c: DesktopContainer,
    onOpen: () -> Unit,
    window: java.awt.Window,
    state: WindowState,
    width: Int,
    backdrop: Boolean,
) {
    val p = palette
    val density = LocalDensity.current.density
    val orbSize = (width * 0.62f).toInt()
    val assistantName = c.settings.state.collectAsState().value.assistantName
    val voice by c.voice.state.collectAsState()
    val waiting by c.voice.waitingForName.collectAsState()
    var hovered by remember { mutableStateOf(false) }
    var dragging by remember { mutableStateOf(false) }
    val mode = when (voice) {
        is VoiceController.State.Listening -> OrbMode.LISTENING
        is VoiceController.State.Thinking, is VoiceController.State.Preparing -> OrbMode.THINKING
        is VoiceController.State.Speaking -> OrbMode.SPEAKING
        is VoiceController.State.Error -> OrbMode.ERROR
        VoiceController.State.Idle -> OrbMode.IDLE
    }
    val level = (voice as? VoiceController.State.Listening)?.level ?: 0f
    val caption = when (val v = voice) {
        is VoiceController.State.Listening -> v.partial.ifBlank { "Слушаю…" }
        is VoiceController.State.Thinking -> "Думаю…"
        is VoiceController.State.Speaking -> "Говорю…"
        is VoiceController.State.Preparing -> "Готовлю слух…"
        is VoiceController.State.Error -> v.message
        VoiceController.State.Idle -> if (waiting) "Жду имя" else ""
    }
    Column(
        Modifier.fillMaxSize()
            // Значок можно перетащить в любое место экрана: окно без рамки, двигаем сами.
            // Тянем настоящее окно по экранному курсору, а не пересчитываем Compose-состояние
            // на каждое движение мыши: иначе прозрачное окно перерисовывается и drag дёргается.
            .pointerInput(Unit) {
                var grab = java.awt.Point(0, 0)
                detectDragGestures(
                    onDragStart = {
                        val cursor = java.awt.MouseInfo.getPointerInfo()?.location
                        val at = window.location
                        grab = if (cursor != null) java.awt.Point(cursor.x - at.x, cursor.y - at.y) else java.awt.Point(0, 0)
                        dragging = true
                    },
                    onDragEnd = {
                        dragging = false
                        c.settings.update {
                            it.copy(
                                widgetX = (window.x / density).roundToInt(),
                                widgetY = (window.y / density).roundToInt(),
                            )
                        }
                    },
                    onDragCancel = { dragging = false },
                ) { change, _ ->
                    change.consume()
                    val cursor = java.awt.MouseInfo.getPointerInfo()?.location ?: return@detectDragGestures
                    window.setLocation(cursor.x - grab.x, cursor.y - grab.y)
                }
            }
            .onPointerEvent(PointerEventType.Enter) { hovered = true }
            .onPointerEvent(PointerEventType.Exit) { hovered = false }
            // В покое значок полупрозрачный: он не должен заслонять работу.
            .alpha(if (hovered || voice !is VoiceController.State.Idle) 1f else 0.82f),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        // Правый клик — настройки значка: размер, фон, звук, скрыть. Не нужно идти в окно программы.
        ContextMenuArea(
            items = {
                listOf(
                    ContextMenuItem("Открыть $assistantName") { onOpen() },
                    ContextMenuItem(if (voice is VoiceController.State.Listening) "Замолчать" else "Слушать") { c.voice.toggle() },
                    ContextMenuItem("Крупнее") { grow(c, width, 40) },
                    ContextMenuItem("Мельче") { grow(c, width, -40) },
                    ContextMenuItem(if (backdrop) "Без фона" else "Мягкий фон") {
                        c.settings.update { it.copy(widgetBackdrop = !backdrop) }
                    },
                    ContextMenuItem("Скрыть значок") { c.settings.update { it.copy(widgetOn = false) } },
                )
            },
        ) {
            Box(
                Modifier
                    .size((orbSize + 28).dp)
                    .clip(CircleShape)
                    // Фона по умолчанию нет: раньше вокруг орба висел серый круг.
                    .then(
                        if (backdrop) {
                            Modifier.background(p.background.copy(alpha = 0.55f)).border(1.dp, p.outline.copy(alpha = 0.5f), CircleShape)
                        } else {
                            Modifier
                        },
                    )
                    .pointerHoverIcon(PointerIcon.Hand)
                    .combinedClickable(
                        onClick = { c.voice.toggle() },
                        onDoubleClick = onOpen,
                    )
                    .padding(14.dp),
                contentAlignment = Alignment.Center,
            ) {
                Orb(orbSize.dp, level = level, mode = mode)
            }
        }
        if (caption.isNotBlank()) {
            Text(
                caption,
                style = MaterialTheme.typography.bodySmall,
                color = if (voice is VoiceController.State.Error) p.danger else p.muted,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = (width - 16).dp)
                    .padding(top = 6.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(p.background.copy(alpha = 0.66f))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
    }
}

/** Размер значка из меню: шаг по 40 пикселей, в разумных пределах. */
private fun grow(c: DesktopContainer, current: Int, delta: Int) {
    c.settings.update { it.copy(widgetSize = (current + delta).coerceIn(WIDGET_MIN, WIDGET_MAX)) }
}
