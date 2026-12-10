package ai.nova.app.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.widget.RemoteViews
import ai.nova.app.NovaApp
import ai.nova.app.R
import ai.nova.app.assist.AssistActivity
import ai.nova.app.settings.NovaThemeStyle
import ai.nova.app.settings.ThemeMode
import ai.nova.app.settings.WidgetStyle
import ai.nova.app.ui.MainActivity
import ai.nova.app.ui.theme.novaSchemeFor
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Общая часть виджетов Нова: «Плашка», «Орб» и «Карточка» — три отдельных виджета в списке рабочего стола.
 *
 * Отдельные виджеты, а не один с настройкой вида: у каждого свой размер ячейки (3×1, 1×1, 2×2), поэтому
 * на рабочем столе он выглядит ровно так же, как в предпросмотре в настройках, и не сжимается в чужую форму.
 */
abstract class BaseNovaWidget(private val style: WidgetStyle) : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        ids.forEach { manager.updateAppWidget(it, WidgetRender.views(context, style)) }
    }

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, newOptions: android.os.Bundle) {
        super.onAppWidgetOptionsChanged(context, manager, id, newOptions)
        manager.updateAppWidget(id, WidgetRender.views(context, style))
    }

    companion object {
        /** Перерисовать все виды виджетов (после смены цвета или настроек) — вызывается из приложения. */
        fun refresh(context: Context) {
            val manager = AppWidgetManager.getInstance(context) ?: return
            WidgetRender.clearCache()
            listOf(NovaWidget::class.java, NovaOrbWidget::class.java, NovaCardWidget::class.java).forEach { cls ->
                val ids = runCatching { manager.getAppWidgetIds(ComponentName(context, cls)) }.getOrNull() ?: return@forEach
                val style = WidgetRender.styleOf(cls)
                ids.forEach { manager.updateAppWidget(it, WidgetRender.views(context, style)) }
            }
        }
    }
}

/** «Плашка»: орб, имя и подсказка в одну строку — 3×1. */
class NovaWidget : BaseNovaWidget(WidgetStyle.PILL)

/** «Орб»: только фирменный круг с волной — 1×1. */
class NovaOrbWidget : BaseNovaWidget(WidgetStyle.ORB)

/** «Карточка»: крупный орб, имя, подсказка и кнопка — 2×2. */
class NovaCardWidget : BaseNovaWidget(WidgetStyle.CARD)

/** Цвета виджета берутся из активной темы Нова, поэтому он не выпадает из оформления. */
internal data class WidgetTheme(
    val dark: Boolean,
    val background: Int,
    val surface: Int,
    val text: Int,
    val muted: Int,
    val accent: Int,
    val onAccent: Int,
    val key: String,
)

