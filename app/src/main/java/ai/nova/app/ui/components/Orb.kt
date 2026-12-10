package ai.nova.app.ui.components

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import ai.nova.app.settings.NovaThemeStyle
import ai.nova.app.ui.theme.LocalNovaDecor
import ai.nova.app.ui.theme.LocalOrbColor

/** Состояние сферы общее с компьютером и часами. */
typealias OrbMode = ai.nova.ui.shared.OrbMode

/**
 * Фирменная сфера Нова — тот же знак, что на часах: мягкая асимметричная форма из полупрозрачных
 * слоёв, тонкий контур и волна внутри. Цвет — свой у каждого состояния (покой — выбранное оформление,
 * слушаю голубой, думаю фиолетовый, говорю янтарный, ошибка красная), поэтому состояние читается без слов.
 * Рисование живёт в общем модуле, здесь только выбор цвета оформления.
 */
@Composable
fun AssistantOrb(mode: OrbMode, level: Float, modifier: Modifier = Modifier, size: Dp = 200.dp) {
    // В покое сфера окрашена в выбранное оформление: она часть темы, а не отдельный знак.
    val idle = ai.nova.core.util.OrbPalette.idleFor(
        (LocalOrbColor.current ?: MaterialTheme.colorScheme.primary).toArgb().toLong() and 0xFFFFFFFFL,
    )
    val tone = if (mode == OrbMode.IDLE) idle else ai.nova.core.util.OrbPalette.of(mode.name)
    // В монохромной теме ядро сферы белое: светлые штрихи на нём теряются, поэтому эквалайзер чёрный.
    val inkOverride = if (mode == OrbMode.IDLE && LocalNovaDecor.current.style == NovaThemeStyle.MONO) Color.Black else null
    ai.nova.ui.shared.NovaOrb(mode = mode, level = level, tone = tone, modifier = modifier, size = size, inkOverride = inkOverride)
}
