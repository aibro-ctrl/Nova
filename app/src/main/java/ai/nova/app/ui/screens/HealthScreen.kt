package ai.nova.app.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.lifecycle.compose.LifecycleResumeEffect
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
import ai.nova.app.ui.components.BarChart
import ai.nova.app.ui.components.Group
import ai.nova.app.ui.components.GroupDivider
import ai.nova.app.ui.components.Hint
import ai.nova.app.ui.components.LineChart
import ai.nova.app.ui.components.Pill
import ai.nova.app.ui.components.Segmented
import ai.nova.app.ui.components.NovaScreen
import ai.nova.app.ui.components.RowItem
import ai.nova.app.ui.components.SectionLabel
import ai.nova.app.ui.components.SwitchItem
import ai.nova.app.ui.components.bodySecondaryStyle
import ai.nova.app.ui.components.captionStyle
import ai.nova.app.ui.components.groupColor
import ai.nova.app.ui.theme.amountStyle
import ai.nova.core.assistant.RuFormat
import ai.nova.core.health.HabitEntry
import ai.nova.core.health.HealthDay
import ai.nova.core.health.HealthDays
import ai.nova.core.health.HealthPeriod
import ai.nova.core.health.Vitals
import kotlinx.coroutines.launch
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
    // Статистика: период и выбранный день. Выбор сбрасывается на последний день при смене периода.
    var period by remember { mutableStateOf(HealthPeriod.WEEK) }
    var pickedIndex by remember(period) { mutableIntStateOf(Int.MAX_VALUE) }
    val hcAvailable = remember { hc.available() }

    LaunchedEffect(reload) {
        c.refreshHealth()
        // Месяц статистики плюс запас на часовой пояс: дальше показываем окно нужной длины.
        val from = c.time.today().minusDays(45).atStartOfDay(c.time.zone()).toInstant()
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

    // Показатели могли появиться из разговора с ассистентом — обновляем экран при возврате.
    LifecycleResumeEffect(Unit) {
        reload++
        onPauseOrDispose { }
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

    // Окно статистики нужной длины: пустые дни остаются на своих местах, поэтому график не «съезжает».
    val today = c.time.today()
    val periodDays = remember(days, period, today) { HealthDays.window(days, c.time.zone(), period, today) }
    // null-выбор означает «последний день периода» — так экран открывается на сегодняшнем дне.
    val picked = pickedIndex.coerceIn(0, periodDays.lastIndex.coerceAtLeast(0))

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

        item(key = "activity-label") { SectionLabel("Активность по дням") }
        item(key = "activity-period") {
            Segmented(HealthPeriod.labels, period.ordinal, { period = HealthPeriod.entries[it] })
        }
        when (period) {
            HealthPeriod.YESTERDAY -> item(key = "activity-day") {
                val day = periodDays.lastOrNull() ?: HealthDay(today.minusDays(1))
                DayCard(
                    day = day,
                    today = today,
                    title = "Вчера, ${RuFormat.dayMonth(day.date)}",
                    enabled = settings.healthSync,
                )
            }
            else -> {
                item(key = "activity-steps") { StepsCard(periodDays, picked, today) { pickedIndex = it } }
                if (periodDays.any { it.sleepHours != null }) {
                    item(key = "activity-sleep") { SleepCard(periodDays, picked, today) { pickedIndex = it } }
                }
                if (periodDays.any { it.pulse != null }) {
                    item(key = "activity-pulse") { PulseCard(periodDays, picked, today) { pickedIndex = it } }
                }
                if (periodDays.none { it.hasData }) item(key = "activity-empty") {
                    Hint("За эти дни данных нет: включите шаги и сон в Health Connect или часах — график заполнится сам.")
                }
            }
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
                    subtitle = when (settings.healthSource) {
                        ai.nova.app.settings.HealthSource.WATCH ->
                            "Выбраны источником: шаги, пульс и сон берём с часов, телефон их не считает"
                        ai.nova.app.settings.HealthSource.PHONE ->
                            "Данные часов не используются — включите в настройках, если хотите считать с них"
                        ai.nova.app.settings.HealthSource.AUTO ->
                            "Присылают шаги, пульс и сон напрямую телефону, без интернета"
                    },
                    icon = Icons.Rounded.Watch,
                    chevron = true,
                    onClick = openSettings,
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
    Surface(
        shape = MaterialTheme.shapes.large,
        color = groupColor(),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
    ) {
        Column(Modifier.padding(18.dp)) {
            Text("Кольца активности", style = MaterialTheme.typography.titleMedium)
            RingsBlock(rings, enabled)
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

/**
 * Кольцо и его подписи.
 *
 * На телефоне в одну строку они не укладываются: «Активность» рвалась на «активност» и «ь».
 * Узко — кольцо сверху, подписи во всю ширину; широко — рядом.
 */
@Composable
private fun RingsBlock(rings: ai.nova.core.health.ActivityRings.Rings, enabled: Boolean) {
    val goals = listOf(
        Triple(ai.nova.core.health.ActivityRings.STEPS_GOAL, rings.steps, MaterialTheme.colorScheme.primary),
        Triple(ai.nova.core.health.ActivityRings.ACTIVE_MINUTES_GOAL, rings.activeMinutes, MaterialTheme.colorScheme.tertiary),
        Triple(ai.nova.core.health.ActivityRings.CALORIES_GOAL, rings.calories, MaterialTheme.colorScheme.secondary),
    )
    BoxWithConstraints(Modifier.fillMaxWidth().padding(top = 14.dp)) {
        if (maxWidth < 340.dp) {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                ActivityRing(rings, enabled, goals)
                Spacer(Modifier.height(16.dp))
                RingLegend(rings, MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.tertiary, MaterialTheme.colorScheme.secondary)
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ActivityRing(rings, enabled, goals)
                Spacer(Modifier.width(18.dp))
                Column(Modifier.weight(1f)) {
                    RingLegend(rings, MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.tertiary, MaterialTheme.colorScheme.secondary)
                }
            }
        }
    }
}

/** Кольца трёх целей: шаги, минуты активности, калории — одна форма для любого расположения. */
@Composable
private fun ActivityRing(
    rings: ai.nova.core.health.ActivityRings.Rings,
    enabled: Boolean,
    goals: List<Triple<Int, Int, Color>>,
) {
    val track = MaterialTheme.colorScheme.outlineVariant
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
        Text(
            if (enabled) RuFormat.count(rings.steps, "шаг", "шага", "шагов") else "—",
            style = captionStyle(),
        )
    }
}

/** Подписи колец: точка, название и значение. Значение не переносится — название важнее. */
@Composable
private fun RingLegend(rings: ai.nova.core.health.ActivityRings.Rings, stepsColor: Color, minutesColor: Color, caloriesColor: Color) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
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

@Composable
private fun RingRow(title: String, value: String, color: Color) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).background(color, androidx.compose.foundation.shape.CircleShape))
        Spacer(Modifier.width(8.dp))
        Text(title, style = bodySecondaryStyle(), maxLines = 1, modifier = Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
    }
}

