package ai.nova.app.ui.theme

import android.os.Build
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import ai.nova.app.R
import ai.nova.app.settings.NovaThemeStyle
import ai.nova.app.settings.ThemeMode
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import kotlin.math.max
import kotlin.math.min

// ---------------------------------------------------------------------------------------------
// Quiet Utility: спокойная нейтральная основа, один бирюзовый акцент, тонкие линии вместо теней.
// ---------------------------------------------------------------------------------------------

/**
 * Палитра Nova: тёплая бумага, чернила и один бирюзовый акцент.
 * Оранжевый (см. [NovaPalette.Amber]) — второй, дозированный акцент, а не общий тон.
 */
val QuietBackground = NovaPalette.Paper
val QuietSurface = NovaPalette.PaperCard
val QuietPrimary = NovaPalette.Teal
val QuietPrimaryDark = NovaPalette.TealDeep
val QuietText = NovaPalette.Ink
val QuietTextSecondary = NovaPalette.InkSecondary
val QuietError = Color(0xFFB4544A)
val QuietDivider = NovaPalette.Rule

/** Мягкие природные оттенки для слоёв, плашек и диаграмм. */
val Mint = Color(0xFFDDEBE3)

/** Акцент — единственный цвет для главного действия. Остальное — нейтральные тона. */
val Accent = QuietPrimary
val Coral = Color(0xFFE0A096)

/** Успех и ошибка: смысл всегда дублируется словом и значком, цвет — только подсказка. */
val Success = Color(0xFF2C7A5B)
val SuccessSoft = Color(0xFF7FCFA4)

/** Цвет подтверждённого действия (запись сохранена, ответ получен). */
@Composable
fun successColor(): Color =
    if (MaterialTheme.colorScheme.background.luminance() > 0.5f) Success else SuccessSoft

/** Manrope: статичные веса из свободного шрифта (лицензия — assets/manrope-OFL.txt). */
val Manrope = FontFamily(
    Font(R.font.manrope_regular, FontWeight.Normal),
    Font(R.font.manrope_medium, FontWeight.Medium),
    Font(R.font.manrope_semibold, FontWeight.SemiBold),
    Font(R.font.manrope_bold, FontWeight.Bold),
)

private val Light = lightColorScheme(
    primary = QuietPrimary,
    onPrimary = Color.White,
    primaryContainer = Mint,
    onPrimaryContainer = Color(0xFF12453F),
    secondary = Color(0xFF6B7C74),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFEFF3EF),
    onSecondaryContainer = QuietText,
    tertiary = QuietPrimaryDark,
    onTertiary = Color.White,
    background = QuietBackground,
    onBackground = QuietText,
    surface = QuietSurface,
    onSurface = QuietText,
    surfaceVariant = Color(0xFFEFEDE7),
    onSurfaceVariant = QuietTextSecondary,
    surfaceContainerLowest = QuietSurface,
    surfaceContainerLow = Color(0xFFFCFBF8),
    surfaceContainer = Color(0xFFF2F0E9),
    surfaceContainerHigh = Color(0xFFEDEBE3),
    surfaceContainerHighest = Color(0xFFE4E1D8),
    outline = Color(0xFFD3D0C6),
    outlineVariant = QuietDivider,
    error = QuietError,
    onError = Color.White,
    errorContainer = Color(0xFFF6E2DE),
    onErrorContainer = Color(0xFF521F19),
    inverseSurface = QuietText,
    inverseOnSurface = QuietBackground,
)

