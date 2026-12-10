package ai.nova.ui.shared

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Характер фонового рисунка. Каждая тема получает свой мотив по названию: алый космос,
 * облака, ночное небо, северное сияние, солнце или строгую чёрно-белую графику.
 *
 * Рисунок статичный: он не анимируется и перерисовывается только при смене размера или темы —
 * поэтому фоны не нагружают процессор, память и батарею.
 */
enum class OrganicMotif { ORGANIC, CRIMSON, DREAMY, MIDNIGHT, CLOUD, AURORA, ORANGE, MONO }

@Composable
fun OrganicBackground(
    modifier: Modifier = Modifier,
    /** Насколько формы заметны: на рабочих экранах тише, на главной — выразительнее. */
    intensity: Float = 1f,
    /** Сдвиг композиции: у разных экранов фон не выглядит копией. */
    variant: Int = 0,
    /** Рисунок под характер выбранной темы. */
    motif: OrganicMotif = OrganicMotif.ORGANIC,
) {
    val scheme = MaterialTheme.colorScheme
    val dark = scheme.background.luminance() < 0.35f
    val palette = remember(scheme.primary, scheme.background, dark, intensity, motif) {
        organicPalette(scheme.primary, scheme.background, dark, intensity)
    }
    Canvas(modifier.fillMaxSize()) { drawMotif(palette, dark, variant, motif) }
}

/**
 * Цвет панелей поверх фона (нижняя панель, навигация, карточки): тёплый молочный в тон волнам вместо чистого
 * белого — экран не распадается на «белое снизу, цветное сверху». Для списков берите [alpha] = 1f:
 * прозрачные карточки на каждой строке замедляют прокрутку.
 */
@Composable
fun organicPanel(alpha: Float = 0.92f): Color {
    val scheme = MaterialTheme.colorScheme
    val dark = scheme.background.luminance() < 0.35f
    val palette = remember(scheme.primary, scheme.background, dark) {
        organicPalette(scheme.primary, scheme.background, dark, 1f)
    }
    val tone = if (dark) palette.base else lerp(palette.base, palette.mist, 0.45f)
    return tone.copy(alpha = if (dark) max(alpha, 0.94f) else alpha)
}

/** Оттенки фоновых форм: базовые тона, подкрашенные выбранным цветом. */
data class OrganicPalette(
    val base: Color,
    val mint: Color,
    val sage: Color,
    val deepSage: Color,
    val mist: Color,
    val line: Color,
)

private fun organicPalette(primary: Color, background: Color, dark: Boolean, intensity: Float): OrganicPalette {
    val base = if (dark) background else lerp(Color(0xFFF7F5F0), background, 0.35f)
    return if (dark) {
        OrganicPalette(
            base = base,
            mint = lerp(base, primary, 0.16f * intensity),
            sage = lerp(base, primary, 0.22f * intensity),
            deepSage = lerp(base, primary, 0.28f * intensity),
            mist = lerp(base, primary, 0.12f * intensity),
            line = lerp(base, primary, 0.34f * intensity),
        )
    } else {
        OrganicPalette(
            base = base,
            mint = lerp(Color(0xFFDDEBE3), primary, 0.10f * intensity),
            sage = lerp(Color(0xFFC9DDD3), primary, 0.12f * intensity),
            deepSage = lerp(Color(0xFFB8D3C8), primary, 0.14f * intensity),
            mist = lerp(Color(0xFFE8EDE5), primary, 0.08f * intensity),
            line = lerp(Color(0xFFC9DDD3), primary, 0.26f * intensity),
        )
    }
}

