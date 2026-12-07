package ai.nova.desktop.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import ai.nova.core.assistant.RuFormat
import ai.nova.core.health.HabitEntry
import ai.nova.core.health.HealthTransfer
import ai.nova.core.qr.QrCodes
import ai.nova.core.health.Vitals
import ai.nova.desktop.DesktopContainer
import java.time.Instant
import java.time.LocalDate
import java.util.Locale

/**
 * «Здоровье» на компьютере: то, что собрал телефон и часы.
 *
 * Данные приходят двумя путями — зашифрованной синхронизацией аккаунта и прямой передачей
 * по домашней сети (код показан справа). Компьютер их хранит у себя, поэтому графики
 * открываются и без интернета.
 */
@Composable
fun HealthScreen(c: DesktopContainer, receiverCode: String?, lastReceived: String?, receiverError: String? = null) {
    val p = palette
    var tick by remember { mutableIntStateOf(0) }
    var entries by remember { mutableStateOf<List<HabitEntry>>(emptyList()) }
    val settingsState by c.settings.state.collectAsState()
    var syncOn by remember { mutableStateOf(settingsState.healthShare) }
    var code by remember { mutableStateOf(receiverCode) }

    LaunchedEffect(tick) {
        val from = Instant.now().minusSeconds(30L * 24 * 3600)
        entries = c.store.habits.since(from)
    }

    val today = LocalDate.now()
    val dayStart = today.atStartOfDay(java.time.ZoneId.systemDefault()).toInstant()
    val todayEntries = entries.filter { it.at >= dayStart }
    val stepsToday = todayEntries.filter { it.kind == Vitals.STEPS }.sumOf { it.amount }.toInt()
    val sleepLast = todayEntries.lastOrNull { it.kind == Vitals.SLEEP }?.amount
    val pulseLast = entries.lastOrNull { it.kind == Vitals.PULSE }?.amount
    val weightLast = entries.lastOrNull { it.kind == Vitals.WEIGHT }?.amount
    val bpLast = entries.lastOrNull { it.kind == Vitals.BP }?.name?.substringBefore(',')

    Page {
        LazyColumn(contentPadding = PaddingValues(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            item {
                PageHeader("Здоровье", "Шаги, сон и пульс с телефона и часов") {
                    GhostButton("Обновить", { tick++ })
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    StatCard(
                        "Шаги сегодня",
                        if (stepsToday > 0) RuFormat.count(stepsToday, "шаг", "шага", "шагов") else "—",
                        Modifier.weight(1f),
                        if (stepsToday > 0) "цель 10 000" to p.muted else null,
                    )
                    StatCard("Сон", sleepLast?.let { "${fmt(it)} ч" } ?: "—", Modifier.weight(1f), null)
                    StatCard("Пульс", pulseLast?.let { "${it.toInt()} уд/мин" } ?: "—", Modifier.weight(1f), null)
                    StatCard("Вес", weightLast?.let { "${fmt(it)} кг" } ?: "—", Modifier.weight(1f), null)
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Box(Modifier.weight(1f)) {
                        Panel {
                            SectionLabel("Сегодня")
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(110.dp), contentAlignment = Alignment.Center) {
                                    val goal = 10_000f
                                    val progress = (stepsToday / goal).coerceIn(0f, 1f)
                                    Canvas(Modifier.size(110.dp)) {
                                        val stroke = 10.dp.toPx()
                                        drawArc(
                                            color = p.outline, startAngle = -90f, sweepAngle = 360f, useCenter = false,
                                            style = Stroke(width = stroke),
                                            topLeft = Offset(stroke / 2, stroke / 2),
                                            size = Size(size.width - stroke, size.height - stroke),
                                        )
                                        if (progress > 0f) {
                                            drawArc(
                                                color = p.accent, startAngle = -90f, sweepAngle = 360f * progress, useCenter = false,
                                                style = Stroke(width = stroke, cap = StrokeCap.Round),
                                                topLeft = Offset(stroke / 2, stroke / 2),
                                                size = Size(size.width - stroke, size.height - stroke),
                                            )
                                        }
                                    }
                                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                        Text("$stepsToday", style = MaterialTheme.typography.titleLarge)
                                        Text("шагов", style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                                Column(Modifier.weight(1f).padding(start = 18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    MetricLine("Сон", sleepLast?.let { "${fmt(it)} ч" } ?: "—")
                                    MetricLine("Пульс", pulseLast?.let { "${it.toInt()} уд/мин" } ?: "—")
                                    MetricLine("Давление", bpLast?.replace("/", " на ") ?: "—")
                                    MetricLine("Вес", weightLast?.let { "${fmt(it)} кг" } ?: "—")
                                }
                            }
                        }
                    }
                    Box(Modifier.weight(1f)) {
                        Panel {
                            SectionLabel("С телефона")
                            ToggleRow(
                                "Передавать по аккаунту",
                                "Синхронизация возит здоровье зашифрованным: компьютер видит цифры, сервер — нет",
                                syncOn,
                            ) { on ->
                                syncOn = on
                                c.settings.update { it.copy(healthShare = on) }
                            }
                            Divider(Modifier.padding(vertical = 10.dp))
                            Text("Передача по Wi-Fi", style = MaterialTheme.typography.titleSmall)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    if (code != null) "Код для телефона: $code" else "Приём выключен",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = p.accent,
                                    modifier = Modifier.padding(top = 4.dp).weight(1f),
                                )
                                TextButton(onClick = { code = c.renewHealthCode() }) { Text("Новый код") }
                            }
                            // Тот же код в виде QR: на телефоне достаточно навести камеру, набирать цифры не нужно.
                            code?.let { qr -> HealthPairingQr(qr) }
                            Text(
                                "Телефон запоминает код один раз: дальше он отправляет здоровье сам, как только оказывается " +
                                    "в одной сети Wi-Fi с этим компьютером. «Новый код» отвяжет старые телефоны.",
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.padding(top = 6.dp),
                            )
                            lastReceived?.let {
                                Text(it, style = MaterialTheme.typography.labelMedium, color = p.muted, modifier = Modifier.padding(top = 8.dp))
                            }
                            receiverError?.let {
                                Text(it, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 8.dp))
                            }
                        }
                    }
                }
            }
            val charts = charts(entries, c)
            if (charts.isEmpty()) {
                item {
                    Panel {
                        Text("Пока нет данных", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "Включите шаги в «Нова» на телефоне («Настройки → Ещё → Здоровье») или наденьте часы — " +
                                "цифры придут сюда сами.",
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                    }
                }
            } else {
                items(charts.size) { index ->
                    val chart = charts[index]
                    Panel {
                        Row {
                            Text(chart.title, style = MaterialTheme.typography.titleMedium)
                            Box(Modifier.width(10.dp))
                            Text(chart.value, style = MaterialTheme.typography.titleMedium, color = p.accent)
                        }
                        Chart(chart, p.accent, p.outline)
                    }
                }
            }
            item {
                Text(
                    "Скажите на телефоне: «давление 120 на 80», «вес 68», «спала 7 часов» — значения появятся здесь.",
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
    }
}

@Composable
private fun MetricLine(title: String, value: String) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}

private data class DesktopChart(val title: String, val value: String, val series: List<Pair<Instant, Double>>, val bars: Boolean = false)

private fun charts(entries: List<HabitEntry>, c: DesktopContainer): List<DesktopChart> {
    val zone = java.time.ZoneId.systemDefault()
    fun of(kind: String) = entries.filter { it.kind == kind }
    val steps = of(Vitals.STEPS).groupBy { LocalDate.ofInstant(it.at, zone) }
        .map { (d, list) -> d.atStartOfDay(zone).toInstant() to list.sumOf { it.amount } }
        .sortedBy { it.first }
    val sleep = of(Vitals.SLEEP).map { it.at to it.amount }.sortedBy { it.first }
    val pulse = of(Vitals.PULSE).map { it.at to it.amount }.sortedBy { it.first }
    val result = mutableListOf<DesktopChart>()
    if (steps.size >= 2) result += DesktopChart("Шаги", "всего ${steps.sumOf { it.second }.toInt()}", steps, bars = true)
    if (sleep.size >= 2) {
        val avg = Math.round(sleep.map { it.second }.average() * 10) / 10.0
        result += DesktopChart("Сон", "в среднем ${fmt(avg)} ч", sleep)
    }
    if (pulse.size >= 2) result += DesktopChart("Пульс", "последний ${pulse.last().second.toInt()} уд/мин", pulse)
    return result
}

@Composable
private fun Chart(chart: DesktopChart, accent: androidx.compose.ui.graphics.Color, grid: androidx.compose.ui.graphics.Color) {
    val series = chart.series
    val minX = series.minOf { it.first.toEpochMilli() }.toFloat()
    val maxX = series.maxOf { it.first.toEpochMilli() }.toFloat().let { if (it == minX) minX + 1 else it }
    val maxY = series.maxOf { it.second }.toFloat().coerceAtLeast(1f)
    Canvas(Modifier.fillMaxWidth().height(120.dp).padding(top = 12.dp)) {
        for (i in 0..2) {
            val y = size.height * i / 2f
            drawLine(grid, Offset(0f, y), Offset(size.width, y), strokeWidth = 1f)
        }
        if (chart.bars) {
            val gap = 4f
            val width = ((size.width - gap * (series.size - 1)) / series.size).coerceAtLeast(1f)
            series.forEachIndexed { i, p ->
                val h = (p.second.toFloat() / maxY) * size.height
                drawRect(accent, Offset(i * (width + gap), size.height - h), Size(width, h))
            }
        } else {
            val path = Path()
            series.forEachIndexed { i, p ->
                val x = (p.first.toEpochMilli() - minX) / (maxX - minX) * size.width
                val y = size.height - (p.second.toFloat() / maxY) * size.height
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            drawPath(path, accent, style = Stroke(width = 4f))
            series.forEach { p ->
                val x = (p.first.toEpochMilli() - minX) / (maxX - minX) * size.width
                val y = size.height - (p.second.toFloat() / maxY) * size.height
                drawCircle(accent, radius = 4f, center = Offset(x, y))
            }
        }
    }
}

private fun fmt(x: Double): String = if (x % 1.0 == 0.0) x.toLong().toString() else String.format(Locale("ru"), "%.1f", x)

/** QR с кодом приёма здоровья: телефон наводит камеру — и передача уже настроена. */
@Composable
private fun HealthPairingQr(code: String) {
    val p = palette
    val qr = remember(code) { QrCodes.encode(HealthTransfer.qrText(code)) }
    Row(
        Modifier.padding(top = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // Белое поле вокруг кода обязательно: на тёмной теме камера иначе не находит границы.
        Box(
            Modifier.size(132.dp).clip(RoundedCornerShape(12.dp)).background(Color.White).padding(8.dp),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(Modifier.size(116.dp)) {
                val module = size.minDimension / qr.size
                for (y in 0 until qr.size) for (x in 0 until qr.size) {
                    if (!qr.isDark(x, y)) continue
                    drawRect(Color.Black, topLeft = Offset(x * module, y * module), size = Size(module + 0.5f, module + 0.5f))
                }
            }
        }
        Text(
            "На телефоне: «Настройки → Ещё → Здоровье → QR-код» — и камера сама подставит код.",
            style = MaterialTheme.typography.bodySmall.copy(color = p.muted),
            textAlign = TextAlign.Start,
            modifier = Modifier.width(220.dp),
        )
    }
}