private val Dark = darkColorScheme(
    primary = Color(0xFF5CC6BC),
    onPrimary = Color(0xFF00312C),
    primaryContainer = Color(0xFF1F554F),
    onPrimaryContainer = Color(0xFFBBE9E3),
    secondary = Color(0xFFB5B2A6),
    onSecondary = Color(0xFF1B1F1C),
    secondaryContainer = Color(0xFF2A2721),
    onSecondaryContainer = Color(0xFFE4E1D9),
    tertiary = Color(0xFF8FD5CD),
    onTertiary = Color(0xFF00332E),
    // Тёмная тема тоже тёплая: не графит, а обожжённая бумага.
    background = Color(0xFF14130F),
    onBackground = Color(0xFFEAE7E0),
    surface = Color(0xFF1A1813),
    onSurface = Color(0xFFEAE7E0),
    surfaceVariant = Color(0xFF24221B),
    onSurfaceVariant = Color(0xFFA19D93),
    surfaceContainerLowest = Color(0xFF0F0E0B),
    surfaceContainerLow = Color(0xFF1A1813),
    surfaceContainer = Color(0xFF1E1C16),
    surfaceContainerHigh = Color(0xFF25231C),
    surfaceContainerHighest = Color(0xFF2D2A22),
    outline = Color(0xFF3D3930),
    outlineVariant = Color(0xFF2B2921),
    error = Coral,
    onError = Color(0xFF4C1510),
    errorContainer = Color(0xFF7A2A20),
    onErrorContainer = Color(0xFFF7DED8),
    inverseSurface = Color(0xFFE9E9E3),
    inverseOnSurface = Color(0xFF1B1F1C),
)

private val base = Typography()

/**
 * Иерархия: заголовки экранов 28–32 SemiBold, блоки 18–20 SemiBold, текст 15–16 Regular,
 * подписи 12–13 Medium. Жирный вес — только у заголовков.
 */
private val NovaTypography = Typography(
    displayLarge = base.displayLarge.copy(fontFamily = Manrope, fontSize = 40.sp, lineHeight = 46.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.8).sp),
    displayMedium = base.displayMedium.copy(fontFamily = Manrope, fontSize = 34.sp, lineHeight = 40.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.6).sp),
    displaySmall = base.displaySmall.copy(fontFamily = Manrope, fontSize = 30.sp, lineHeight = 36.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.5).sp),
    headlineLarge = base.headlineLarge.copy(fontFamily = Manrope, fontSize = 30.sp, lineHeight = 36.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.5).sp),
    headlineMedium = base.headlineMedium.copy(fontFamily = Manrope, fontSize = 28.sp, lineHeight = 34.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.4).sp),
    headlineSmall = base.headlineSmall.copy(fontFamily = Manrope, fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.2).sp),
    titleLarge = base.titleLarge.copy(fontFamily = Manrope, fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.2).sp),
    titleMedium = base.titleMedium.copy(fontFamily = Manrope, fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.1).sp),
    titleSmall = base.titleSmall.copy(fontFamily = Manrope, fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium),
    bodyLarge = base.bodyLarge.copy(fontFamily = Manrope, fontSize = 16.sp, lineHeight = 23.sp, fontWeight = FontWeight.Normal),
    bodyMedium = base.bodyMedium.copy(fontFamily = Manrope, fontSize = 15.sp, lineHeight = 21.sp, fontWeight = FontWeight.Normal),
    bodySmall = base.bodySmall.copy(fontFamily = Manrope, fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.Normal),
    labelLarge = base.labelLarge.copy(fontFamily = Manrope, fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium),
    labelMedium = base.labelMedium.copy(fontFamily = Manrope, fontSize = 13.sp, lineHeight = 17.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.sp),
    labelSmall = TextStyle(fontFamily = Manrope, fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.1.sp),
)

/** Скругления из общей шкалы [NovaRadius]: кнопки и поля 14, карточки 16, панели 24. */
private val NovaShapes = Shapes(
    extraSmall = RoundedCornerShape(NovaRadius.small),
    small = RoundedCornerShape(NovaRadius.field),
    medium = RoundedCornerShape(NovaRadius.button),
    large = RoundedCornerShape(NovaRadius.card),
    extraLarge = RoundedCornerShape(NovaRadius.sheet),
)

