package ai.nova.wear

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import ai.nova.core.util.OrbPalette

/** Состояние сферы общее с телефоном и компьютером. */
typealias OrbMode = ai.nova.ui.shared.OrbMode

/**
 * Фирменная сфера Нова — тот же знак, что на телефоне, только крупнее: на часах она и есть весь экран.
 *
 * Мягкая асимметричная форма из полупрозрачных слоёв, тонкий контур и волна внутри. Состояние
 * видно без слов: покой — мятная и тихая, слушаю — голубая и дышит с голосом, думаю — фиолетовая,
 * по контуру бежит дуга, говорю — янтарная, волна двигается, ошибка — краснеет.
 */
@Composable
fun NovaOrb(mode: OrbMode, level: Float = 0f, modifier: Modifier = Modifier, size: Dp = 168.dp) {
    ai.nova.ui.shared.NovaOrb(
        mode = mode,
        level = level,
        tone = OrbPalette.of(mode.name),
        modifier = modifier,
        size = size,
        compactBars = false,
    )
}
