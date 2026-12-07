package ai.nova.app.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Графики здоровья: столбики по дням и лента с точками.
 *
 * Общее у них — одна сетка: высота области данных, место под подписи дней, пунктирная линия цели
 * и мягкие скругления. Столбики растут из нуля при появлении данных, поэтому цифры «оживают»
 * не скачком, а коротким движением — так график читается как график, а не как раскраска.
 */

/** Высота области данных без подписей дней. */
private val ChartPlot: Dp = 118.dp

/** Полоса под подписи дней. */
private val ChartLabels: Dp = 20.dp

/** Сколько места оставить сверху: там же подпись линии цели. */
private val ChartTop: Dp = 14.dp

private val minBar: Dp = 3.dp
private val maxBar: Dp = 26.dp

/**
 * Столбики по дням: [values] и [labels] одинаковой длины.
 *
 * [selected] подсвечивает день — выбранный столбик горит полностью, остальные притушены.
 * [colors] задаёт цвет каждому столбику (сон: короткая ночь выделяется), иначе берётся [color].
 */
@Composable
fun BarChart(
    values: List<Float>,
    labels: List<String>,
    modifier: Modifier = Modifier,
    selected: Int = -1,
    goal: Float? = null,
    goalLabel: String? = null,
    colors: List<Color>? = null,
    color: Color = MaterialTheme.colorScheme.primary,
    onSelect: ((Int) -> Unit)? = null,
) {
    val grid = MaterialTheme.colorScheme.outlineVariant
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant
    val measurer = rememberTextMeasurer()
    val appear = remember { Animatable(0f) }
    // Данные пришли или сменился период — столбики заново поднимаются из нуля.
    LaunchedEffect(values) {
        appear.snapTo(0f)
        appear.animateTo(1f, tween(520, easing = FastOutSlowInEasing))
    }
    val touch = if (onSelect != null) {
        Modifier.pointerInput(values.size) {
            detectTapGestures { offset ->
                val count = values.size
                if (count == 0) return@detectTapGestures
                val slot = size.width.toFloat() / count
                onSelect((offset.x / slot).toInt().coerceIn(0, count - 1))
            }
        }
    } else {
        Modifier
    }
    Canvas(modifier.fillMaxWidth().height(ChartTop + ChartPlot + ChartLabels).then(touch)) {
        val count = values.size
        if (count == 0) return@Canvas
        val labelHeight = ChartLabels.toPx()
        val baseY = size.height - labelHeight
        val plotTop = ChartTop.toPx()
        val plotHeight = baseY - plotTop
        val slot = size.width / count

        val goalY = goal?.takeIf { it > 0f }?.let { baseY - plotHeight * (it / scaleMax(values, goal)) }
        if (selected in values.indices) {
            drawRoundRect(
                color.copy(alpha = 0.10f),
                topLeft = Offset(slot * selected + slot * 0.06f, plotTop * 0.35f),
                size = Size(slot * 0.88f, baseY - plotTop * 0.35f),
                cornerRadius = CornerRadius(10.dp.toPx()),
            )
        }
        drawLine(grid.copy(alpha = 0.7f), Offset(0f, baseY), Offset(size.width, baseY), strokeWidth = 1.dp.toPx())
        if (goalY != null) {
            drawLine(
                color.copy(alpha = 0.5f), Offset(0f, goalY), Offset(size.width, goalY),
                strokeWidth = 1.4.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(7f, 6f)),
            )
            goalLabel?.let {
                val layout = measurer.measure(it, style = chartLabelStyle(labelColor, 10.sp))
                drawText(
                    layout,
                    topLeft = Offset(
                        (size.width - layout.size.width).coerceAtLeast(0f),
                        (goalY - layout.size.height - 2.dp.toPx()).coerceAtLeast(0f),
                    ),
                )
            }
        }

        val barWidth = (slot * 0.56f).coerceIn(minBar.toPx(), maxBar.toPx())
        val max = scaleMax(values, goal)
        values.forEachIndexed { i, value ->
            val height = (value / max) * plotHeight * appear.value
            val left = slot * i + (slot - barWidth) / 2f
            val barColor = colors?.getOrNull(i) ?: color
            if (height < 2.dp.toPx()) {
                // День без данных: тонкая зарубка на базовой линии, чтобы место не выглядело дырой.
                drawRoundRect(
                    grid.copy(alpha = 0.6f),
                    topLeft = Offset(left, baseY - 2.dp.toPx()),
                    size = Size(barWidth, 2.dp.toPx()),
                    cornerRadius = CornerRadius(2f),
                )
            } else {
                val path = roundedTopBar(left, baseY - height, barWidth, height)
                drawPath(
                    path,
                    Brush.verticalGradient(listOf(barColor, barColor.copy(alpha = 0.55f)), startY = baseY - height, endY = baseY),
                    alpha = if (selected < 0 || selected == i) 1f else 0.45f,
                )
            }
        }
        drawDayLabels(measurer, labels, slot, baseY, labelColor)
    }
}

/**
 * Лента значений: пульс по дням. Пропуски не соединяются — где данных нет, линия рвётся.
 * Отдельной точкой показывается выбранный день.
 */