/** Дополнительные слои дизайн-системы: градиенты, стекло и мягкое свечение выбранной темы. */
data class NovaDecor(
    val style: NovaThemeStyle,
    val dark: Boolean,
    val heroGradient: Brush,
    val accentGradient: Brush,
    val glass: Color,
    val glassStrong: Color,
    val glassBorder: Color,
    val softGlow: Color,
)

val LocalNovaDecor = androidx.compose.runtime.staticCompositionLocalOf {
    NovaDecor(
        style = NovaThemeStyle.COSMIC,
        dark = true,
        heroGradient = Brush.linearGradient(listOf(Color.Transparent, Color.Transparent)),
        accentGradient = Brush.linearGradient(listOf(Color.Transparent, Color.Transparent)),
        glass = Color.Transparent,
        glassStrong = Color.Transparent,
        glassBorder = Color.Transparent,
        softGlow = Color.Transparent,
    )
}

@Composable
fun NovaTheme(
    mode: ThemeMode = ThemeMode.SYSTEM,
    dynamic: Boolean = false,
    style: NovaThemeStyle = NovaThemeStyle.COSMIC,
    content: @Composable () -> Unit,
) {
    val dark = when (mode) {
        // У каждой темы есть свой характер: Cosmic/Midnight/Aurora тёмные, Dreamy/Cloud светлые.
        // «Светлая» и «Тёмная» остаются явным переключателем поверх выбранного стиля.
        ThemeMode.SYSTEM -> style.dark
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val context = LocalContext.current
    val scheme: ColorScheme = if (dynamic && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    } else {
        novaScheme(style, dark)
    }
    val decor = NovaDecor(
        style = style,
        dark = dark,
        heroGradient = Brush.linearGradient(listOf(scheme.primary, scheme.tertiary, scheme.secondary)),
        accentGradient = Brush.linearGradient(listOf(scheme.primary, scheme.secondary)),
        glass = scheme.surface.copy(alpha = if (dark) 0.68f else 0.82f),
        glassStrong = scheme.surfaceContainerHigh.copy(alpha = if (dark) 0.78f else 0.90f),
        glassBorder = scheme.onSurface.copy(alpha = if (dark) 0.14f else 0.08f),
        softGlow = scheme.primary.copy(alpha = if (dark) 0.22f else 0.14f),
    )
    androidx.compose.runtime.CompositionLocalProvider(
        LocalOrbColor provides scheme.primary,
        LocalNovaDecor provides decor,
    ) {
        MaterialTheme(colorScheme = scheme, typography = NovaTypography, shapes = NovaShapes, content = content)
    }
}

/** Основной цвет волны Нова; null — акцент темы. */
val LocalOrbColor = androidx.compose.runtime.staticCompositionLocalOf<Color?> { null }

/** Фоновый мотив под характер темы: у каждого стиля свой рисунок, а не общий градиент. */
fun NovaThemeStyle.motif(): ai.nova.ui.shared.OrganicMotif = when (this) {
    NovaThemeStyle.COSMIC -> ai.nova.ui.shared.OrganicMotif.CRIMSON
    NovaThemeStyle.DREAMY -> ai.nova.ui.shared.OrganicMotif.DREAMY
    NovaThemeStyle.MIDNIGHT -> ai.nova.ui.shared.OrganicMotif.MIDNIGHT
    NovaThemeStyle.CLOUD -> ai.nova.ui.shared.OrganicMotif.CLOUD
    NovaThemeStyle.AURORA -> ai.nova.ui.shared.OrganicMotif.AURORA
    NovaThemeStyle.ORANGE -> ai.nova.ui.shared.OrganicMotif.ORANGE
    NovaThemeStyle.MONO -> ai.nova.ui.shared.OrganicMotif.MONO
}

private fun readableOn(color: Color): Color {
    fun contrast(a: Color, b: Color): Float {
        val x = a.luminance()
        val y = b.luminance()
        return (max(x, y) + 0.05f) / (min(x, y) + 0.05f)
    }
    val ink = Color(0xFF151622)
    val light = Color(0xFFF8F5EE)
    return if (contrast(ink, color) >= contrast(light, color)) ink else light
}

/**
 * Собирает полную схему темы из пяти опорных цветов: фон, поверхность, акцент, вторая волна
 * и третичный свет. Все производные оттенки считаются здесь, поэтому любой компонент получает
 * согласованные карточки, поля, рамки и контрастный текст.
 */
private fun novaScheme(
    style: NovaThemeStyle,
    dark: Boolean,
): ColorScheme {
    val cosmic = style == NovaThemeStyle.COSMIC
    val dreamy = style == NovaThemeStyle.DREAMY
    val midnight = style == NovaThemeStyle.MIDNIGHT
    val cloud = style == NovaThemeStyle.CLOUD
    val aurora = style == NovaThemeStyle.AURORA
    val orange = style == NovaThemeStyle.ORANGE
    val mono = style == NovaThemeStyle.MONO
    val background = when {
        cosmic -> Color(if (dark) 0xFF1C0A10 else 0xFFFFF5F5)
        dreamy -> Color(if (dark) 0xFF2A1E1D else 0xFFFFF9F3)
        midnight -> Color(if (dark) 0xFF090B18 else 0xFFF2F5FF)
        cloud -> Color(if (dark) 0xFF0E1424 else 0xFFF4F7FC)
        orange -> Color(if (dark) 0xFF241608 else 0xFFFFF8F0)
        mono -> Color(if (dark) 0xFF0B0B0B else 0xFFF7F7F7)
        else -> Color(if (dark) 0xFF101D28 else 0xFFEFFBF8)
    }
    val surface = when {
        cosmic -> Color(if (dark) 0xFF2A1018 else 0xFFFFFFFF)
        dreamy -> Color(if (dark) 0xFF3A2A26 else 0xFFFFFFFF)
        midnight -> Color(if (dark) 0xFF151A2D else 0xFFFFFFFF)
        cloud -> Color(if (dark) 0xFF151D31 else 0xFFFFFFFF)
        orange -> Color(if (dark) 0xFF32200F else 0xFFFFFFFF)
        mono -> Color(if (dark) 0xFF171717 else 0xFFFFFFFF)
        else -> Color(if (dark) 0xFF16303B else 0xFFFFFFFF)
    }
    val primary = when {
        cosmic -> Color(if (dark) 0xFFE83B5A else 0xFFC21F3E)
        dreamy -> Color(if (dark) 0xFFF0A98F else 0xFFE08B75)
        midnight -> Color(if (dark) 0xFF56E0B0 else 0xFF0F8F74)
        cloud -> Color(if (dark) 0xFF8CA7FF else 0xFF4F8DFF)
        orange -> Color(if (dark) 0xFFFFA94D else 0xFFE07810)
        mono -> Color(if (dark) 0xFFF2F2F2 else 0xFF111111)
        else -> Color(if (dark) 0xFF42D6B0 else 0xFF0F8F74)
    }
    val secondary = when {
        cosmic -> Color(if (dark) 0xFFFF7A59 else 0xFFE2542F)
        dreamy -> Color(if (dark) 0xFFC6B9FF else 0xFFA99BFF)
        midnight -> Color(if (dark) 0xFF54DFFF else 0xFF008CAA)
        cloud -> Color(if (dark) 0xFF72CFC5 else 0xFF3E9E95)
        orange -> Color(if (dark) 0xFFFFC15E else 0xFFC98A16)
        mono -> Color(if (dark) 0xFFA9A9A9 else 0xFF5E5E5E)
        else -> Color(if (dark) 0xFF42BFCB else 0xFF1B8C99)
    }
    val tertiary = when {
        cosmic -> Color(if (dark) 0xFFFFB3C0 else 0xFFB0195A)
        dreamy -> Color(if (dark) 0xFFC9E7FF else 0xFF7FAEDB)
        midnight -> Color(if (dark) 0xFF5B8CFF else 0xFF3F6FD8)
        cloud -> Color(if (dark) 0xFFF5C77A else 0xFFD99A3E)
        orange -> Color(if (dark) 0xFFFF6B4A else 0xFFD9482A)
        mono -> Color(if (dark) 0xFFD4D4D4 else 0xFF8A8A8A)
        else -> Color(if (dark) 0xFFF2C14E else 0xFFC08A12)
    }
    val text = when {
        cosmic -> Color(if (dark) 0xFFFFF4F5 else 0xFF2A0B14)
        dreamy -> Color(if (dark) 0xFFFFF4EE else 0xFF3A2521)
        midnight -> Color(if (dark) 0xFFF4F5FF else 0xFF151A2D)
        cloud -> Color(if (dark) 0xFFF4F7FF else 0xFF202944)
        orange -> Color(if (dark) 0xFFFFF3E6 else 0xFF3A2410)
        mono -> Color(if (dark) 0xFFF7F7F7 else 0xFF111111)
        else -> Color(if (dark) 0xFFE9FFFA else 0xFF0F2B2A)
    }
    val muted = when {
        cosmic -> Color(if (dark) 0xFFD9A6B2 else 0xFF7A4A55)
        dreamy -> Color(if (dark) 0xFFE0C4BA else 0xFF7A5A52)
        midnight -> Color(if (dark) 0xFFA3A9C8 else 0xFF5D6584)
        cloud -> Color(if (dark) 0xFFA9B4CE else 0xFF6A7690)
        orange -> Color(if (dark) 0xFFD9B99A else 0xFF7A6350)
        mono -> Color(if (dark) 0xFFADADAD else 0xFF6A6A6A)
        else -> Color(if (dark) 0xFFA0C9C2 else 0xFF5B7C76)
    }
    fun mix(a: Color, b: Color, amount: Float) = lerp(a, b, amount)
    val base = if (dark) Dark else Light
    val primaryContainer = mix(background, primary, if (dark) 0.24f else 0.14f)
    val secondaryContainer = mix(background, secondary, if (dark) 0.20f else 0.12f)
    val tertiaryContainer = mix(background, tertiary, if (dark) 0.22f else 0.13f)
    return base.copy(
        primary = primary,
        onPrimary = readableOn(primary),
        primaryContainer = primaryContainer,
        onPrimaryContainer = readableOn(primaryContainer),
        secondary = secondary,
        onSecondary = readableOn(secondary),
        secondaryContainer = secondaryContainer,
        onSecondaryContainer = readableOn(secondaryContainer),
        tertiary = tertiary,
        onTertiary = readableOn(tertiary),
        tertiaryContainer = tertiaryContainer,
        onTertiaryContainer = readableOn(tertiaryContainer),
        background = background,
        onBackground = text,
        surface = surface,
        onSurface = text,
        surfaceVariant = mix(surface, primary, if (dark) 0.10f else 0.06f),
        onSurfaceVariant = muted,
        surfaceContainerLowest = background,
        surfaceContainerLow = mix(background, surface, 0.66f),
        surfaceContainer = mix(background, surface, 0.84f),
        surfaceContainerHigh = mix(surface, primary, if (dark) 0.09f else 0.045f),
        surfaceContainerHighest = mix(surface, primary, if (dark) 0.15f else 0.075f),
        outline = mix(text, background, 0.52f),
        outlineVariant = mix(text, background, 0.28f),
        inverseSurface = text,
        inverseOnSurface = background,
    )
}

/** Палитра темы без Compose-контекста — для проверок контраста в тестах. */
internal fun novaSchemeFor(style: NovaThemeStyle, dark: Boolean): ColorScheme = novaScheme(style, dark)
