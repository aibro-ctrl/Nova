package ai.nova.wear

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

enum class OrbMode { IDLE, LISTENING, THINKING, SPEAKING, ERROR }

/**
 * Свой цвет на каждое состояние: покой — фирменный мятный, слушаю — голубой, думаю — фиолетовый,
 * говорю — тёплый янтарный, ошибка — красный.
 */
private data class OrbColors(val top: Color, val core: Color, val deep: Color, val ink: Color)

private fun colorsFor(mode: OrbMode): OrbColors = when (mode) {
    OrbMode.IDLE -> OrbColors(Color(0xFFA6EEDC), Color(0xFF7BD8C0), Color(0xFF2C6E60), Color(0xFF06251E))
    OrbMode.LISTENING -> OrbColors(Color(0xFFA8DEFF), Color(0xFF5AC8FA), Color(0xFF1F6E96), Color(0xFF04222F))
    OrbMode.THINKING -> OrbColors(Color(0xFFCDBAFF), Color(0xFFA78BFA), Color(0xFF56379F), Color(0xFF1A0E33))
    OrbMode.SPEAKING -> OrbColors(Color(0xFFFFE0A8), Color(0xFFFFC46B), Color(0xFF9A6A1F), Color(0xFF2B1A00))
    OrbMode.ERROR -> OrbColors(Color(0xFFFF9A96), Color(0xFFFF5A5F), Color(0xFF8E1F26), Color(0xFFFFFFFF))
}

/**
 * Фирменная сфера Нова — тот же знак, что на телефоне, только крупнее: на часах она и есть весь экран.
 *
 * Мягкая асимметричная форма из полупрозрачных слоёв, тонкий контур и волна внутри. Состояние
 * видно без слов: покой — мятная и тихая, слушаю — голубая и дышит с голосом, думаю — фиолетовая,
 * по контуру бежит дуга, говорю — янтарная, волна двигается, ошибка — краснеет.
 */
@Composable
fun NovaOrb(mode: OrbMode, level: Float = 0f, modifier: Modifier = Modifier, size: Dp = 168.dp) {
    val target = colorsFor(mode)
    // Смена состояния — плавный перелив цвета, а не мгновенный щелчок: сфера «перекрашивается».
    val top by animateColorAsState(target.top, tween(420), label = "orb-top")
    val core by animateColorAsState(target.core, tween(420), label = "orb-core")
    val deep by animateColorAsState(target.deep, tween(420), label = "orb-deep")
    val ink by animateColorAsState(target.ink, tween(420), label = "orb-ink")
    val period = when (mode) {
        OrbMode.THINKING -> 3000
        OrbMode.LISTENING -> 5200
        OrbMode.SPEAKING -> 4200
        else -> 9000
    }
    val transition = rememberInfiniteTransition(label = "orb")
    val phase by transition.animateFloat(
        0f, 1f, infiniteRepeatable(tween(period, easing = LinearEasing), RepeatMode.Restart), label = "orb-phase",
    )
    val breath by transition.animateFloat(
        0f, 1f, infiniteRepeatable(tween(3600, easing = LinearEasing), RepeatMode.Reverse), label = "orb-breath",
    )
    val voice by animateFloatAsState(
        if (mode == OrbMode.LISTENING) level.coerceIn(0f, 1f) else 0f,
        spring(stiffness = 300f), label = "orb-voice",
    )

    Canvas(modifier.size(size)) {
        val radius = this.size.minDimension / 2f
        val cx = this.size.width / 2f
        val cy = this.size.height / 2f
        val wobble = when (mode) {
            OrbMode.IDLE -> 0.020f + 0.010f * breath
            OrbMode.LISTENING -> 0.035f + 0.030f * voice
            OrbMode.THINKING -> 0.055f
            OrbMode.SPEAKING -> 0.040f
            OrbMode.ERROR -> 0.015f
        }
        val pulse = 1f + when (mode) {
            OrbMode.LISTENING -> 0.020f + 0.035f * voice
            OrbMode.SPEAKING -> 0.012f * breath
            else -> 0.008f * breath
        }
        val r = radius * 0.94f * pulse

        // Внешнее кольцо «слушаю»: тонкая дуга по краю, чтобы состояние читалось без текста.
        if (mode == OrbMode.LISTENING) {
            drawArc(
                color = core.copy(alpha = 0.30f),
                startAngle = -90f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = Offset(cx - radius * 0.99f, cy - radius * 0.99f),
                size = Size(radius * 1.98f, radius * 1.98f),
                style = Stroke(width = 1.2.dp.toPx()),
            )
        }
        drawPath(organic(cx, cy, r, phase, wobble * 1.4f, seed = 1.7f), core.copy(alpha = 0.45f), style = Stroke(1.2.dp.toPx()))
        drawPath(organic(cx, cy, r * 0.88f, phase, wobble * 1.1f, seed = 3.1f), core.copy(alpha = 0.10f))
        drawPath(organic(cx, cy, r * 0.72f, phase, wobble * 0.9f, seed = 5.3f), core.copy(alpha = 0.18f))
        drawPath(
            organic(cx, cy, r * 0.56f, phase, wobble * 0.6f, seed = 7.9f),
            brush = Brush.radialGradient(
                colors = listOf(top, core, deep),
                center = Offset(cx - r * 0.30f, cy - r * 0.30f),
                radius = r * 1.5f,
            ),
        )

        if (mode == OrbMode.THINKING) {
            drawArc(
                color = ink.copy(alpha = 0.60f),
                startAngle = phase * 360f,
                sweepAngle = 46f,
                useCenter = false,
                topLeft = Offset(cx - r, cy - r),
                size = Size(r * 2f, r * 2f),
                style = Stroke(width = 1.6.dp.toPx()),
            )
        }
        drawWave(coreRadius = r * 0.56f, cx = cx, cy = cy, mode = mode, phase = phase, voice = voice, ink = ink)
    }
}

