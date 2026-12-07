package ai.nova.app.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MonitorHeart
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.Watch
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import ai.nova.app.AppContainer
import ai.nova.app.health.StepSync
import ai.nova.app.ui.components.Group
import ai.nova.app.ui.components.GroupDivider
import ai.nova.app.ui.components.Hint
import ai.nova.app.ui.components.NovaScreen
import ai.nova.app.ui.components.RowItem
import ai.nova.app.ui.components.SectionLabel
import ai.nova.app.ui.components.SwitchItem
import ai.nova.app.ui.components.bodySecondaryStyle
import ai.nova.app.ui.components.captionStyle
import ai.nova.app.ui.components.groupColor
import ai.nova.core.assistant.RuFormat
import ai.nova.core.health.HabitEntry
import ai.nova.core.health.Vitals
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.util.Locale

/**
 * Здоровье — отдельный раздел приложения.
 *
 * Собирает всё в одном месте: шаги, сон, пульс, вес и давление, источники данных (телефон, часы, Health Connect)
 * и передачу на компьютер. Цифры хранятся в журнале здоровья на устройстве и синхронизируются
 * с компьютером зашифрованными — сервер их не читает.
 */
@Composable
fun HealthScreen(c: AppContainer, name: String, openSettings: () -> Unit) {
    val settings by c.settings.settings.collectAsState()
    val auth by c.auth.state.collectAsState()
    // Аккаунт синхронизирует здоровье с компьютером сам — тогда Wi-Fi передача не нужна.
    val accountSync = auth is ai.nova.core.auth.AuthState.SignedIn
    val scope = rememberCoroutineScope()
    val context = androidx.compose.ui.platform.LocalContext.current
    val steps = remember { c.stepSync }
    val hc = remember { c.healthConnect }
    var reload by remember { mutableIntStateOf(0) }
    var days by remember { mutableStateOf<List<HabitEntry>>(emptyList()) }
    var stepsToday by remember { mutableStateOf(0) }
    var sleepLast by remember { mutableStateOf<Double?>(null) }
    var pulseLast by remember { mutableStateOf<Double?>(null) }
    var weightLast by remember { mutableStateOf<Double?>(null) }
    var bpLast by remember { mutableStateOf<String?>(null) }
    var hcGranted by remember { mutableStateOf(false) }
    var rings by remember { mutableStateOf(ai.nova.core.health.ActivityRings.Rings()) }
    var busy by remember { mutableStateOf(false) }
    val hcAvailable = remember { hc.available() }

    LaunchedEffect(reload) {
        c.refreshHealth()
        val from = Instant.now().minusSeconds(30L * 24 * 3600)
        days = c.store.habits.since(from)
        val dayStart = c.time.today().atStartOfDay(c.time.zone()).toInstant()
        val today = days.filter { it.at >= dayStart }
        stepsToday = today.filter { it.kind == Vitals.STEPS }.sumOf { it.amount }.toInt()
        sleepLast = today.lastOrNull { it.kind == Vitals.SLEEP }?.amount
        pulseLast = days.lastOrNull { it.kind == Vitals.PULSE }?.amount
        weightLast = days.lastOrNull { it.kind == Vitals.WEIGHT }?.amount
        bpLast = days.lastOrNull { it.kind == Vitals.BP }?.name?.substringBefore(',')
        hcGranted = hcAvailable && hc.granted()
        rings = c.lastHealthDay
    }

    // Счётчик телефона — подстраховка, если Health Connect шагов за сегодня не отдал.
    val activityPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        scope.launch { if (granted) c.refreshHealth() }
        reload++
    }
    // Разрешения Health Connect — обычные системные: на Android 14+ показывается диалог приложения здоровья.
    val hcPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
        scope.launch { if (granted.values.any { it }) { c.settings.setHealthSync(true); c.refreshHealth() } }
        if (steps.needsPermission()) activityPermission.launch(StepSync.PERMISSION)
        reload++
    }

    NovaScreen(
        title = "Здоровье",
        subtitle = "Шаги, сон и пульс — с телефона, часов и Health Connect",
        actions = {
            Icon(
                Icons.Rounded.MoreHoriz,
                contentDescription = "Настройки здоровья",
                modifier = Modifier.padding(end = 12.dp).size(22.dp).clickable { openSettings() },
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
    ) {
        item(key = "today") {
            TodayCard(settings.healthSync, rings, sleepLast, pulseLast, weightLast, bpLast)
        }

        item(key = "sources-label") { SectionLabel("Источники") }
        item(key = "sources") {
            Group {
                RowItem(
                    title = "Health Connect",
                    subtitle = when {
                        !hcAvailable -> "На телефоне нет Health Connect — данные возьмём с часов и счётчика"
                        hcGranted -> "Доступ выдан: шаги, сон, пульс и вес"
                        else -> "Разрешить чтение шагов, сна, пульса и веса из других приложений"
                    },
                    icon = Icons.Rounded.MonitorHeart,
                    chevron = hcAvailable && !hcGranted,
                    onClick = when {
                        !hcAvailable -> null
                        !hcGranted -> ({ hcPermission.launch(hc.permissions.toTypedArray()) })
                        else -> null
                    },
                )
                GroupDivider(inset = 66.dp)
                RowItem(
                    title = "Часы",
                    subtitle = "Приложение Нова на часах присылает шаги и пульс напрямую телефону, без интернета",
                    icon = Icons.Rounded.Watch,
                )
                GroupDivider(inset = 66.dp)
                if (accountSync) {
                    SwitchItem(
                        "Передавать на компьютер",
                        "Уходит вместе с синхронизацией аккаунта, зашифрованным: компьютер видит цифры, сервер — нет",
                        checked = settings.healthShare,
                    ) { on -> scope.launch { c.settings.setHealthShare(on) } }
                } else {
                    SwitchItem(
                        "Отправлять по Wi-Fi, когда компьютер рядом",
                        "Телефон и компьютер в одной сети — Нова отправляет данные сама, без аккаунта и интернета",
                        checked = settings.healthLan,
                    ) { on -> scope.launch { c.settings.setHealthLan(on) } }
                }
            }
        }

        item(key = "sync") {
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ai.nova.app.ui.components.SecondaryButton(
                    if (busy) "Обновляю…" else "Обновить данные",
                    {
                        scope.launch {
                            busy = true
                            c.refreshHealth()
                            busy = false
                            reload++
                        }
                    },
                    modifier = Modifier.weight(1f),
                )
                ai.nova.app.ui.components.SecondaryButton("Настройки", openSettings, modifier = Modifier.weight(1f))
            }
        }

        val charts = chartData(days, c)
        if (charts.isNotEmpty()) item(key = "charts-label") { SectionLabel("За 14 дней") }
        charts.forEach { chart ->
            item(key = "chart-${chart.title}") { HealthChart(chart.title, chart.subtitle, chart.series, chart.bars) }
        }

        item(key = "hint") {
            Hint(
                "Скажите: «$name, давление 120 на 80», «вес 68», «спала 7 часов», «сколько я прошёл за неделю». " +
                    "Данные хранятся на устройстве; на компьютер уходят зашифрованными и только если вы это разрешили.",
            )
        }
    }
}

