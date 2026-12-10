package ai.nova.app.ui.components

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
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
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.material3.MaterialTheme

/** Настроение робота Nova: меняет глаза и свечение. */
enum class NovaMood { IDLE, LISTENING, THINKING, HAPPY }

/**
 * Робот Nova — узнаваемый персонаж приложения. Нарисован кодом: голова-капля, тёмный визор,
 * светящиеся глаза и мягкая аура. Не зависит от картинок и работает в любой теме.
 */
@Composable
fun NovaRobot(
    modifier: Modifier = Modifier,
    size: Dp = 72.dp,
    mood: NovaMood = NovaMood.IDLE,
) {
    val primary = MaterialTheme.colorScheme.primary
    val secondary = MaterialTheme.colorScheme.secondary
    val tertiary = MaterialTheme.colorScheme.tertiary
    val ink = MaterialTheme.colorScheme.onSurface
    val glow by rememberInfiniteTransition(label = "robot-glow").animateFloat(
        initialValue = 0.32f,
        targetValue = 0.62f,
        animationSpec = infiniteRepeatable(tween(2200), RepeatMode.Reverse),
        label = "robot-glow-alpha",
    )
    Canvas(modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val cx = w / 2f
        val headW = w * 0.66f
        val headH = h * 0.58f
        val headTop = h * 0.18f
        val headLeft = (w - headW) / 2f

        // Аура и орбита.
        drawCircle(
            Brush.radialGradient(
                listOf(primary.copy(alpha = glow * 0.45f), Color.Transparent),
                center = Offset(cx, h * 0.45f),
                radius = w * 0.55f,
            ),
            radius = w * 0.5f,
            center = Offset(cx, h * 0.46f),
        )
        drawCircle(
            color = primary.copy(alpha = 0.28f),
            radius = w * 0.43f,
            center = Offset(cx, h * 0.44f),
            style = Stroke(width = w * 0.012f),
        )

        // Тело.
        drawRoundRect(
            brush = Brush.verticalGradient(listOf(secondary.copy(alpha = 0.95f), primary.copy(alpha = 0.85f))),
            topLeft = Offset(w * 0.28f, h * 0.68f),
            size = Size(w * 0.44f, h * 0.22f),
            cornerRadius = CornerRadius(w * 0.16f, w * 0.16f),
        )
        drawCircle(tertiary.copy(alpha = 0.7f), radius = w * 0.035f, center = Offset(cx, h * 0.79f))

        // Антенна.
        drawLine(
            color = primary.copy(alpha = 0.9f),
            start = Offset(cx, headTop),
            end = Offset(cx, h * 0.05f),
            strokeWidth = w * 0.022f,
            cap = StrokeCap.Round,
        )
        drawCircle(tertiary, radius = w * 0.04f, center = Offset(cx, h * 0.05f))

        // Голова: мягкий объёмный градиент.
        drawRoundRect(
            brush = Brush.linearGradient(
                listOf(Color.White.copy(alpha = 0.92f), secondary.copy(alpha = 0.80f), primary.copy(alpha = 0.75f)),
                start = Offset(headLeft, headTop),
                end = Offset(headLeft + headW, headTop + headH),
            ),
            topLeft = Offset(headLeft, headTop),
            size = Size(headW, headH),
            cornerRadius = CornerRadius(headW * 0.34f, headW * 0.34f),
        )
        drawRoundRect(
            color = Color.White.copy(alpha = 0.35f),
            topLeft = Offset(headLeft + headW * 0.08f, headTop + headH * 0.08f),
            size = Size(headW * 0.50f, headH * 0.20f),
            cornerRadius = CornerRadius(headW * 0.12f, headW * 0.12f),
        )

        // Визор.
        val visorLeft = headLeft + headW * 0.12f
        val visorTop = headTop + headH * 0.34f
        val visorW = headW * 0.76f
        val visorH = headH * 0.48f
        drawRoundRect(
            brush = Brush.verticalGradient(listOf(ink.copy(alpha = 0.96f), ink.copy(alpha = 0.82f))),
            topLeft = Offset(visorLeft, visorTop),
            size = Size(visorW, visorH),
            cornerRadius = CornerRadius(visorH * 0.38f, visorH * 0.38f),
        )

        val eyeY = visorTop + visorH * 0.48f
        val eyeGap = visorW * 0.27f
        val eyeR = visorW * 0.065f
        val eyeColor = when (mood) {
            NovaMood.LISTENING -> tertiary
            NovaMood.THINKING -> Color(0xFF9CC8FF)
            else -> Color.White
        }
        if (mood == NovaMood.HAPPY) {
            // Довольные глаза-дуги.
            listOf(-1f, 1f).forEach { side ->
                val x = cx + side * eyeGap
                drawArc(
                    color = eyeColor,
                    startAngle = 200f,
                    sweepAngle = 140f,
                    useCenter = false,
                    topLeft = Offset(x - eyeR * 1.8f, eyeY - eyeR * 0.7f),
                    size = Size(eyeR * 3.6f, eyeR * 2.4f),
                    style = Stroke(width = eyeR * 0.8f, cap = StrokeCap.Round),
                )
            }
        } else {
            listOf(-1f, 1f).forEach { side ->
                val x = cx + side * eyeGap
                drawCircle(eyeColor, radius = eyeR, center = Offset(x, eyeY))
                drawCircle(eyeColor.copy(alpha = 0.25f), radius = eyeR * 2.1f, center = Offset(x, eyeY))
            }
        }

        // Румянец.
        drawCircle(tertiary.copy(alpha = 0.25f), radius = w * 0.035f, center = Offset(headLeft + headW * 0.12f, headTop + headH * 0.76f))
        drawCircle(tertiary.copy(alpha = 0.25f), radius = w * 0.035f, center = Offset(headLeft + headW * 0.88f, headTop + headH * 0.76f))
    }
}
