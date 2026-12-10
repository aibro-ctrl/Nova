package ai.nova.ui.shared

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.unit.dp

/** Разделы меню, для которых нарисованы собственные значки Нова. */
enum class NovaMenuIcon { HOME, RECORDS, HEALTH, PLANS, EXPENSES, SETTINGS }

/**
 * Значки нижнего меню Нова — нарисованы вручную, а не взяты из стандартного набора Material.
 *
 * У каждого раздела свой образ: волна Нова, страницы записей, сердце с пульсом, календарь
 * с галочкой, кошелёк с графиком и ползунки настроек. При переходе на раздел значок
 * пружинно увеличивается, а его детали «оживают»: страницы разъезжаются, галочка появляется,
 * столбики растут, ползунки сдвигаются. Анимация короткая и не крутится в фоне.
 */
@Composable
fun NovaMenuIcon(
    icon: NovaMenuIcon,
    selected: Boolean,
    tint: Color,
    modifier: Modifier = Modifier,
) {
    val reveal by animateFloatAsState(
        targetValue = if (selected) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.55f, stiffness = 520f),
        label = "menu-icon-reveal",
    )
    Canvas(modifier.size(24.dp)) {
        val u = size.minDimension
        scale(1f + 0.08f * reveal, pivot = center) {
            val pen = Stroke(width = u * 0.072f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            when (icon) {
                NovaMenuIcon.HOME -> drawHomeWave(tint, u, reveal, pen)
                NovaMenuIcon.RECORDS -> drawRecords(tint, u, reveal, pen)
                NovaMenuIcon.HEALTH -> drawHealth(tint, u, reveal, pen)
                NovaMenuIcon.PLANS -> drawPlans(tint, u, reveal, pen)
                NovaMenuIcon.EXPENSES -> drawExpenses(tint, u, reveal, pen)
                NovaMenuIcon.SETTINGS -> drawSettings(tint, u, reveal, pen)
            }
        }
    }
}

private fun DrawScope.drawHomeWave(tint: Color, u: Float, reveal: Float, pen: Stroke) {
    drawCircle(tint, radius = u * 0.39f, center = center, style = pen)
    val bars = 5
    val barWidth = u * 0.056f
    val gap = u * 0.045f
    val total = bars * barWidth + (bars - 1) * gap
    val bases = floatArrayOf(0.16f, 0.30f, 0.42f, 0.30f, 0.16f)
    for (i in 0 until bars) {
        val grow = 0.35f + 0.65f * reveal
        val h = u * bases[i] * grow
        val left = center.x - total / 2f + i * (barWidth + gap)
        drawRoundRect(
            color = tint,
            topLeft = Offset(left, center.y - h / 2f),
            size = Size(barWidth, h),
            cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f),
        )
    }
}

private fun DrawScope.drawRecords(tint: Color, u: Float, reveal: Float, pen: Stroke) {
    val backLeft = Offset(u * 0.16f, u * (0.17f - 0.05f * reveal))
    val frontLeft = Offset(u * (0.27f + 0.02f * reveal), u * (0.23f + 0.03f * reveal))
    val size = Size(u * 0.48f, u * 0.58f)
    val corner = CornerRadius(u * 0.075f)
    drawRoundRect(tint.copy(alpha = 0.45f + 0.25f * reveal), backLeft, size, corner, style = pen)
    drawRoundRect(tint, frontLeft, size, corner, style = pen)
    val x1 = frontLeft.x + u * 0.12f
    val x2 = frontLeft.x + u * 0.36f
    val y = frontLeft.y + u * 0.20f
    for (i in 0..2) {
        drawLine(tint, Offset(x1, y + i * u * 0.10f), Offset(x2 - i * u * 0.04f, y + i * u * 0.10f), pen.width, StrokeCap.Round)
    }
}