@Composable
fun LineChart(
    values: List<Float?>,
    labels: List<String>,
    modifier: Modifier = Modifier,
    selected: Int = -1,
    color: Color = MaterialTheme.colorScheme.primary,
    onSelect: ((Int) -> Unit)? = null,
) {
    val grid = MaterialTheme.colorScheme.outlineVariant
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant
    val ring = MaterialTheme.colorScheme.surface
    val measurer = rememberTextMeasurer()
    val appear = remember { Animatable(0f) }
    LaunchedEffect(values) {
        appear.snapTo(0f)
        appear.animateTo(1f, tween(520, easing = FastOutSlowInEasing))
    }
    val touch = if (onSelect != null) {
        Modifier.pointerInput(values.size) {
            detectTapGestures { offset ->
                val count = values.size
                if (count == 0) return@detectTapGestures
                val slot = size.width.toFloat() / count
                onSelect((offset.x / slot).toInt().coerceIn(0, count - 1))
            }
        }
    } else {
        Modifier
    }
    Canvas(modifier.fillMaxWidth().height(ChartTop + ChartPlot + ChartLabels).then(touch)) {
        val count = values.size
        if (count == 0) return@Canvas
        val baseY = size.height - ChartLabels.toPx()
        val plotTop = ChartTop.toPx()
        val plotHeight = baseY - plotTop
        val slot = size.width / count
        val numbers = values.filterNotNull()
        if (numbers.isEmpty()) return@Canvas
        val low = numbers.min()
        val high = numbers.max()
        val span = (high - low).takeIf { it > 0.5f } ?: 1f
        fun yOf(v: Float): Float = baseY - plotHeight * (0.08f + 0.84f * ((v - low) / span)) * appear.value

        drawLine(grid.copy(alpha = 0.7f), Offset(0f, baseY), Offset(size.width, baseY), strokeWidth = 1.dp.toPx())

        // Отрезки без пропусков: рисуем каждый отдельно, чтобы обрыв данных был видно.
        val segments = mutableListOf<List<Offset>>()
        var current = mutableListOf<Offset>()
        values.forEachIndexed { i, v ->
            if (v == null) {
                if (current.isNotEmpty()) { segments += current; current = mutableListOf() }
            } else {
                current += Offset(slot * i + slot / 2f, yOf(v))
            }
        }
        if (current.isNotEmpty()) segments += current

        segments.forEach { points ->
            if (points.size >= 2) {
                val line = smoothPath(points)
                val area = Path().apply {
                    addPath(line)
                    lineTo(points.last().x, baseY)
                    lineTo(points.first().x, baseY)
                    close()
                }
                drawPath(
                    area,
                    Brush.verticalGradient(listOf(color.copy(alpha = 0.30f), color.copy(alpha = 0.02f)), startY = plotTop, endY = baseY),
                )
                drawPath(line, color, style = Stroke(width = 2.6.dp.toPx(), cap = StrokeCap.Round))
            }
        }
        values.forEachIndexed { i, v ->
            if (v == null) return@forEachIndexed
            val center = Offset(slot * i + slot / 2f, yOf(v))
            val radius = if (i == selected) 5.dp.toPx() else 3.dp.toPx()
            drawCircle(ring, radius + 2.dp.toPx(), center)
            drawCircle(color, radius, center)
        }
        drawDayLabels(measurer, labels, slot, baseY, labelColor)
    }
}

/** Общая шкала столбиков: данные и цель на одном масштабе, с запасом сверху под подпись. */
private fun scaleMax(values: List<Float>, goal: Float?): Float {
    val top = maxOf(values.maxOrNull() ?: 0f, goal ?: 0f)
    return if (top <= 0f) 1f else top * 1.16f
}

/** Столбик со скруглённым верхом: низ ровный, верх — как капля. */
private fun roundedTopBar(left: Float, top: Float, width: Float, height: Float): Path {
    val radius = minOf(width / 2f, height)
    return Path().apply {
        moveTo(left, top + height)
        lineTo(left, top + radius)
        quadraticTo(left, top, left + radius, top)
        lineTo(left + width - radius, top)
        quadraticTo(left + width, top, left + width, top + radius)
        lineTo(left + width, top + height)
        close()
    }
}

/** Плавная линия через середины отрезков: без острых углов и без выбросов сплайна. */
private fun smoothPath(points: List<Offset>): Path = Path().apply {
    moveTo(points.first().x, points.first().y)
    for (i in 1 until points.size) {
        val from = points[i - 1]
        val to = points[i]
        val middle = (from.x + to.x) / 2f
        cubicTo(middle, from.y, middle, to.y, to.x, to.y)
    }
}

private fun chartLabelStyle(color: Color, size: TextUnit): TextStyle =
    TextStyle(fontSize = size, color = color, fontWeight = FontWeight.Medium)

/** Подписи дней под графиком: на месяце — каждые пять дней, иначе все. */
private fun DrawScope.drawDayLabels(measurer: TextMeasurer, labels: List<String>, slot: Float, baseY: Float, color: Color) {
    val count = labels.size
    if (count == 0) return
    val step = when {
        count <= 7 -> 1
        count <= 15 -> 2
        else -> 5
    }
    val style = chartLabelStyle(color, 10.sp)
    labels.forEachIndexed { i, label ->
        if (label.isEmpty()) return@forEachIndexed
        if (i % step != 0 && i != count - 1) return@forEachIndexed
        val layout = measurer.measure(label, style = style)
        val centerX = slot * i + slot / 2f
        val left = (centerX - layout.size.width / 2f).coerceIn(0f, (size.width - layout.size.width).coerceAtLeast(0f))
        drawText(layout, topLeft = Offset(left, baseY + 5.dp.toPx()))
    }
}