private fun DrawScope.drawMotif(p: OrganicPalette, dark: Boolean, variant: Int, motif: OrganicMotif) {
    drawRect(p.base)
    val flip = variant % 2 == 1
    when (motif) {
        OrganicMotif.ORGANIC -> drawOrganic(p, dark, flip)
        OrganicMotif.CRIMSON -> drawCrimson(p, dark, flip)
        OrganicMotif.DREAMY -> drawDreamy(p, dark, flip)
        OrganicMotif.MIDNIGHT -> drawMidnight(p, dark, flip)
        OrganicMotif.CLOUD -> drawCloud(p, dark, flip)
        OrganicMotif.AURORA -> drawAurora(p, dark, flip)
        OrganicMotif.ORANGE -> drawOrange(p, dark, flip)
        OrganicMotif.MONO -> drawMono(p, dark, flip)
    }
}

// ---------------------------------------------------------------- Органический (по умолчанию)

private fun DrawScope.drawOrganic(p: OrganicPalette, dark: Boolean, flip: Boolean) {
    val w = size.width
    val h = size.height
    val unit = min(w, h)

    softBlob(
        center = Offset(if (flip) w * 0.08f else w * 0.92f, -h * 0.04f),
        radius = unit * 0.72f,
        color = p.mint,
        alpha = if (dark) 0.55f else 0.75f,
    )
    wavePath(w, h, flip)
        .let { drawPath(it, Brush.verticalGradient(listOf(p.sage.copy(alpha = if (dark) 0.35f else 0.55f), p.mist.copy(alpha = 0f)))) }

    val cx = w * if (flip) 0.62f else 0.46f
    val cy = h * 0.42f
    softBlob(Offset(cx, cy), unit * 0.52f, p.mist, alpha = if (dark) 0.30f else 0.45f)
    softBlob(Offset(cx + unit * 0.06f, cy + unit * 0.02f), unit * 0.34f, p.sage, alpha = if (dark) 0.28f else 0.38f)

    val bottom = Path().apply {
        moveTo(0f, h)
        lineTo(w, h)
        lineTo(w, h * if (flip) 0.78f else 0.84f)
        cubicTo(w * 0.72f, h * (if (flip) 0.70f else 0.76f), w * 0.42f, h * (if (flip) 0.92f else 0.94f), 0f, h * if (flip) 0.82f else 0.88f)
        close()
    }
    drawPath(bottom, p.deepSage.copy(alpha = if (dark) 0.45f else 0.55f))

    val stroke = Stroke(width = max(1f, 1.dp.toPx()), cap = androidx.compose.ui.graphics.StrokeCap.Round)
    drawArc(
        color = p.line.copy(alpha = if (dark) 0.30f else 0.40f),
        startAngle = if (flip) 200f else 20f, sweepAngle = 130f, useCenter = false,
        topLeft = Offset(-w * 0.35f, h * 0.10f), size = Size(w * 0.95f, unit * (if (flip) 1.15f else 0.78f)), style = stroke,
    )
    drawArc(
        color = p.line.copy(alpha = if (dark) 0.22f else 0.32f),
        startAngle = if (flip) 30f else 210f, sweepAngle = 120f, useCenter = false,
        topLeft = Offset(w * 0.35f, h * 0.62f), size = Size(w * 0.9f, unit * (if (flip) 0.9f else 1.2f)), style = stroke,
    )
}

// ---------------------------------------------------------------- Crimson: алый космос