private fun DrawScope.drawHealth(tint: Color, u: Float, reveal: Float, pen: Stroke) {
    val heart = Path().apply {
        moveTo(center.x, u * 0.82f)
        cubicTo(u * 0.09f, u * 0.56f, u * 0.11f, u * 0.22f, u * 0.31f, u * 0.22f)
        cubicTo(u * 0.43f, u * 0.22f, u * 0.50f, u * 0.32f, u * 0.50f, u * 0.38f)
        cubicTo(u * 0.50f, u * 0.32f, u * 0.57f, u * 0.22f, u * 0.69f, u * 0.22f)
        cubicTo(u * 0.89f, u * 0.22f, u * 0.91f, u * 0.56f, u * 0.50f, u * 0.82f)
        close()
    }
    drawPath(heart, tint, style = pen)
    if (reveal > 0.03f) {
        val pulse = Path().apply {
            moveTo(u * 0.20f, u * 0.49f)
            lineTo(u * 0.35f, u * 0.49f)
            lineTo(u * 0.43f, u * 0.35f)
            lineTo(u * 0.51f, u * 0.60f)
            lineTo(u * 0.59f, u * 0.43f)
            lineTo(u * 0.66f, u * 0.49f)
            lineTo(u * 0.80f, u * 0.49f)
        }
        drawPath(pulse, tint.copy(alpha = reveal), style = Stroke(width = pen.width * 0.78f, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

private fun DrawScope.drawPlans(tint: Color, u: Float, reveal: Float, pen: Stroke) {
    val left = u * 0.15f
    val top = u * 0.22f
    val w = u * 0.70f
    val h = u * 0.60f
    drawRoundRect(tint, Offset(left, top), Size(w, h), CornerRadius(u * 0.08f), style = pen)
    drawLine(tint, Offset(left, top + u * 0.15f), Offset(left + w, top + u * 0.15f), pen.width, StrokeCap.Round)
    drawLine(tint, Offset(u * 0.32f, u * 0.13f), Offset(u * 0.32f, u * 0.28f), pen.width, StrokeCap.Round)
    drawLine(tint, Offset(u * 0.68f, u * 0.13f), Offset(u * 0.68f, u * 0.28f), pen.width, StrokeCap.Round)
    drawCircle(tint.copy(alpha = 0.55f), radius = u * 0.026f, center = Offset(u * 0.32f, u * 0.51f))
    drawCircle(tint.copy(alpha = 0.55f), radius = u * 0.026f, center = Offset(u * 0.50f, u * 0.51f))
    drawCircle(tint.copy(alpha = 0.55f), radius = u * 0.026f, center = Offset(u * 0.68f, u * 0.51f))
    if (reveal > 0.03f) {
        val check = Path().apply {
            moveTo(u * 0.37f, u * 0.64f)
            lineTo(u * 0.47f, u * 0.73f)
            lineTo(u * 0.66f, u * 0.48f)
        }
        drawPath(check, tint.copy(alpha = reveal), style = Stroke(width = pen.width * 1.05f, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

private fun DrawScope.drawExpenses(tint: Color, u: Float, reveal: Float, pen: Stroke) {
    val left = u * 0.13f
    val top = u * 0.33f
    val w = u * 0.74f
    val h = u * 0.46f
    drawRoundRect(tint, Offset(left, top), Size(w, h), CornerRadius(u * 0.09f), style = pen)
    drawLine(tint, Offset(left, top + u * 0.14f), Offset(left + w * 0.62f, top + u * 0.14f), pen.width, StrokeCap.Round)
    drawCircle(tint, radius = u * 0.035f, center = Offset(left + w * 0.78f, top + u * 0.25f))
    val baseY = top + h - u * 0.10f
    val barW = u * 0.075f
    val heights = floatArrayOf(0.10f, 0.18f, 0.14f)
    for (i in 0 until 3) {
        val hh = u * heights[i] * (0.25f + 0.75f * reveal)
        val x = left + u * 0.14f + i * (barW + u * 0.07f)
        drawRoundRect(
            color = tint,
            topLeft = Offset(x, baseY - hh),
            size = Size(barW, hh),
            cornerRadius = CornerRadius(barW / 2f, barW / 2f),
        )
    }
}

private fun DrawScope.drawSettings(tint: Color, u: Float, reveal: Float, pen: Stroke) {
    val xs = floatArrayOf(0.34f, 0.62f, 0.44f)
    val shifts = floatArrayOf(0.12f, -0.10f, 0.15f)
    for (i in 0..2) {
        val y = u * (0.28f + i * 0.22f)
        drawLine(tint.copy(alpha = 0.70f), Offset(u * 0.16f, y), Offset(u * 0.84f, y), pen.width * 0.85f, StrokeCap.Round)
        val x = u * (xs[i] + shifts[i] * reveal)
        drawCircle(tint, radius = u * 0.075f, center = Offset(x, y))
    }
}
