package ai.nova.desktop.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.Font
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Дизайн-система Нова на компьютере — та же, что на телефоне (Quiet Utility):
 * тёплая бумага, чернила, один акцент, тонкие линии вместо теней и градиентов.
 */

/** Отступы: один шаг сетки для всех экранов. */
object NovaSpace {
    val xs: Dp = 4.dp
    val s: Dp = 8.dp
    val m: Dp = 12.dp
    val l: Dp = 16.dp
    val xl: Dp = 24.dp
    val xxl: Dp = 32.dp

    /** Отступ содержимого экрана по горизонтали. */
    val screen: Dp = 28.dp
}

object NovaRadius {
    /** Крупные скругления значков и мелких элементов управления. */
    val small: Dp = 10.dp

    /** Поля ввода и кнопки. */
    val field: Dp = 14.dp
    val button: Dp = 14.dp

    /** Карточки и группы строк. */
    val card: Dp = 16.dp

    /** Пузыри сообщений. */
    val bubble: Dp = 18.dp

    /** Панели и диалоги. */
    val sheet: Dp = 24.dp
}

object NovaSize {
    /** Высота основной кнопки — как на телефоне. */
    val button: Dp = 50.dp

    /** Минимальная высота строки списка. */
    val row: Dp = 56.dp
}

/** Manrope: те же свободные веса, что на телефоне (лицензия — resources/fonts/manrope-OFL.txt). */
val Manrope = FontFamily(
    Font("fonts/manrope_regular.ttf", FontWeight.Normal),
    Font("fonts/manrope_medium.ttf", FontWeight.Medium),
    Font("fonts/manrope_semibold.ttf", FontWeight.SemiBold),
    Font("fonts/manrope_bold.ttf", FontWeight.Bold),
)

/** Палитра Нова: тёплая бумага, чернила и один акцент. */
@Immutable
data class NovaPalette(
    val dark: Boolean,
    val background: Color,
    val sidebar: Color,
    val surface: Color,
    val surfaceHigh: Color,
    val surfaceHover: Color,
    val outline: Color,
    val text: Color,
    val muted: Color,
    val faint: Color,
    val accent: Color,
    val accent2: Color,
    val onAccent: Color,
    val onUserBubble: Color,
    val userBubble: Color,
    val success: Color,
    val warning: Color,
    val danger: Color,
) {
    /** Акцент мягким градиентом — только для сферы Нова и мелких меток, не для кнопок. */
    val gradient: Brush get() = Brush.linearGradient(listOf(accent, accent2))
}

private val TealLight = Color(0xFF238F83)
private val TealDark = Color(0xFF5CC6BC)

val DarkPalette = NovaPalette(
    dark = true,
    // Тёмная тема тоже тёплая: не графит, а обожжённая бумага.
    background = Color(0xFF14130F),
    sidebar = Color(0xFF12110E),
    surface = Color(0xFF1A1813),
    surfaceHigh = Color(0xFF1E1C16),
    surfaceHover = Color(0xFF25231C),
    outline = Color(0xFF2B2921),
    text = Color(0xFFEAE7E0),
    muted = Color(0xFFA19D93),
    faint = Color(0xFF6B675E),
    accent = TealDark,
    accent2 = Color(0xFF2DD4BF),
    onAccent = Color(0xFF00312C),
    onUserBubble = Color(0xFF00312C),
    userBubble = TealDark,
    success = Color(0xFF7FCFA4),
    warning = Color(0xFFE8B778),
    danger = Color(0xFFE0A096),
)

val LightPalette = NovaPalette(
    dark = false,
    background = Color(0xFFF7F5F0),
    sidebar = Color(0xFFF1EFE8),
    surface = Color(0xFFFCFBF7),
    surfaceHigh = Color(0xFFEFEDE6),
    surfaceHover = Color(0xFFE9E6DD),
    outline = Color(0xFFE6E3DB),
    text = Color(0xFF24211C),
    muted = Color(0xFF6F6B64),
    faint = Color(0xFF9A958C),
    accent = TealLight,
    accent2 = Color(0xFF6FC8BE),
    onAccent = Color.White,
    onUserBubble = Color.White,
    userBubble = TealLight,
    success = Color(0xFF2C7A5B),
    warning = Color(0xFFB4690E),
    danger = Color(0xFFB4544A),
)