@Composable
private fun Metric(title: String, value: String) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = bodySecondaryStyle(), modifier = Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}

/** Карточка графика: заголовок, итог периода справа и содержимое — всегда в одном оформлении. */
@Composable
private fun ChartCard(title: String, value: String, content: @Composable ColumnScope.() -> Unit) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = groupColor(),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                Text(value, style = captionStyle(), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            content()
        }
    }
}

/** Подписи дней: на неделе — «пн, вт…», на месяце — числа; сегодня называем словом. */
private fun dayLabels(days: List<HealthDay>, today: LocalDate, numbers: Boolean): List<String> =
    days.map { day ->
        when {
            // Слово «сегодня» широкое: на неделе оно читается, в месяце — только мешало бы соседям.
            day.date == today && !numbers -> "сегодня"
            numbers -> day.date.dayOfMonth.toString()
            else -> WEEKDAYS[day.date.dayOfWeek.value - 1]
        }
    }

private val WEEKDAYS = listOf("пн", "вт", "ср", "чт", "пт", "сб", "вс")

/** Процент цели дня: больше 100 тоже показываем — видно, насколько цель перекрыта. */
private fun percentOfGoal(value: Int, goal: Int): String = "${value * 100 / goal.coerceAtLeast(1)}% цели"

/** Шаги по дням периода: столбики, линия цели и разбор выбранного дня под графиком. */
@Composable
private fun StepsCard(days: List<HealthDay>, selected: Int, today: LocalDate, onSelect: (Int) -> Unit) {
    val average = HealthDays.averageSteps(days)
    val inGoal = HealthDays.goalDays(days)
    ChartCard(
        title = "Шаги",
        value = if (average > 0) "в среднем ${RuFormat.count(average, "шаг", "шага", "шагов")}" else "нет данных",
    ) {
        BarChart(
            values = days.map { it.steps.toFloat() },
            labels = dayLabels(days, today, numbers = days.size > 7),
            selected = selected,
            goal = ai.nova.core.health.ActivityRings.STEPS_GOAL.toFloat(),
            goalLabel = "6 000",
            onSelect = onSelect,
            modifier = Modifier.padding(top = 10.dp),
        )
        days.getOrNull(selected)?.let { day -> StepsDayDetail(day, today) }
        // Итог периода: сколько прошёл всего и в скольких днях закрыта цель.
        val total = HealthDays.totalSteps(days)
        val summary = buildList {
            if (total > 0) add("Всего ${RuFormat.count(total, "шаг", "шага", "шагов")}")
            if (inGoal > 0) add("цель закрыта в ${RuFormat.count(inGoal, "день", "дня", "дней")} из ${days.size}")
        }
        if (summary.isNotEmpty()) {
            Text(
                summary.joinToString(" · ").replaceFirstChar { it.uppercase() },
                style = captionStyle(),
                modifier = Modifier.padding(top = 8.dp),
            )
        }
    }
}

