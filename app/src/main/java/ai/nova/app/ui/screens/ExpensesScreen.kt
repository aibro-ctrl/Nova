package ai.nova.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Payments
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ai.nova.app.AppContainer
import ai.nova.app.ui.components.ActionRow
import ai.nova.app.ui.components.ConfirmDialog
import ai.nova.app.ui.components.EditorSheet
import ai.nova.app.ui.components.EmptyState
import ai.nova.app.ui.components.Group
import ai.nova.app.ui.components.GroupDivider
import ai.nova.app.ui.components.NovaFab
import ai.nova.app.ui.components.NovaField
import ai.nova.app.ui.components.NovaScreen
import ai.nova.app.ui.components.Pills
import ai.nova.app.ui.components.PrimaryButton
import ai.nova.app.ui.components.RowItem
import ai.nova.app.ui.components.SecondaryButton
import ai.nova.app.ui.components.SectionLabel
import ai.nova.core.assistant.RuFormat
import ai.nova.core.finance.ExpenseAnalytics
import ai.nova.core.finance.ExpenseReport
import ai.nova.core.finance.PeriodPreset
import ai.nova.core.model.Expense
import ai.nova.core.nlp.ExpenseCategories
import ai.nova.core.nlp.Money
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import ai.nova.ui.shared.BarChart
import ai.nova.app.ui.components.bodySecondaryStyle
import ai.nova.app.ui.theme.LocalNovaDecor
import ai.nova.app.ui.theme.NovaSpace
import ai.nova.app.ui.theme.amountStyle
import ai.nova.app.ui.theme.amberColor
import ai.nova.app.ui.theme.categoryColors
import ai.nova.app.ui.theme.luminanceIsLight

/** На тёмной теме оттенки чуть светлее: иначе цвет доли пропадает на тёмном фоне. */
@Composable
private fun categoryShade(color: Color): Color =
    if (MaterialTheme.colorScheme.background.luminanceIsLight()) color else androidx.compose.ui.graphics.lerp(color, Color.White, 0.3f)

private val presets = listOf(
    PeriodPreset.TODAY to "Сегодня", PeriodPreset.LAST_7_DAYS to "7 дней", PeriodPreset.THIS_MONTH to "Месяц",
    PeriodPreset.LAST_MONTH to "Прошлый", PeriodPreset.THIS_YEAR to "Год", PeriodPreset.ALL to "Всё",
)

