package ai.nova.desktop.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Dp
import ai.nova.core.util.OrbPalette

/** Состояние сферы общее с телефоном и часами. */
typealias OrbMode = ai.nova.ui.shared.OrbMode

/**
 * Сфера Нова — тот же знак, что на часах и телефоне: мягкая асимметричная форма из полупрозрачных
 * слоёв, тонкий контур и волна внутри. Цвет — свой у каждого состояния (покой — цвет оформления,
 * слушаю голубой, думаю фиолетовый, говорю янтарный, ошибка красная), поэтому состояние читается без слов.
 *
 * [active] оставлен для совместимости: это прослушивание. Точное состояние задаёт [mode].
 */
@Composable
fun Orb(size: Dp, active: Boolean = false, level: Float = 0f, mode: OrbMode? = null, modifier: Modifier = Modifier) {
    val state = mode ?: if (active) OrbMode.LISTENING else OrbMode.IDLE
    // В покое сфера повторяет цвет оформления компьютера; на часах покой остаётся мятным.
    val theme = LocalPalette.current.accent
    val tone = if (state == OrbMode.IDLE) {
        OrbPalette.idleFor(theme.toArgb().toLong() and 0xFFFFFFFFL)
    } else {
        OrbPalette.of(state.name)
    }
    ai.nova.ui.shared.NovaOrb(
        mode = state, level = level, tone = tone, modifier = modifier, size = size,
        // Белый акцент = монохром: на светлом ядре штрихи должны быть чёрными.
        inkOverride = if (state == OrbMode.IDLE && theme.luminance() > 0.7f) Color.Black else null,
    )
}