/** Высота кольца и зазор между кольцами — одинаковые для всех трёх дуг. */
private val RING_STROKE = 10.dp
private val RING_GAP = 4.dp

/**
 * Сегодняшняя сводка: кольца активности и показатели здоровья.
 *
 * Кольца считает сама Нова по шагам за день — сколько прошёл, столько и активности:
 * минуты и калории выводятся из шагов, а не берутся у Samsung Health или Health Connect.
 */
@Composable
private fun TodayCard(
    enabled: Boolean,
    rings: ai.nova.core.health.ActivityRings.Rings,
    sleep: Double?,
    pulse: Double?,
    weight: Double?,
    bp: String?,
) {
    val stepsColor = MaterialTheme.colorScheme.primary
    val minutesColor = MaterialTheme.colorScheme.tertiary
    val caloriesColor = MaterialTheme.colorScheme.secondary
    val track = MaterialTheme.colorScheme.outlineVariant
    val goals = listOf(
        Triple(ai.nova.core.health.ActivityRings.STEPS_GOAL, rings.steps, stepsColor),
        Triple(ai.nova.core.health.ActivityRings.ACTIVE_MINUTES_GOAL, rings.activeMinutes, minutesColor),
        Triple(ai.nova.core.health.ActivityRings.CALORIES_GOAL, rings.calories, caloriesColor),
    )
    Surface(
        shape = MaterialTheme.shapes.large,
        color = groupColor(),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
    ) {
        Column(Modifier.padding(18.dp)) {
            Text("Кольца активности", style = MaterialTheme.typography.titleMedium)
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 14.dp)) {
                Box(Modifier.size(126.dp), contentAlignment = Alignment.Center) {
                    Canvas(Modifier.size(126.dp)) {
                        val stroke = RING_STROKE.toPx()
                        val gap = RING_GAP.toPx()
                        goals.forEachIndexed { i, (goal, value, color) ->
                            val inset = stroke / 2 + i * (stroke + gap)
                            val side = size.minDimension - inset * 2
                            if (side <= 0f) return@forEachIndexed
                            val topLeft = Offset((size.width - side) / 2f, (size.height - side) / 2f)
                            val arcSize = Size(side, side)
                            drawArc(track, -90f, 360f, false, style = Stroke(stroke), topLeft = topLeft, size = arcSize)
                            val progress = rings.progress(value, goal)
                            if (progress > 0f) {
                                drawArc(
                                    color, -90f, 360f * progress, false,
                                    style = Stroke(stroke, cap = androidx.compose.ui.graphics.StrokeCap.Round),
                                    topLeft = topLeft, size = arcSize,
                                )
                            }
                        }
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            if (enabled) RuFormat.count(rings.steps, "шаг", "шага", "шагов") else "—",
                            style = captionStyle(),
                        )
                    }
                }
                Spacer(Modifier.width(18.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    RingRow("Шаги", "${rings.steps} / ${ai.nova.core.health.ActivityRings.STEPS_GOAL}", stepsColor)
                    RingRow("Активность", "${rings.activeMinutes} / ${ai.nova.core.health.ActivityRings.ACTIVE_MINUTES_GOAL} мин", minutesColor)
                    RingRow("Калории", "${rings.calories} / ${ai.nova.core.health.ActivityRings.CALORIES_GOAL} ккал", caloriesColor)
                    RingRow(
                        "Расстояние",
                        String.format(Locale("ru"), "%.2f км", rings.distanceMeters / 1000.0),
                        MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (!enabled) {
                Text(
                    "Здоровье выключено в настройках: включите его, и кольца заполнятся сами.",
                    style = captionStyle(),
                    modifier = Modifier.padding(top = 10.dp),
                )
            }
            Column(Modifier.padding(top = 16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Metric("Сон", sleep?.let { "${fmt(it)} ч" } ?: "—")
                Metric("Пульс", pulse?.let { "${it.toInt()} уд/мин" } ?: "—")
                Metric("Вес", weight?.let { "${fmt(it)} кг" } ?: "—")
                if (bp != null) Metric("Давление", bp.replace("/", " на "))
            }
        }
    }
}

@Composable
private fun RingRow(title: String, value: String, color: Color) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).background(color, androidx.compose.foundation.shape.CircleShape))
        Spacer(Modifier.width(8.dp))
        Text(title, style = bodySecondaryStyle(), modifier = Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun Metric(title: String, value: String) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = bodySecondaryStyle(), modifier = Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}