private fun DrawScope.drawCrimson(p: OrganicPalette, dark: Boolean, flip: Boolean) {
    val w = size.width
    val h = size.height
    val unit = min(w, h)
    val blush = Color(0xFFE83B5A)
    val ember = Color(0xFFFF7A59)

    // Глубокое свечение в углу — «вишнёвая туманность».
    softBlob(Offset(if (flip) w * 0.12f else w * 0.88f, h * 0.05f), unit * 0.85f, blush, alpha = if (dark) 0.34f else 0.22f)
    softBlob(Offset(w * 0.18f, h * 0.22f), unit * 0.55f, ember, alpha = if (dark) 0.16f else 0.12f)

    // Диагональные полосы-«осколки», уходящие в темноту.
    for (i in 0..3) {
        val off = unit * (0.05f + i * 0.22f)
        val band = Path().apply {
            moveTo(-w * 0.1f, h * 0.15f + off)
            lineTo(w * 1.1f, h * 0.62f + off)
            lineTo(w * 1.1f, h * 0.72f + off)
            lineTo(-w * 0.1f, h * 0.25f + off)
            close()
        }
        drawPath(band, p.line.copy(alpha = if (dark) 0.08f else 0.06f))
    }

    // Кольцо-гало вокруг «чёрной дыры».
    val cx = w * if (flip) 0.70f else 0.32f
    val cy = h * 0.40f
    val r = unit * 0.36f
    drawCircle(brush = Brush.radialGradient(listOf(Color.Transparent, blush.copy(alpha = if (dark) 0.20f else 0.12f)), center = Offset(cx, cy), radius = r * 1.7f), radius = r * 1.7f, center = Offset(cx, cy))
    drawCircle(color = p.line.copy(alpha = if (dark) 0.45f else 0.30f), radius = r, center = Offset(cx, cy), style = Stroke(1.4.dp.toPx()))
    drawCircle(color = blush.copy(alpha = if (dark) 0.10f else 0.07f), radius = r * 0.62f, center = Offset(cx, cy))

    // Нижняя алая дымка.
    val bottom = Path().apply {
        moveTo(0f, h); lineTo(w, h); lineTo(w, h * 0.86f)
        cubicTo(w * 0.7f, h * 0.78f, w * 0.35f, h * 0.96f, 0f, h * 0.88f)
        close()
    }
    drawPath(bottom, blush.copy(alpha = if (dark) 0.16f else 0.10f))
}

// ---------------------------------------------------------------- Dreamy: облака и лаванда

private fun DrawScope.drawDreamy(p: OrganicPalette, dark: Boolean, flip: Boolean) {
    val w = size.width
    val h = size.height
    val unit = min(w, h)
    val peach = Color(0xFFE08B75)
    val lavender = Color(0xFFC6B9FF)

    softBlob(Offset(w * 0.78f, -h * 0.02f), unit * 0.78f, peach, alpha = if (dark) 0.26f else 0.42f)
    softBlob(Offset(w * 0.12f, h * 0.18f), unit * 0.62f, lavender, alpha = if (dark) 0.22f else 0.34f)
    softBlob(Offset(w * 0.55f, h * 0.55f), unit * 0.70f, p.mist, alpha = if (dark) 0.20f else 0.40f)

    // Круглые «облака» из нескольких пятен.
    val cloudY = h * if (flip) 0.24f else 0.72f
    for (i in 0..4) {
        val x = w * (0.08f + i * 0.21f)
        softBlob(Offset(x, cloudY + sin(i * 1.7f) * unit * 0.04f), unit * (0.20f + 0.03f * (i % 2)), p.sage, alpha = if (dark) 0.18f else 0.30f)
    }

    // Редкие искры-звёздочки.
    repeat(14) { i ->
        val x = w * ((i * 0.137f + 0.08f) % 1f)
        val y = h * ((i * 0.211f + 0.10f) % 0.85f)
        drawCircle(lavender.copy(alpha = if (dark) 0.35f else 0.30f), radius = 1.2.dp.toPx(), center = Offset(x, y))
    }

    val bottom = Path().apply {
        moveTo(0f, h); lineTo(w, h); lineTo(w, h * if (flip) 0.82f else 0.88f)
        cubicTo(w * 0.68f, h * 0.74f, w * 0.30f, h * 0.94f, 0f, h * 0.84f)
        close()
    }
    drawPath(bottom, p.deepSage.copy(alpha = if (dark) 0.22f else 0.34f))
}

// ---------------------------------------------------------------- Midnight: ночное небо