/** Разбор одного дня: дата, процент цели и что из чего сложилось. */
@Composable
private fun StepsDayDetail(day: HealthDay, today: LocalDate) {
    val rings = day.rings
    Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            RuFormat.dateFull(day.date, today).replaceFirstChar { it.uppercase() },
            style = bodySecondaryStyle(),
            modifier = Modifier.weight(1f),
        )
        Pill(percentOfGoal(rings.steps, ai.nova.core.health.ActivityRings.STEPS_GOAL))
    }
    Row(Modifier.padding(top = 2.dp), verticalAlignment = Alignment.Bottom) {
        Text(if (rings.steps > 0) "${rings.steps}" else "—", style = amountStyle())
        if (rings.steps > 0) {
            Text(" шагов", style = bodySecondaryStyle(), modifier = Modifier.padding(start = 6.dp, bottom = 3.dp))
        }
    }
    Text(
        if (rings.steps > 0) {
            "${String.format(Locale("ru"), "%.1f", rings.distanceMeters / 1000.0)} км · " +
                "${rings.activeMinutes} мин активности · ${rings.calories} ккал"
        } else {
            "За этот день шагов не записано"
        },
        style = captionStyle(),
    )
}

/** Сон по ночам: короткие ночи подсвечиваются, чтобы их было видно без разглядывания цифр. */
@Composable
private fun SleepCard(days: List<HealthDay>, selected: Int, today: LocalDate, onSelect: (Int) -> Unit) {
    val primary = MaterialTheme.colorScheme.primary
    val shortColor = MaterialTheme.colorScheme.error
    val average = HealthDays.averageSleep(days)
    val goodNights = days.count { (it.sleepHours ?: 0.0) >= GOOD_SLEEP_HOURS }
    ChartCard(
        title = "Сон",
        value = average?.let { "в среднем ${fmt(it)} ч" } ?: "нет данных",
    ) {
        BarChart(
            values = days.map { (it.sleepHours ?: 0.0).toFloat() },
            labels = dayLabels(days, today, numbers = days.size > 7),
            selected = selected,
            goal = SLEEP_GOAL_HOURS,
            goalLabel = "8 ч",
            colors = days.map { day -> if ((day.sleepHours ?: 0.0) < SHORT_SLEEP_HOURS) shortColor else primary },
            onSelect = onSelect,
            modifier = Modifier.padding(top = 10.dp),
        )
        days.getOrNull(selected)?.let { day -> SleepDayDetail(day, today, goodNights, days.size) }
    }
}

/** Спокойный пульс в покое: ниже — норма, выше — повод присмотреться. */
private val RESTING_PULSE = 60..90