@Composable
fun ExpensesScreen(c: AppContainer, openActions: () -> Unit = {}) {
    val all by remember { c.store.expenses.observe() }.collectAsStateWithLifecycle(emptyList())
    val settings by c.settings.settings.collectAsStateWithLifecycle()
    val name = settings.assistantName
    var presetIndex by rememberSaveable { mutableIntStateOf(2) }
    var adding by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<Expense?>(null) }
    val scope = rememberCoroutineScope()
    val today = c.time.today()
    val range = ExpenseAnalytics.range(presets[presetIndex].first, today)
    val report = ExpenseAnalytics.report(all, range)
    val previousReport = previousReport(all, presets[presetIndex].first, today)
    // «За текущий день» нужно видеть при любом выбранном периоде: это самая частая цифра.
    val todayMinor = all.filter { it.occurredOn == today && it.currency == report.currency }.sumOf { it.amountMinor }

    NovaScreen(
        title = "Расходы",
        actions = {
            IconButton(onClick = openActions) {
                Icon(Icons.Rounded.NotificationsActive, contentDescription = "Траты из уведомлений банков")
            }
        },
        fab = { NovaFab(Icons.Rounded.Add, "Добавить расход") { adding = true } },
    ) {
        item(key = "total") {
            Column(Modifier.fillMaxWidth().padding(horizontal = NovaSpace.screen)) {
                Text(
                    range.label.replaceFirstChar { it.uppercase() },
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                // Сумма — главное число экрана: крупно, но без декоративной «финансовой» графики.
                Text(Money.format(report.totalMinor, report.currency), style = amountStyle(), modifier = Modifier.padding(top = NovaSpace.xs))
                Text(
                    ExpenseAnalytics.plural(report.count, "операция", "операции", "операций") +
                        report.otherCurrencies.entries.joinToString("") { (cur, sum) -> " · + ${Money.format(sum, cur)}" },
                    style = bodySecondaryStyle(),
                )
                if (presets[presetIndex].first != PeriodPreset.TODAY && todayMinor > 0) {
                    Text(
                        "Сегодня ${Money.format(todayMinor, report.currency)}",
                        style = MaterialTheme.typography.labelLarge,
                        color = amberColor(),
                        modifier = Modifier.padding(top = NovaSpace.xs),
                    )
                }
            }
        }
        item(key = "periods") { Pills(presets.map { it.second }, presetIndex, { presetIndex = it }, Modifier.padding(vertical = NovaSpace.l)) }
        if (report.totalMinor > 0) {
            item(key = "analytics") { ExpenseAnalyticsCard(report, previousReport) }
        }
        if (report.byCategory.isNotEmpty() && report.totalMinor > 0) {
            val colors = categoryColors(report.byCategory.map { it.category })
            item(key = "bar") {
                // Одна полоса из долей категорий — компактнее десятка отдельных индикаторов.
                // Между долями тонкий просвет: даже похожие оттенки видны как разные категории.
                Row(Modifier.fillMaxWidth().padding(horizontal = NovaSpace.screen).height(12.dp)) {
                    report.byCategory.forEachIndexed { i, cat ->
                        val w = cat.amountMinor.toFloat() / report.totalMinor
                        if (w > 0f) Box(
                            Modifier.weight(w).fillMaxHeight()
                                .padding(end = if (i == report.byCategory.lastIndex) 0.dp else 2.dp)
                                .clip(RoundedCornerShape(3.dp))
                                .background(categoryShade(colors.getValue(cat.category))),
                        )
                    }
                }
            }
            item(key = "cats") {
                Group(Modifier.padding(top = NovaSpace.l)) {
                    report.byCategory.forEachIndexed { i, cat ->
                        if (i > 0) GroupDivider(inset = 44.dp)
                        val share = (cat.amountMinor * 100 / report.totalMinor).toInt()
                        RowItem(
                            title = cat.category,
                            leading = { Box(Modifier.size(12.dp).clip(CircleShape).background(categoryShade(colors.getValue(cat.category)))) },
                            trailing = {
                                Column(horizontalAlignment = Alignment.End) {
                                    Text(Money.format(cat.amountMinor, report.currency), style = MaterialTheme.typography.bodyLarge)
                                    Text("$share%", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            },
                        )
                    }
                }
            }
        }
        if (report.items.isEmpty()) {
            item(key = "empty") { EmptyState(Icons.Rounded.Payments, "Расходов за период нет", "Скажите: «$name, расход 500 рублей на продукты»") }
        } else {
            report.items.groupBy { it.occurredOn }.toSortedMap(compareByDescending<LocalDate> { it }).forEach { (day, items) ->
                item(key = "day-$day") {
                    SectionLabel(RuFormat.date(day, today), trailing = {
                        Text(Money.format(items.filter { it.currency == report.currency }.sumOf { it.amountMinor }, report.currency),
                            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    })
                }
                item(key = "items-$day") {
                    Group {
                        items.forEachIndexed { i, e ->
                            if (i > 0) GroupDivider()
                            val category = ExpenseCategories.normalize(e.category, e.description)
                            RowItem(
                                title = e.description.ifBlank { category },
                                subtitle = if (e.description.isNotBlank()) category else null,
                                onClick = { editing = e },
                                trailing = { Text(Money.format(e.amountMinor, e.currency), style = MaterialTheme.typography.bodyLarge) },
                            )
                        }
                    }
                }
            }
        }
    }

    if (adding) {
        ExpenseEditor(today, null, onDismiss = { adding = false }, onSave = { amount, category, description, date ->
            scope.launch { c.expenses.create(Money.toMinor(amount), "RUB", category, description, date) }
            adding = false
        }, onDelete = {})
    }
    editing?.let { e ->
        ExpenseEditor(today, e, onDismiss = { editing = null }, onSave = { amount, category, description, date ->
            scope.launch { c.expenses.update(e.copy(amountMinor = Money.toMinor(amount), category = category, description = description, occurredOn = date)) }
            editing = null
        }, onDelete = { scope.launch { c.expenses.delete(e.id) }; editing = null })
    }
}

@Composable
private fun ExpenseEditor(
    today: LocalDate,
    initial: Expense?,
    onDismiss: () -> Unit,
    onSave: (Double, String, String, LocalDate) -> Unit,
    onDelete: () -> Unit,
) {
    var amount by rememberSaveable { mutableStateOf(initial?.let { (it.amountMinor / 100.0).let { v -> if (v % 1.0 == 0.0) v.toLong().toString() else v.toString() } }.orEmpty()) }
    var description by rememberSaveable { mutableStateOf(initial?.description.orEmpty()) }
    var category by rememberSaveable {
        mutableStateOf(initial?.let { ExpenseCategories.normalize(it.category, it.description) }.orEmpty())
    }
    var dayOffset by rememberSaveable { mutableIntStateOf(0) }
    var askDelete by remember { mutableStateOf(false) }
    val value = amount.replace(',', '.').replace(" ", "").toDoubleOrNull()
    val categories = listOf("Авто") + ExpenseCategories.all
    EditorSheet(if (initial == null) "Новый расход" else "Расход", onDismiss) {
        NovaField(amount, { amount = it }, "Сумма, ₽", placeholder = "512", keyboardType = KeyboardType.Decimal)
        NovaField(description, { description = it }, "На что", placeholder = "Например: Пятёрочка, Магнит")
        Text("Категория", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Pills(categories, if (category.isBlank()) 0 else categories.indexOf(category).coerceAtLeast(0), { i -> category = if (i == 0) "" else categories[i] })
        if (initial == null) {
            Pills(listOf("Сегодня", "Вчера", "Позавчера"), dayOffset, { dayOffset = it })
        }
        Spacer(Modifier.height(4.dp))
        val save = {
            val cat = category.ifBlank { ExpenseCategories.categorize(description) }
            onSave(value ?: 0.0, cat, description.trim(), initial?.occurredOn ?: today.minusDays(dayOffset.toLong()))
        }
        if (initial == null) {
            // Кнопка сразу называет сумму: видно, что именно запишется. Сумма бывает длинной — только во всю ширину.
            val label = value?.takeIf { it > 0 }?.let { "Записать ${Money.format(Money.toMinor(it), "RUB")}" } ?: "Записать"
            PrimaryButton(label, { save() }, modifier = Modifier.fillMaxWidth(), enabled = value != null && value > 0)
        } else {
            ActionRow {
                SecondaryButton("Удалить", { askDelete = true }, modifier = Modifier.weight(1f), danger = true)
                PrimaryButton("Сохранить", { save() }, modifier = Modifier.weight(1f), enabled = value != null && value > 0)
            }
        }
    }
    if (askDelete && initial != null) ConfirmDialog("Удалить расход?", "${Money.format(initial.amountMinor, initial.currency)} — ${initial.category}", "Удалить",
        onConfirm = onDelete, onDismiss = { askDelete = false })
}



/** Предыдущий такой же период — только там, где сравнение честное и понятное. */
private fun previousReport(expenses: List<Expense>, preset: PeriodPreset, today: LocalDate): ExpenseReport? {
    val previous = when (preset) {
        PeriodPreset.THIS_MONTH -> PeriodPreset.LAST_MONTH
        PeriodPreset.LAST_MONTH -> null
        PeriodPreset.THIS_YEAR -> null
        PeriodPreset.LAST_7_DAYS -> {
            val end = today.minusDays(7)
            return ExpenseAnalytics.report(expenses, ExpenseAnalytics.customRange(end.minusDays(6), end))
        }
        PeriodPreset.THIS_WEEK -> {
            val end = today.minusWeeks(1)
            return ExpenseAnalytics.report(expenses, ExpenseAnalytics.customRange(end.with(java.time.DayOfWeek.MONDAY), end))
        }
        else -> null
    } ?: return null
    return ExpenseAnalytics.report(expenses, ExpenseAnalytics.range(previous, today))
}

/** Карточка аналитики: сумма, сравнение и плавный график по дням. */
@Composable
private fun ExpenseAnalyticsCard(report: ExpenseReport, previous: ExpenseReport?) {
    val decor = LocalNovaDecor.current
    val days = run {
        val total = ChronoUnit.DAYS.between(report.range.from, report.range.to).toInt() + 1
        (0 until total.coerceAtMost(14)).map { i -> report.range.to.minusDays((total.coerceAtMost(14) - 1 - i).toLong()) }
    }
    val values = days.map { day -> report.items.filter { it.occurredOn == day }.sumOf { it.amountMinor }.toFloat() / 100f }
    val labels = days.map { DateTimeFormatter.ofPattern("d").format(it) }
    val delta = previous?.let { p ->
        if (p.totalMinor <= 0) null else ((report.totalMinor - p.totalMinor) * 100.0 / p.totalMinor).toInt()
    }
    Surface(
        shape = androidx.compose.foundation.shape.RoundedCornerShape(ai.nova.app.ui.theme.NovaRadius.card),
        color = decor.glass,
        border = androidx.compose.foundation.BorderStroke(1.dp, decor.glassBorder),
        modifier = Modifier.fillMaxWidth().padding(horizontal = NovaSpace.screen),
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Динамика расходов", style = MaterialTheme.typography.titleSmall)
                    Text("Последние ${days.size} дн. · ${report.currency}", style = bodySecondaryStyle())
                }
                delta?.let {
                    val up = it >= 0
                    Text(
                        (if (up) "↑ " else "↓ ") + kotlin.math.abs(it) + "%",
                        style = MaterialTheme.typography.labelLarge,
                        color = if (up) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.tertiary,
                    )
                }
            }
            BarChart(
                values = values,
                labels = labels,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(top = 10.dp),
            )
            Text(
                "Средний день: " + Money.format((report.totalMinor / days.size.coerceAtLeast(1)), report.currency),
                style = bodySecondaryStyle(),
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}