private fun DrawScope.drawMidnight(p: OrganicPalette, dark: Boolean, flip: Boolean) {
    val w = size.width
    val h = size.height
    val unit = min(w, h)
    val cyan = Color(0xFF54DFFF)

    // Луна: мягкое свечение и тонкий серп.
    val mx = w * if (flip) 0.20f else 0.80f
    val my = h * 0.16f
    val mr = unit * 0.16f
    softBlob(Offset(mx, my), mr * 2.4f, cyan, alpha = if (dark) 0.20f else 0.14f)
    drawCircle(color = p.mist.copy(alpha = if (dark) 0.55f else 0.40f), radius = mr, center = Offset(mx, my))
    drawCircle(color = p.base.copy(alpha = if (dark) 0.85f else 0.75f), radius = mr * 0.72f, center = Offset(mx - mr * 0.34f, my - mr * 0.18f))

    // Звёздное поле: детерминированные точки, без случайных чисел в кадре.
    repeat(70) { i ->
        val x = w * ((i * 0.173f + 0.03f) % 1f)
        val y = h * ((i * 0.271f + 0.05f) % 0.88f)
        val twinkle = 0.25f + 0.45f * abs(sin(i * 2.3f)).toFloat()
        drawCircle(p.textAlpha(dark).copy(alpha = twinkle), radius = (0.6f + (i % 3) * 0.5f) * density, center = Offset(x, y))
    }

    // Горизонт: тонкая дуга и холодная дымка снизу.
    drawArc(
        color = cyan.copy(alpha = if (dark) 0.28f else 0.20f),
        startAngle = 195f, sweepAngle = 150f, useCenter = false,
        topLeft = Offset(-w * 0.35f, h * 0.58f), size = Size(w * 1.7f, unit * 0.95f), style = Stroke(1.1.dp.toPx()),
    )
    val bottom = Path().apply {
        moveTo(0f, h); lineTo(w, h); lineTo(w, h * 0.88f)
        cubicTo(w * 0.72f, h * 0.80f, w * 0.30f, h * 0.96f, 0f, h * 0.90f)
        close()
    }
    drawPath(bottom, p.deepSage.copy(alpha = if (dark) 0.35f else 0.22f))
}

// ---------------------------------------------------------------- Cloud: воздушные облака

private fun DrawScope.drawCloud(p: OrganicPalette, dark: Boolean, flip: Boolean) {
    val w = size.width
    val h = size.height
    val unit = min(w, h)
    val sky = Color(0xFF8CA7FF)
    val mint = Color(0xFF72CFC5)

    softBlob(Offset(w * 0.86f, h * 0.06f), unit * 0.80f, sky, alpha = if (dark) 0.18f else 0.26f)
    softBlob(Offset(w * 0.12f, h * 0.30f), unit * 0.66f, mint, alpha = if (dark) 0.16f else 0.24f)

    // Три слоя облаков: крупные мягкие пятна с рваным нижним краем.
    val rows = if (flip) listOf(0.30f, 0.55f) else listOf(0.62f, 0.82f)
    rows.forEachIndexed { r, yFrac ->
        val y = h * yFrac
        for (i in 0..5) {
            val x = w * (0.04f + i * 0.19f) + (if (r % 2 == 0) unit * 0.03f else 0f)
            softBlob(Offset(x, y + sin(i * 1.9f + r) * unit * 0.03f), unit * (0.24f + 0.03f * ((i + r) % 3)), p.mist, alpha = if (dark) 0.16f else 0.34f)
        }
    }

    // Лёгкий горизонт.
    val bottom = Path().apply {
        moveTo(0f, h); lineTo(w, h); lineTo(w, h * if (flip) 0.86f else 0.90f)
        cubicTo(w * 0.70f, h * 0.82f, w * 0.30f, h * 0.96f, 0f, h * 0.90f)
        close()
    }
    drawPath(bottom, p.deepSage.copy(alpha = if (dark) 0.18f else 0.26f))
}

// ---------------------------------------------------------------- Aurora: северное сияние