private data class Chart(val title: String, val subtitle: String, val series: List<Pair<Instant, Double>>, val bars: Boolean = false)

/** Что рисовать: шаги по дням, сон и пульс. Пустые наборы не показываем. */
private fun chartData(days: List<HabitEntry>, c: AppContainer): List<Chart> {
    val zone = c.time.zone()
    fun byKind(kind: String) = days.filter { it.kind == kind }
    val steps = byKind(Vitals.STEPS).groupBy { LocalDate.ofInstant(it.at, zone) }
        .map { (d, list) -> d.atStartOfDay(zone).toInstant() to list.sumOf { it.amount } }
        .sortedBy { it.first }
    val sleep = byKind(Vitals.SLEEP).map { it.at to it.amount }.sortedBy { it.first }
    val pulse = byKind(Vitals.PULSE).map { it.at to it.amount }.sortedBy { it.first }
    val result = mutableListOf<Chart>()
    if (steps.size >= 2) result += Chart("Шаги", "всего ${RuFormat.count(steps.sumOf { it.second }.toInt(), "шаг", "шага", "шагов")}", steps, bars = true)
    if (sleep.size >= 2) {
        val avg = Math.round(sleep.map { it.second }.average() * 10) / 10.0
        result += Chart("Сон", "в среднем ${fmt(avg)} ч", sleep)
    }
    if (pulse.size >= 2) result += Chart("Пульс", "последний ${pulse.last().second.toInt()} уд/мин", pulse)
    return result
}

