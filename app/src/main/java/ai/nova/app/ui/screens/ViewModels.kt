package ai.nova.app.ui.screens

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import ai.nova.app.AppContainer
import ai.nova.core.ai.AIProviderFactory
import ai.nova.core.ai.AIProviderType
import ai.nova.core.model.ConversationMessage
import ai.nova.core.model.Expense
import ai.nova.core.model.NoteKind
import ai.nova.core.model.Recurrence
import ai.nova.core.model.Reminder
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import java.time.LocalDate
import java.time.MonthDay
import java.time.ZoneId
import java.time.temporal.ChronoUnit

private val started = SharingStarted.WhileSubscribed(5_000)

/** Сколько напоминаний уже наступило и требует внимания. Будущие и служебные сюда не попадают. */
internal fun dueReminderCount(reminders: List<Reminder>, now: java.time.Instant): Int =
    reminders.count { it.active && !it.isRoutineSchedule && !it.triggerAt.isAfter(now) }

/** Ближайшие дни рождения из напоминаний или контактов/календаря, сгруппированные по дате. */
data class BirthdayGroup(val date: LocalDate, val names: List<String>) {
    fun daysUntil(today: LocalDate): Long = ChronoUnit.DAYS.between(today, date)
}

data class HomeSummary(
    val notes: Int = 0,
    val ideas: Int = 0,
    val activeTasks: Int = 0,
    val overdueTasks: Int = 0,
    val todayExpensesMinor: Long = 0,
    val monthExpensesMinor: Long = 0,
    val activeReminders: Int = 0,
    /** Напоминания, срок которых уже наступил: именно они зажигают точку на колокольчике. */
    val dueReminders: Int = 0,
    val memories: Int = 0,
    /** Последние траты — для премиальной ленты на главной. */
    val recentExpenses: List<Expense> = emptyList(),
)

class HomeViewModel(val c: AppContainer) : ViewModel() {
    val voice = c.voice.state
    val lastReply = c.voice.lastReply
    /** Ответ по мере генерации: чат печатает его на глазах. */
    val draft = c.voice.draft
    val online = c.network.online
    val auth = c.auth.state
    val sync = c.syncEngine.status
    val settings = c.settings.settings

    val history: StateFlow<List<ConversationMessage>> = c.store.conversations.observeRecent(12)
        .map { it.reversed() }
        .stateIn(viewModelScope, started, emptyList())

    /** Вся недавняя переписка — для полноэкранного чата. */
    val fullHistory: StateFlow<List<ConversationMessage>> = c.store.conversations.observeRecent(200)
        .map { it.reversed() }
        .stateIn(viewModelScope, started, emptyList())

    val summary: StateFlow<HomeSummary> = combine(
        c.store.notes.observe(null), c.store.tasks.observe(), c.store.expenses.observe(), c.store.reminders.observe(), c.store.memories.observe(),
    ) { notes, tasks, expenses, reminders, memories ->
        val today = c.time.today()
        val now = c.time.zonedNow().toLocalTime()
        val nowInstant = c.time.now()
        HomeSummary(
            notes = notes.count { it.kind == NoteKind.NOTE },
            ideas = notes.count { it.kind == NoteKind.IDEA },
            activeTasks = tasks.count { !it.done },
            overdueTasks = tasks.count { it.isOverdue(today, now) },
            todayExpensesMinor = expenses.filter { it.occurredOn == today && it.currency == "RUB" }.sumOf { it.amountMinor },
            monthExpensesMinor = expenses.filter { it.occurredOn.withDayOfMonth(1) == today.withDayOfMonth(1) && it.currency == "RUB" }.sumOf { it.amountMinor },
            // Сценарии по расписанию живут в напоминаниях, но напоминаниями не считаются.
            activeReminders = reminders.count { it.active && !it.isRoutineSchedule },
            dueReminders = dueReminderCount(reminders, nowInstant),
            memories = memories.size,
            recentExpenses = expenses.sortedWith(compareByDescending<Expense> { it.occurredOn }.thenByDescending { it.createdAt }).take(3),
        )
    }.stateIn(viewModelScope, started, HomeSummary())

    /**
     * Дни рождения по датам: годовые напоминания «День рождения …» и контакты/календарь.
     * Отдельный поток, потому что контакты читаются не из базы и нужны только для одной карточки.
     */
    val birthdayGroups: StateFlow<List<BirthdayGroup>> = combine(
        c.store.reminders.observe(),
        flow { emit(c.contactBirthdaysCached()) },
    ) { reminders, contacts ->
        val today = LocalDate.now(ZoneId.systemDefault())
        val own = reminders.mapNotNull { r ->
            val rule = r.recurrence ?: return@mapNotNull null
            if (!r.active || rule.frequency != Recurrence.Frequency.YEARLY) return@mapNotNull null
            if (!r.text.startsWith("День рождения")) return@mapNotNull null
            val name = r.text.removePrefix("День рождения").substringBefore(" — ").trim()
            val month = rule.month ?: return@mapNotNull null
            val day = rule.dayOfMonth ?: return@mapNotNull null
            name.takeIf { it.isNotBlank() }?.let { it to MonthDay.of(month, day) }
        }
        (own + contacts)
            .distinctBy { it.first.lowercase() }
            .mapNotNull { (name, md) ->
                val date = runCatching {
                    val thisYear = md.atYear(today.year)
                    if (thisYear.isBefore(today)) md.atYear(today.year + 1) else thisYear
                }.getOrNull() ?: return@mapNotNull null
                name to date
            }
            .groupBy { it.second }
            .map { (date, people) -> BirthdayGroup(date, people.map { it.first }.distinct().sorted()) }
            .sortedBy { it.date }
    }.stateIn(viewModelScope, started, emptyList())

    fun aiConfigured(): Boolean = c.aiConfigured()
    fun cloudActive(): Boolean = c.cloudActive()
    fun listen() = c.voice.startListening()
    fun stop() = c.voice.stop()
    fun send(text: String) = c.voice.submitText(text)
    fun confirm(yes: Boolean) = c.voice.confirm(yes)
    fun clearError() = c.voice.clearError()
}

/** Проверка подключения к конкретному AI-провайдеру коротким запросом. */
suspend fun testAiConnection(c: AppContainer, type: AIProviderType): Result<String> = runCatching {
    val cfg = c.aiConfig(type)
    // Цепочка из одного провайдера — с теми же повторами при кратковременных сбоях, что и в работе.
    val provider = ai.nova.core.ai.AIProviderFactory.createChain(c.http, listOf(cfg))
    ai.nova.core.assistant.AIDiagnostics.check(provider, c.settings.settings.value.assistantName, java.time.Instant.now(), java.time.ZoneId.systemDefault())
}