/** Волна внутри ядра: короткие скруглённые штрихи — «голос» без иконок и текста. */
private fun DrawScope.drawWave(
    coreRadius: Float,
    cx: Float,
    cy: Float,
    mode: OrbMode,
    phase: Float,
    voice: Float,
    ink: Color,
) {
    val bars = 5
    val unit = coreRadius * 0.15f
    val barWidth = unit * 0.62f
    val gap = barWidth * 0.75f
    val totalWidth = bars * barWidth + (bars - 1) * gap
    val maxHeight = coreRadius * 1.05f
    val energy = when (mode) {
        OrbMode.IDLE -> 0.42f + 0.06f * sin(phase * 2f * PI).toFloat()
        OrbMode.LISTENING -> 0.42f + 0.58f * voice
        OrbMode.THINKING -> 0.50f
        OrbMode.SPEAKING -> 0.62f
        OrbMode.ERROR -> 0f
    }
    val color = ink.copy(alpha = 0.95f)
    if (mode == OrbMode.ERROR) {
        val h = 2.dp.toPx().coerceAtLeast(1f)
        drawRoundRect(
            color, topLeft = Offset(cx - totalWidth / 2f, cy - h / 2f),
            size = Size(totalWidth, h), cornerRadius = CornerRadius(h / 2f, h / 2f),
        )
        return
    }
    for (i in 0 until bars) {
        val t = i.toFloat() / (bars - 1)
        val shape = 0.45f + 0.55f * sin(PI * t).toFloat()
        val ripple = when (mode) {
            OrbMode.LISTENING, OrbMode.SPEAKING ->
                0.72f + 0.28f * abs(sin((phase * 2f + i * 0.22f) * 2f * PI)).toFloat()
            OrbMode.THINKING -> 0.55f + 0.45f * abs(sin((phase * 3f + i * 0.15f) * 2f * PI)).toFloat()
            else -> 1f
        }
        val h = (maxHeight * energy * shape * ripple).coerceAtLeast(barWidth * 0.9f)
        val left = cx - totalWidth / 2f + i * (barWidth + gap)
        drawRoundRect(
            color,
            topLeft = Offset(left, cy - h / 2f),
            size = Size(barWidth, h),
            cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f),
        )
    }
}

/** Органическая замкнутая форма: сумма трёх волн даёт мягкий «камешек», а не круг. */
private fun organic(cx: Float, cy: Float, radius: Float, phase: Float, wobble: Float, seed: Float): Path {
    val path = Path()
    val steps = 96
    for (i in 0..steps) {
        val a = i.toFloat() / steps * 2f * PI.toFloat()
        val k = 1f + wobble * (
            0.55f * sin(3f * a + phase * 2f * PI.toFloat() + seed) +
                0.30f * sin(5f * a - phase * 2f * PI.toFloat() * 0.7f + seed * 1.7f) +
                0.15f * sin(2f * a + phase * 2f * PI.toFloat() * 0.4f + seed * 2.3f)
            )
        val x = cx + radius * k * cos(a)
        val y = cy + radius * k * sin(a)
        if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
    }
    path.close()
    return path
}