private const val SHORT_SLEEP_HOURS = 6.0
private const val GOOD_SLEEP_HOURS = 7.0
private const val SLEEP_GOAL_HOURS = 8f

@Composable
private fun SleepDayDetail(day: HealthDay, today: LocalDate, goodNights: Int, days: Int) {
    val hours = day.sleepHours
    val quality = when {
        hours == null -> "нет записи"
        hours < SHORT_SLEEP_HOURS -> "мало"
        hours < GOOD_SLEEP_HOURS -> "недосып"
        hours <= SLEEP_GOAL_HOURS + 1 -> "норма"
        else -> "много"
    }
    val qualityColor = when (quality) {
        "мало", "недосып" -> MaterialTheme.colorScheme.error
        "норма" -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            RuFormat.dateFull(day.date, today).replaceFirstChar { it.uppercase() },
            style = bodySecondaryStyle(),
            modifier = Modifier.weight(1f),
        )
        Pill(quality, color = qualityColor)
    }
    Row(Modifier.padding(top = 2.dp), verticalAlignment = Alignment.Bottom) {
        Text(hours?.let { fmt(it) } ?: "—", style = amountStyle())
        if (hours != null) {
            Text(" ч", style = bodySecondaryStyle(), modifier = Modifier.padding(start = 6.dp, bottom = 3.dp))
        }
    }
    Text(
        if (hours == null) "Сон за эту ночь не записан" else "Ночей от 7 часов: $goodNights из $days",
        style = captionStyle(),
    )
}

/** Пульс по дням: лента с точками. Пропуски в данных линию рвут — это честнее интерполяции. */
@Composable
private fun PulseCard(days: List<HealthDay>, selected: Int, today: LocalDate, onSelect: (Int) -> Unit) {
    val pulses = days.mapNotNull { it.pulse }
    ChartCard(
        title = "Пульс",
        value = if (pulses.isEmpty()) "нет данных" else "в среднем ${pulses.average().toInt()} уд/мин",
    ) {
        LineChart(
            values = days.map { it.pulse?.toFloat() },
            labels = dayLabels(days, today, numbers = days.size > 7),
            selected = selected,
            onSelect = onSelect,
            modifier = Modifier.padding(top = 10.dp),
        )
        days.getOrNull(selected)?.let { day ->
            Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    RuFormat.dateFull(day.date, today).replaceFirstChar { it.uppercase() },
                    style = bodySecondaryStyle(),
                    modifier = Modifier.weight(1f),
                )
                day.pulse?.let { Pill(if (it in RESTING_PULSE) "норма" else "выше нормы") }
            }
            Row(Modifier.padding(top = 2.dp), verticalAlignment = Alignment.Bottom) {
                Text(day.pulse?.toString() ?: "—", style = amountStyle())
                if (day.pulse != null) {
                    Text(" уд/мин", style = bodySecondaryStyle(), modifier = Modifier.padding(start = 6.dp, bottom = 3.dp))
                }
            }
            Text(
                if (day.pulse == null) {
                    "Пульс за этот день не записан"
                } else {
                    "Средний за период — ${pulses.average().toInt()} уд/мин"
                },
                style = captionStyle(),
            )
        }
    }
}

/** Карточка одного дня: кольца за этот день и его показатели. Нужна для режима «Вчера». */
@Composable
private fun DayCard(day: HealthDay, today: LocalDate, title: String, enabled: Boolean) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = groupColor(),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
    ) {
        Column(Modifier.padding(18.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            if (!day.hasData) {
                Text(
                    "За этот день данных нет: включите шаги и сон в Health Connect или часах, " +
                        "или скажите «спала 7 часов», «прошёл 4 000 шагов».",
                    style = captionStyle(),
                    modifier = Modifier.padding(top = 8.dp),
                )
                return@Column
            }
            RingsBlock(day.rings, enabled)
            Column(Modifier.padding(top = 16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Metric("Сон", day.sleepHours?.let { "${fmt(it)} ч" } ?: "—")
                Metric("Пульс", day.pulse?.let { "$it уд/мин" } ?: "—")
            }
        }
    }
}

private fun fmt(x: Double): String = if (x % 1.0 == 0.0) x.toLong().toString() else String.format(Locale("ru"), "%.1f", x)