private fun DrawScope.drawAurora(p: OrganicPalette, dark: Boolean, flip: Boolean) {
    val w = size.width
    val h = size.height
    val unit = min(w, h)
    val gold = Color(0xFFF2C14E)
    val emerald = Color(0xFF42D6B0)
    val turquoise = Color(0xFF42BFCB)

    // Три ленты сияния — вертикальные волны с растворяющимся низом.
    val bands = listOf(
        Triple(0.18f, emerald, 0.30f),
        Triple(0.46f, turquoise, 0.24f),
        Triple(0.74f, gold, 0.16f),
    )
    bands.forEachIndexed { i, (x0, color, alpha) ->
        val baseX = w * x0
        val sway = unit * (0.05f + i * 0.02f)
        val band = Path().apply {
            moveTo(baseX - unit * 0.16f, -h * 0.02f)
            cubicTo(baseX + sway, h * 0.20f, baseX - sway, h * 0.48f, baseX + sway * 0.4f, h * 0.82f)
            lineTo(baseX + unit * 0.16f, h * 0.82f)
            cubicTo(baseX - sway, h * 0.48f, baseX + sway, h * 0.20f, baseX + unit * 0.16f, -h * 0.02f)
            close()
        }
        drawPath(band, Brush.verticalGradient(listOf(color.copy(alpha = if (dark) alpha else alpha * 0.7f), color.copy(alpha = 0f)), startY = 0f, endY = h * 0.86f))
    }

    // Звёзды над лентами.
    repeat(26) { i ->
        val x = w * ((i * 0.197f + 0.05f) % 1f)
        val y = h * ((i * 0.333f + 0.04f) % 0.7f)
        drawCircle(Color.White.copy(alpha = if (dark) 0.35f else 0.20f), radius = 0.9f * density, center = Offset(x, y))
    }

    // Золотая дымка у нижнего края.
    softBlob(Offset(w * 0.20f, h * 0.92f), unit * 0.55f, gold, alpha = if (dark) 0.12f else 0.08f)
    softBlob(Offset(w * 0.80f, h * 0.98f), unit * 0.60f, emerald, alpha = if (dark) 0.16f else 0.10f)
}

// ---------------------------------------------------------------- Orange: солнце и тепло

private fun DrawScope.drawOrange(p: OrganicPalette, dark: Boolean, flip: Boolean) {
    val w = size.width
    val h = size.height
    val unit = min(w, h)
    val amber = Color(0xFFFFC15E)
    val sun = Color(0xFFF08A24)

    val cx = w * if (flip) 0.24f else 0.78f
    val cy = h * 0.18f
    val sr = unit * 0.17f
    softBlob(Offset(cx, cy), sr * 3.0f, amber, alpha = if (dark) 0.26f else 0.34f)

    // Лучи: короткие тёплые линии расходятся от солнца.
    repeat(12) { i ->
        val a = i * (Math.PI.toFloat() * 2f / 12f) + 0.2f
        val inner = sr * 1.25f
        val outer = sr * (1.9f + (i % 3) * 0.18f)
        drawLine(
            color = amber.copy(alpha = if (dark) 0.18f else 0.24f),
            start = Offset(cx + cos(a) * inner, cy + sin(a) * inner),
            end = Offset(cx + cos(a) * outer, cy + sin(a) * outer),
            strokeWidth = 1.4.dp.toPx(),
        )
    }
    drawCircle(brush = Brush.radialGradient(listOf(amber, sun), center = Offset(cx - sr * 0.2f, cy - sr * 0.2f), radius = sr * 1.2f), radius = sr, center = Offset(cx, cy))

    // Тёплые волны-холмы внизу.
    val bottom = Path().apply {
        moveTo(0f, h); lineTo(w, h); lineTo(w, h * if (flip) 0.80f else 0.86f)
        cubicTo(w * 0.66f, h * 0.74f, w * 0.32f, h * 0.94f, 0f, h * 0.86f)
        close()
    }
    drawPath(bottom, sun.copy(alpha = if (dark) 0.14f else 0.10f))
    val hill2 = Path().apply {
        moveTo(0f, h); lineTo(w, h); lineTo(w, h * if (flip) 0.92f else 0.95f)
        cubicTo(w * 0.50f, h * 0.88f, w * 0.30f, h * 0.98f, 0f, h * 0.95f)
        close()
    }
    drawPath(hill2, amber.copy(alpha = if (dark) 0.08f else 0.12f))
}