@Composable
private fun HealthChart(title: String, value: String, series: List<Pair<Instant, Double>>, bars: Boolean) {
    val primary = MaterialTheme.colorScheme.primary
    val grid = MaterialTheme.colorScheme.outlineVariant
    Surface(
        shape = MaterialTheme.shapes.large,
        color = groupColor(),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
    ) {
        Column(Modifier.padding(16.dp)) {
            Row {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.width(12.dp))
                Text(value, style = MaterialTheme.typography.titleMedium, color = primary)
            }
            val minX = series.minOf { it.first.toEpochMilli() }.toFloat()
            val maxX = series.maxOf { it.first.toEpochMilli() }.toFloat().let { if (it == minX) minX + 1 else it }
            val maxY = series.maxOf { it.second }.toFloat().coerceAtLeast(1f)
            Canvas(Modifier.fillMaxWidth().height(110.dp).padding(top = 14.dp)) {
                for (i in 0..2) {
                    val y = size.height * i / 2f
                    drawLine(grid, Offset(0f, y), Offset(size.width, y), strokeWidth = 1f)
                }
                if (bars) {
                    val gap = 4f
                    val w = ((size.width - gap * (series.size - 1)) / series.size).coerceAtLeast(1f)
                    series.forEachIndexed { i, p ->
                        val h = (p.second.toFloat() / maxY) * size.height
                        drawRect(
                            color = primary,
                            topLeft = Offset(i * (w + gap), size.height - h),
                            size = Size(w, h),
                        )
                    }
                } else {
                    val path = Path()
                    series.forEachIndexed { i, p ->
                        val x = (p.first.toEpochMilli() - minX) / (maxX - minX) * size.width
                        val y = size.height - (p.second.toFloat() / maxY) * size.height
                        if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                    }
                    drawPath(path, primary, style = Stroke(width = 4f))
                    series.forEach { p ->
                        val x = (p.first.toEpochMilli() - minX) / (maxX - minX) * size.width
                        val y = size.height - (p.second.toFloat() / maxY) * size.height
                        drawCircle(primary, radius = 4f, center = Offset(x, y))
                    }
                }
            }
        }
    }
}

private fun fmt(x: Double): String = if (x % 1.0 == 0.0) x.toLong().toString() else String.format(Locale("ru"), "%.1f", x)