private fun subject(context: Context): WidgetTheme {
    val settings = runCatching { (context.applicationContext as NovaApp).container.settings.settings.value }.getOrNull()
    val style = settings?.themeStyle ?: NovaThemeStyle.COSMIC
    val dark = when (settings?.themeMode ?: ThemeMode.SYSTEM) {
        ThemeMode.SYSTEM -> style.dark
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val scheme = novaSchemeFor(style, dark)
    return WidgetTheme(
        dark = dark,
        background = scheme.background.toArgb(),
        surface = scheme.surface.toArgb(),
        text = scheme.onSurface.toArgb(),
        muted = scheme.onSurfaceVariant.toArgb(),
        accent = scheme.primary.toArgb(),
        onAccent = scheme.onPrimary.toArgb(),
        key = "${style.id}-${if (dark) "d" else "l"}",
    )
}

/**
 * Отрисовка виджетов: макеты, кадры волны и переход в окно ассистента по касанию.
 * Живёт отдельно от провайдеров, чтобы настройки могли показать тот же макет в предпросмотре.
 */
object WidgetRender {
    /** Кадры фирменной волны: те же, что в анимации прослушивания на главном экране. */
    val FRAMES = intArrayOf(
        R.drawable.widget_wave_0, R.drawable.widget_wave_1, R.drawable.widget_wave_2, R.drawable.widget_wave_3,
        R.drawable.widget_wave_4, R.drawable.widget_wave_5, R.drawable.widget_wave_6, R.drawable.widget_wave_7,
    )

    private var waveJob: Job? = null
    private val cache = HashMap<String, Bitmap>()

    fun clearCache() = cache.clear()

    fun styleOf(cls: Class<*>): WidgetStyle = when (cls) {
        NovaOrbWidget::class.java -> WidgetStyle.ORB
        NovaCardWidget::class.java -> WidgetStyle.CARD
        else -> WidgetStyle.PILL
    }

    fun layoutOf(style: WidgetStyle): Int = when (style) {
        WidgetStyle.PILL -> R.layout.widget_nova
        WidgetStyle.ORB -> R.layout.widget_nova_orb
        WidgetStyle.CARD -> R.layout.widget_nova_card
    }

    fun views(context: Context, style: WidgetStyle): RemoteViews {
        val theme = subject(context)
        val views = RemoteViews(context.packageName, layoutOf(style))
        views.setOnClickPendingIntent(R.id.widget_root, voiceIntent(context))
        views.setImageViewBitmap(R.id.widget_bg, background(context, style, theme))
        views.setImageViewBitmap(R.id.widget_orb_image, orb(context, style, theme))
        views.setImageViewResource(R.id.widget_wave, FRAMES[0])
        views.setInt(R.id.widget_wave, "setColorFilter", theme.onAccent)
        if (style != WidgetStyle.ORB) {
            views.setTextColor(R.id.widget_title, theme.text)
            views.setTextColor(R.id.widget_hint, theme.muted)
            views.setTextColor(R.id.widget_chevron, theme.accent)
            // Текстовая часть открывает чат с клавиатурой: виджет действительно умеет и голос, и текст.
            val text = textIntent(context)
            listOf(R.id.widget_hint, R.id.widget_chevron).forEach { views.setOnClickPendingIntent(it, text) }
            if (style == WidgetStyle.CARD) {
                views.setTextViewText(R.id.widget_action, context.getString(R.string.widget_action))
                views.setOnClickPendingIntent(R.id.widget_action, text)
                views.setInt(R.id.widget_action, "setBackgroundResource", 0)
                views.setTextColor(R.id.widget_action, theme.accent)
            }
        }
        return views
    }

    private fun background(context: Context, style: WidgetStyle, theme: WidgetTheme): Bitmap =
        cache.getOrPut("bg-${style.id}-${theme.key}") {
            WidgetArt.background(style, theme)
        }

    private fun orb(context: Context, style: WidgetStyle, theme: WidgetTheme): Bitmap =
        cache.getOrPut("orb-${style.id}-${theme.key}") {
            WidgetArt.orb(style, theme)
        }

    private fun voiceIntent(context: Context): PendingIntent {
        val intent = Intent(context, AssistActivity::class.java).setAction(Intent.ACTION_ASSIST)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        return PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    /** «Текстом»: открывает чат Нова сразу с полем ввода, без микрофона. */
    private fun textIntent(context: Context): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).setAction(MainActivity.ACTION_QUICK)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        return PendingIntent.getActivity(context, 1, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    /**
     * Волна в виджете: во время прослушивания кадры меняются, в покое — первый кадр.
     * Работает, даже если Нова вызвана словом «Нова» при свёрнутом приложении.
     */
    fun wave(context: Context, scope: CoroutineScope, active: Boolean) {
        waveJob?.cancel()
        waveJob = null
        if (!active) {
            frame(context, 0)
            return
        }
        waveJob = scope.launch {
            var i = 0
            while (isActive) {
                frame(context, i)
                i = (i + 1) % FRAMES.size
                delay(320)
            }
        }
    }

    private fun frame(context: Context, index: Int) {
        val manager = AppWidgetManager.getInstance(context) ?: return
        val wave = FRAMES[index % FRAMES.size]
        listOf(NovaWidget::class.java, NovaOrbWidget::class.java, NovaCardWidget::class.java).forEach { cls ->
            val ids = runCatching { manager.getAppWidgetIds(ComponentName(context, cls)) }.getOrNull() ?: return@forEach
            if (ids.isEmpty()) return@forEach
            val style = styleOf(cls)
            val views = views(context, style)
            views.setImageViewResource(R.id.widget_wave, wave)
            ids.forEach { manager.updateAppWidget(it, views) }
        }
    }
}

/** Растровая отрисовка виджетов: фирменная сфера и фон в цветах темы. */
internal object WidgetArt {
    private fun sizeOf(style: WidgetStyle): Pair<Int, Int> = when (style) {
        WidgetStyle.PILL -> 640 to 200
        WidgetStyle.ORB -> 300 to 300
        WidgetStyle.CARD -> 600 to 600
    }

    fun background(style: WidgetStyle, theme: WidgetTheme): Bitmap {
        val (w, h) = sizeOf(style)
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val radius = when (style) {
            WidgetStyle.PILL -> 56f
            WidgetStyle.ORB -> 54f
            WidgetStyle.CARD -> 88f
        }
        val rect = RectF(0f, 0f, w.toFloat(), h.toFloat())
        paint.shader = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(), theme.surface, theme.background, Shader.TileMode.CLAMP)
        canvas.drawRoundRect(rect, radius, radius, paint)

        // Мягкое свечение темы — фон не выглядит плоским прямоугольником.
        soft(canvas, w * 0.86f, h * 0.08f, w * 0.42f, theme.accent, if (theme.dark) 70 else 34)
        soft(canvas, w * 0.10f, h * 0.92f, w * 0.38f, theme.accent, if (theme.dark) 42 else 22)
        return bitmap
    }

    fun orb(style: WidgetStyle, theme: WidgetTheme): Bitmap {
        val side = when (style) {
            WidgetStyle.PILL -> 180
            WidgetStyle.ORB -> 260
            WidgetStyle.CARD -> 260
        }
        val bitmap = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val c = side / 2f
        val base = Color(theme.accent)
        val light = mix(base, Color.White, 0.35f)
        val deep = mix(base, Color.Black, 0.28f)

        // Внешнее свечение.
        paint.shader = RadialGradient(c, c, c, intArrayOf(withAlpha(theme.accent, 90), withAlpha(theme.accent, 0)), floatArrayOf(0.45f, 1f), Shader.TileMode.CLAMP)
        canvas.drawCircle(c, c, c, paint)
        paint.shader = null

        // Полупрозрачные слои фирменной сферы.
        paint.color = withAlpha(theme.accent, 30)
        canvas.drawCircle(c, c, c * 0.86f, paint)
        paint.color = withAlpha(theme.accent, 44)
        canvas.drawCircle(c, c, c * 0.72f, paint)

        // Ядро: объёмный шар, как на главном экране.
        paint.shader = RadialGradient(c * 0.78f, c * 0.76f, c * 1.05f, intArrayOf(light.toArgb(), theme.accent, deep.toArgb()), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
        canvas.drawCircle(c, c, c * 0.56f, paint)
        paint.shader = null

        // Тонкий контур держит форму.
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1.6f * side / 180f
        paint.color = withAlpha(theme.accent, 150)
        canvas.drawCircle(c, c, c * 0.94f, paint)
        paint.style = Paint.Style.FILL
        return bitmap
    }

    private fun soft(canvas: Canvas, cx: Float, cy: Float, r: Float, color: Int, alpha: Int) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.shader = RadialGradient(cx, cy, r, intArrayOf(withAlpha(color, alpha), withAlpha(color, 0)), floatArrayOf(0f, 1f), Shader.TileMode.CLAMP)
        canvas.drawCircle(cx, cy, r, paint)
    }

    private fun withAlpha(color: Int, alpha: Int): Int = (color and 0x00FFFFFF) or ((alpha.coerceIn(0, 255)) shl 24)

    private fun mix(a: Color, b: Color, amount: Float): Color =
        Color(
            red = a.red + (b.red - a.red) * amount,
            green = a.green + (b.green - a.green) * amount,
            blue = a.blue + (b.blue - a.blue) * amount,
        )
}