/** Семь характеров Нова — ровно те же темы и порядок, что в «Оформлении» на телефоне. */
enum class Accent(
    val id: String,
    val title: String,
    val subtitle: String,
    val light: Long,
    val dark: Long,
    val glow: Long,
    val bgLight: Long,
    val bgDark: Long,
    val surfaceLight: Long,
    val surfaceDark: Long,
    val textLight: Long,
    val textDark: Long,
    val mutedLight: Long,
    val mutedDark: Long,
) {
    COSMIC(
        "cosmic", "Crimson Nova", "Алый космос, вишнёвое свечение, стекло",
        0xFFC21F3E, 0xFFE83B5A, 0xFFFF7A59, 0xFFFFF5F5, 0xFF1C0A10,
        0xFFFFFFFF, 0xFF2A1018, 0xFF2A0B14, 0xFFFFF4F5, 0xFF7A4A55, 0xFFD9A6B2,
    ),
    DREAMY(
        "dreamy", "Dreamy Nova", "Тёплый персик, лаванда и облака",
        0xFFE08B75, 0xFFF0A98F, 0xFFC6B9FF, 0xFFFFF9F3, 0xFF2A1E1D,
        0xFFFFFFFF, 0xFF3A2A26, 0xFF3A2521, 0xFFFFF4EE, 0xFF7A5A52, 0xFFE0C4BA,
    ),
    MIDNIGHT(
        "midnight", "Midnight AI", "Тёмная аналитика, циан и изумруд",
        0xFF0F8F74, 0xFF56E0B0, 0xFF54DFFF, 0xFFF2F5FF, 0xFF090B18,
        0xFFFFFFFF, 0xFF151A2D, 0xFF151A2D, 0xFFF4F5FF, 0xFF5D6584, 0xFFA3A9C8,
    ),
    CLOUD(
        "cloud", "Cloud Nova", "Воздушный минимализм, мята и тёплый акцент",
        0xFF4F8DFF, 0xFF8CA7FF, 0xFF72CFC5, 0xFFF4F7FC, 0xFF0E1424,
        0xFFFFFFFF, 0xFF151D31, 0xFF202944, 0xFFF4F7FF, 0xFF6A7690, 0xFFA9B4CE,
    ),
    AURORA(
        "aurora", "Aurora", "Северное сияние: изумруд, бирюза и золото",
        0xFF0F8F74, 0xFF42D6B0, 0xFFF2C14E, 0xFFEFFBF8, 0xFF101D28,
        0xFFFFFFFF, 0xFF16303B, 0xFF0F2B2A, 0xFFE9FFFA, 0xFF5B7C76, 0xFFA0C9C2,
    ),
    ORANGE(
        "orange", "Orange Nova", "Тёплый янтарь, солнце и мягкое стекло",
        0xFFE07810, 0xFFFFA94D, 0xFFFFC15E, 0xFFFFF8F0, 0xFF241608,
        0xFFFFFFFF, 0xFF32200F, 0xFF3A2410, 0xFFFFF3E6, 0xFF7A6350, 0xFFD9B99A,
    ),
    MONO(
        "mono", "Mono", "Чёрно-белая графика и чистый контраст",
        0xFF111111, 0xFFF2F2F2, 0xFFA9A9A9, 0xFFF7F7F7, 0xFF0B0B0B,
        0xFFFFFFFF, 0xFF171717, 0xFF111111, 0xFFF7F7F7, 0xFF6A6A6A, 0xFFADADAD,
    );

    companion object {
        // Старые установки хранили цвет (teal, indigo, red…): переводим их в ближайший характер.
        fun of(id: String?): Accent = entries.firstOrNull { it.id == id } ?: when (id) {
            "indigo" -> MIDNIGHT
            "teal", "green" -> AURORA
            "sky" -> CLOUD
            "white" -> MONO
            "purple", "pink" -> DREAMY
            "yellow", "orange" -> ORANGE
            else -> COSMIC
        }
    }
}

/** Тёмный ли характер у темы по умолчанию — как «Авто по теме» на телефоне. */
fun Accent.canonicalDark(): Boolean = when (this) {
    Accent.COSMIC, Accent.MIDNIGHT, Accent.AURORA, Accent.MONO -> true
    Accent.DREAMY, Accent.CLOUD, Accent.ORANGE -> false
}

/** Фоновый рисунок под характер темы — тот же, что на телефоне. */
fun Accent.motif(): ai.nova.ui.shared.OrganicMotif = when (this) {
    Accent.COSMIC -> ai.nova.ui.shared.OrganicMotif.CRIMSON
    Accent.DREAMY -> ai.nova.ui.shared.OrganicMotif.DREAMY
    Accent.MIDNIGHT -> ai.nova.ui.shared.OrganicMotif.MIDNIGHT
    Accent.CLOUD -> ai.nova.ui.shared.OrganicMotif.CLOUD
    Accent.AURORA -> ai.nova.ui.shared.OrganicMotif.AURORA
    Accent.ORANGE -> ai.nova.ui.shared.OrganicMotif.ORANGE
    Accent.MONO -> ai.nova.ui.shared.OrganicMotif.MONO
}

