package ai.nova.core.model

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime

/** Тип записи памяти ассистента. Используется в поиске, контексте AI и UI. */
enum class RecordType(val wire: String, val titleRu: String) {
    NOTE("note", "Заметка"),
    IDEA("idea", "Идея"),
    EXPENSE("expense", "Расход"),
    TASK("task", "Задача"),
    REMINDER("reminder", "Напоминание"),
    MEMORY("memory", "Память");

    companion object {
        fun fromWire(value: String?): RecordType? = entries.firstOrNull { it.wire == value?.lowercase() }
    }
}

enum class NoteKind(val wire: String) {
    NOTE("note"), IDEA("idea");

    val recordType: RecordType get() = if (this == IDEA) RecordType.IDEA else RecordType.NOTE

    companion object {
        fun fromWire(value: String?): NoteKind = if (value?.lowercase() == "idea") IDEA else NOTE
    }
}

data class Note(
    val id: String,
    val kind: NoteKind,
    val title: String,
    val content: String,
    val tags: List<String> = emptyList(),
    val pinned: Boolean = false,
    val createdAt: Instant,
    val updatedAt: Instant,
)

/** Расход. [amountMinor] — сумма в минимальных единицах (копейках). */
data class Expense(
    val id: String,
    val amountMinor: Long,
    val currency: String,
    val category: String,
    val description: String,
    val occurredOn: LocalDate,
    val createdAt: Instant,
    val updatedAt: Instant,
)

data class TaskItem(
    val id: String,
    val title: String,
    val details: String = "",
    val dueDate: LocalDate? = null,
    val dueTime: LocalTime? = null,
    val done: Boolean = false,
    val completedAt: Instant? = null,
    val createdAt: Instant,
    val updatedAt: Instant,
) {
    fun isOverdue(today: LocalDate, now: LocalTime): Boolean {
        if (done || dueDate == null) return false
        if (dueDate.isBefore(today)) return true
        return dueDate == today && dueTime != null && dueTime.isBefore(now)
    }
}

data class Reminder(
    val id: String,
    val text: String,
    val triggerAt: Instant,
    val recurrence: Recurrence? = null,
    val timeZone: String,
    val active: Boolean = true,
    val lastFiredAt: Instant? = null,
    val createdAt: Instant,
    val updatedAt: Instant,
) {
    /** На сколько напоминание опоздало к моменту [now]; до срока — ноль. */
    fun lateBy(now: Instant): Duration = Duration.between(triggerAt, now).let { if (it.isNegative) Duration.ZERO else it }

    /** Срок вышел больше чем на [grace], а напоминание всё ещё активно — значит, будильник системы не сработал. */
    fun isMissed(now: Instant, grace: Duration = Duration.ofSeconds(60)): Boolean = active && lateBy(now) > grace

    /**
     * Служебная запись: расписание сценария. Живёт в напоминаниях только потому, что так удобнее будильнику,
     * но человеку её видеть не нужно — сценарий показывается в «Сценариях» со своим временем.
     */
    val isRoutineSchedule: Boolean get() = text.startsWith(Routine.SCHEDULE_PREFIX)
}

/** Напоминания, которые человек видит сам: расписания сценариев — служебные и в списки не попадают. */
fun List<Reminder>.userVisibleReminders(): List<Reminder> = filter { !it.isRoutineSchedule }

data class MemoryItem(
    val id: String,
    val content: String,
    val category: String,
    val createdAt: Instant,
    val updatedAt: Instant,
)

enum class MessageRole(val wire: String) {
    USER("user"), ASSISTANT("assistant");

    companion object {
        fun fromWire(value: String?): MessageRole = if (value == "assistant") ASSISTANT else USER
    }
}

data class ConversationMessage(
    val id: String,
    val conversationId: String,
    val role: MessageRole,
    val content: String,
    val createdAt: Instant,
)

/**
 * Пункт списка покупок или чек-листа.
 * [text] — как пункт показывается («Рис — 500 г»), [quantity] и [unit] — структура для пересчёта и объединения,
 * [source] — откуда пункт (рецепт, голосовая команда).
 */
data class ShoppingItem(
    val id: String,
    val listName: String,
    val text: String,
    val done: Boolean,
    val createdAt: Instant,
    val updatedAt: Instant,
    val quantity: Double? = null,
    val unit: String? = null,
    val source: String? = null,
    /** Товар с площадки: магазин, ссылка на карточку и то, что видно в списке. */
    val marketplace: String? = null,
    val url: String? = null,
    val imageUrl: String? = null,
    val price: Int? = null,
    val rating: Double? = null,
    val reviews: Int? = null,
) {
    /** Это товар из магазина, а не строка списка: у него есть карточка и ссылка. */
    val isProduct: Boolean get() = !url.isNullOrBlank()

    companion object { const val DEFAULT_LIST = "Покупки" }
}

/** Сценарий: по фразе [trigger] Нова выполняет [commands] по очереди. */
data class Routine(
    val id: String,
    val trigger: String,
    val commands: List<String>,
    val createdAt: Instant,
    val updatedAt: Instant,
) {
    companion object {
        fun normalize(s: String): String = s.lowercase().replace('ё', 'е').replace(Regex("""[^\p{L}\d ]"""), " ").replace(Regex("""\s+"""), " ").trim()

        /** Напоминание с таким началом запускает сценарий по расписанию, а не показывает текст. */
        const val SCHEDULE_PREFIX = "Сценарий: "
    }
}

/** Секретная заметка: только на устройстве, открывается по отпечатку. */
data class SecretNote(val id: String, val title: String, val content: String, val createdAt: Instant, val updatedAt: Instant)