// ---------------------------------------------------------------- Mono: чёрно-белая графика

private fun DrawScope.drawMono(p: OrganicPalette, dark: Boolean, flip: Boolean) {
    val w = size.width
    val h = size.height
    val unit = min(w, h)
    val ink = if (dark) Color.White else Color.Black

    // Тонкая сетка — «инженерная» графика.
    val step = unit * 0.14f
    var x = (w % step) / 2f
    while (x < w) {
        drawLine(ink.copy(alpha = if (dark) 0.05f else 0.05f), Offset(x, 0f), Offset(x, h), 1f)
        x += step
    }
    var y = (h % step) / 2f
    while (y < h) {
        drawLine(ink.copy(alpha = if (dark) 0.05f else 0.05f), Offset(0f, y), Offset(w, y), 1f)
        y += step
    }

    // Концентрические окружности и одна большая дуга.
    val cx = w * if (flip) 0.30f else 0.70f
    val cy = h * 0.38f
    for (i in 1..4) {
        drawCircle(
            color = ink.copy(alpha = if (dark) 0.14f - i * 0.02f else 0.10f - i * 0.015f),
            radius = unit * (0.10f + i * 0.09f), center = Offset(cx, cy),
            style = Stroke(1f),
        )
    }
    val arcStroke = Stroke(width = 1.6.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round)
    drawArc(
        color = ink.copy(alpha = if (dark) 0.30f else 0.22f),
        startAngle = if (flip) 110f else 290f, sweepAngle = 150f, useCenter = false,
        topLeft = Offset(-w * 0.30f, h * 0.48f), size = Size(w * 1.5f, unit * 1.1f), style = arcStroke,
    )

    // Чёрно-белые прямоугольные акценты.
    drawRoundRect(
        color = ink.copy(alpha = if (dark) 0.04f else 0.05f),
        topLeft = Offset(w * if (flip) 0.62f else 0.06f, h * 0.70f),
        size = Size(w * 0.28f, h * 0.10f),
        cornerRadius = CornerRadius(unit * 0.02f),
    )
    drawCircle(color = ink.copy(alpha = if (dark) 0.30f else 0.20f), radius = unit * 0.012f, center = Offset(w * 0.16f, h * 0.20f))
    drawCircle(color = ink.copy(alpha = if (dark) 0.20f else 0.14f), radius = unit * 0.008f, center = Offset(w * 0.86f, h * 0.62f))
}

// ---------------------------------------------------------------- helpers

private fun OrganicPalette.textAlpha(dark: Boolean): Color =
    if (dark) Color(0xFFF4F5FF) else Color(0xFF2A2A2A)

/** Мягкое пятно: радиальный переход в прозрачность — границы не читаются как наклейка. */
private fun DrawScope.softBlob(center: Offset, radius: Float, color: Color, alpha: Float) {
    if (radius <= 0f) return
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(color.copy(alpha = alpha), color.copy(alpha = alpha * 0.55f), color.copy(alpha = 0f)),
            center = center,
            radius = radius,
        ),
        radius = radius,
        center = center,
    )
}

/** Пологая волна у левого края: плавная кривая от верха к низу. */
private fun wavePath(w: Float, h: Float, flip: Boolean): Path = Path().apply {
    val x = if (flip) w else 0f
    val dir = if (flip) -1f else 1f
    moveTo(x, 0f)
    lineTo(x, h * 0.62f)
    cubicTo(
        x + dir * w * 0.30f, h * 0.48f,
        x + dir * w * 0.34f, h * 0.20f,
        x + dir * w * 0.16f, 0f,
    )
    lineTo(x, 0f)
    close()
}