/** Полная палитра выбранного характера: фон, поверхности, текст и акцент — как на телефоне. */
fun novaPalette(dark: Boolean, accent: Accent): NovaPalette {
    val base = if (dark) DarkPalette else LightPalette
    val background = Color(if (dark) accent.bgDark else accent.bgLight)
    val surface = Color(if (dark) accent.surfaceDark else accent.surfaceLight)
    val primary = Color(if (dark) accent.dark else accent.light)
    val secondary = Color(accent.glow)
    val text = Color(if (dark) accent.textDark else accent.textLight)
    val muted = Color(if (dark) accent.mutedDark else accent.mutedLight)
    val onAccent = if (primary.luminance() > 0.45f) Color(0xFF24211C) else Color.White
    return base.copy(
        dark = dark,
        background = background,
        sidebar = lerp(background, surface, 0.55f),
        surface = surface,
        surfaceHigh = lerp(surface, primary, if (dark) 0.09f else 0.045f),
        surfaceHover = lerp(surface, primary, if (dark) 0.15f else 0.075f),
        outline = lerp(text, background, 0.28f),
        text = text,
        muted = muted,
        faint = lerp(muted, background, 0.35f),
        accent = primary,
        accent2 = secondary,
        onAccent = onAccent,
        onUserBubble = onAccent,
        userBubble = primary,
    )
}

val LocalPalette = staticCompositionLocalOf { DarkPalette }

/** Текущая палитра. */
val palette: NovaPalette @Composable get() = LocalPalette.current

/** Иерархия как на телефоне: заголовки экранов 24–28 SemiBold, блоки 18–20, текст 15–16, подписи 12–13. */
private fun typography(p: NovaPalette): Typography {
    val base = TextStyle(color = p.text, fontFamily = Manrope)
    return Typography(
        displayLarge = base.copy(fontSize = 40.sp, lineHeight = 46.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.8).sp),
        displayMedium = base.copy(fontSize = 34.sp, lineHeight = 40.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.6).sp),
        displaySmall = base.copy(fontSize = 30.sp, lineHeight = 36.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.5).sp),
        headlineLarge = base.copy(fontSize = 30.sp, lineHeight = 36.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.5).sp),
        headlineMedium = base.copy(fontSize = 28.sp, lineHeight = 34.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.4).sp),
        headlineSmall = base.copy(fontSize = 24.sp, lineHeight = 30.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.3).sp),
        titleLarge = base.copy(fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.2).sp),
        titleMedium = base.copy(fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.1).sp),
        titleSmall = base.copy(fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium),
        bodyLarge = base.copy(fontSize = 16.sp, lineHeight = 23.sp),
        bodyMedium = base.copy(fontSize = 15.sp, lineHeight = 21.sp),
        bodySmall = base.copy(fontSize = 13.sp, lineHeight = 18.sp, color = p.muted),
        labelLarge = base.copy(fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium),
        labelMedium = base.copy(fontSize = 13.sp, lineHeight = 17.sp, fontWeight = FontWeight.Medium, color = p.muted),
        labelSmall = base.copy(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium, color = p.faint, letterSpacing = 0.1.sp),
    )
}

private val NovaShapes = Shapes(
    extraSmall = RoundedCornerShape(NovaRadius.small),
    small = RoundedCornerShape(NovaRadius.small),
    medium = RoundedCornerShape(NovaRadius.button),
    large = RoundedCornerShape(NovaRadius.card),
    extraLarge = RoundedCornerShape(NovaRadius.sheet),
)

@Composable
fun NovaTheme(dark: Boolean, accent: Accent = Accent.COSMIC, content: @Composable () -> Unit) {
    val p = remember(dark, accent) { novaPalette(dark, accent) }
    val scheme = remember(p) {
        val base = if (p.dark) darkColorScheme(
            primary = p.accent, onPrimary = p.onAccent, primaryContainer = p.userBubble, onPrimaryContainer = p.onUserBubble,
        ) else lightColorScheme(
            primary = p.accent, onPrimary = p.onAccent, primaryContainer = p.userBubble, onPrimaryContainer = p.onUserBubble,
        )
        base.copy(
            secondary = p.accent2, onSecondary = p.onAccent,
            background = p.background, onBackground = p.text,
            surface = p.surface, onSurface = p.text,
            surfaceVariant = p.surfaceHigh, onSurfaceVariant = p.muted,
            surfaceContainerLowest = p.surface, surfaceContainerLow = p.surface,
            surfaceContainer = p.surfaceHigh, surfaceContainerHigh = p.surfaceHigh, surfaceContainerHighest = p.surfaceHover,
            outline = p.outline, outlineVariant = p.outline,
            error = p.danger, onError = Color.White,
        )
    }
    val type = remember(p) { typography(p) }
    CompositionLocalProvider(LocalPalette provides p) {
        MaterialTheme(colorScheme = scheme, typography = type, shapes = NovaShapes, content = content)
    }
}
