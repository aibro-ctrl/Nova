package ai.nova.core.assistant

import ai.nova.core.ai.ChatMessage
import ai.nova.core.model.RecordType
import ai.nova.core.util.Ids
import ai.nova.core.util.TimeSource
import java.time.Duration
import java.time.Instant

/** Ссылка на запись, с которой шла работа (для «туда», «к ней», «ещё»). */
data class RecordRef(val type: RecordType, val id: String, val title: String)

/** Последний поиск по записям: «найди ещё» продолжает его со следующей порции результатов. */
data class LastSearch(
    val query: String,
    val keywords: List<String>,
    val types: Set<RecordType>?,
    val shown: Set<String> = emptySet(),
    val at: Instant,
)

/** Что последним записали: «запиши ещё» создаёт такую же запись (заметку, событие, напоминание…). */
enum class WriteKind { NOTE, IDEA, TASK, REMINDER, EVENT, MEMORY, LIST }

data class LastWrite(val kind: WriteKind, val listName: String? = null, val at: Instant)

/** Уточнение после «запиши ещё»: ждём тип записи или её текст. */
data class PendingMoreWrite(val content: String, val kind: WriteKind?, val at: Instant)

/** Операция, ожидающая подтверждения пользователя. */
data class DestructiveOp(val type: RecordType, val id: String, val title: String, val cancelOnly: Boolean = false)

data class PendingConfirmation(val question: String, val operations: List<DestructiveOp>)

/** Уточнение «какую запись вы имели в виду» с вариантами. */
data class PendingChoice(
    val question: String,
    val options: List<RecordRef>,
    val action: AssistantAction,
    /** Действия из той же фразы, которые выполнятся после уточнения. */
    val remaining: List<AssistantAction> = emptyList(),
)

/**
 * Краткосрочный контекст диалога. Ограничен по числу реплик, объёму и времени бездействия,
 * чтобы история не росла бесконечно и старая тема не «прилипала» к новым командам.
 *
 * Разговорная пауза — 10 минут: человек отвлёкся, вернулся, и беседа продолжается, а не начинается
 * заново с «не поняла команду». Долгая память (весь день) живёт в истории на устройстве.
 */
private val DIALOG_IDLE: Duration = Duration.ofMinutes(10)

class ConversationContext(
    private val time: TimeSource,
    private val maxMessages: Int = 12,
    private val maxChars: Int = 8_000,
    private val ttl: Duration = Duration.ofMinutes(15),
) {
    var conversationId: String = Ids.newId(); private set
    private val turns = ArrayDeque<ChatMessage>()
    private val recentRecords = ArrayDeque<RecordRef>()
    var focus: RecordRef? = null; private set
    var topic: String? = null
    /**
     * О чём именно был ответ: предмет и его категория («зимородок», птица). Нужно, чтобы «а какие
     * у него особенности» продолжали ту же тему, а не искали заново по всему интернету.
     */
    var topicEntity: ai.nova.core.web.Entity? = null
    var pendingConfirmation: PendingConfirmation? = null
    var pendingChoice: PendingChoice? = null
    /** Идёт голосовой разговор: реплики звучат без обращения по имени. */
    var dialogMode: Boolean = false
    /** Мозговой штурм о записи в фокусе: нераспознанные фразы дописываются в неё. */
    var appendMode: Boolean = false
    /** Ожидаем дозаполнения (сумма расхода, время напоминания, «сохранить как заметку?»). */
    var pendingSlot: SlotRequest? = null
    /** Последняя созданная в разговоре запись — для «отмени последнее». */
    var lastCreated: RecordRef? = null
    /** Последнее, что добавили в список покупок (id), — «удали то, что добавила» после «добавь молоко». */
    var lastListAdded: List<String> = emptyList()
    /** Последний вопрос о расходах — для уточнений «а на транспорт?», «а в августе?». */
    var lastExpenseQuery: AssistantAction.QueryExpenses? = null
    /** Последний поиск и последняя запись — контекст для «найди ещё» и «запиши ещё». */
    var lastSearch: LastSearch? = null
    var lastWrite: LastWrite? = null
    var pendingMoreWrite: PendingMoreWrite? = null
    private var lastActivity: Instant = time.now()

    val messages: List<ChatMessage> get() = turns.toList()
    val recent: List<RecordRef> get() = recentRecords.toList()

    /** Сбрасывает контекст, если пользователь долго молчал. Возвращает true при сбросе. */
    fun touch(): Boolean {
        val now = time.now()
        val idle = Duration.between(lastActivity, now)
        val expired = idle > ttl
        if (expired) reset()
        // Диалог (мозговой штурм) завершается сам после короткой паузы.
        if (idle > DIALOG_IDLE) { dialogMode = false; appendMode = false }
        lastActivity = now
        return expired
    }

    fun addTurn(user: String, assistant: String) {
        turns.addLast(ChatMessage(ChatMessage.Role.USER, user))
        if (assistant.isNotBlank()) turns.addLast(ChatMessage(ChatMessage.Role.ASSISTANT, assistant))
        while (turns.size > maxMessages || turns.sumOf { it.content.length } > maxChars) turns.removeFirst()
        // История для модели должна начинаться с реплики пользователя.
        while (turns.isNotEmpty() && turns.first().role != ChatMessage.Role.USER) turns.removeFirst()
    }

    fun touchRecord(ref: RecordRef) {
        focus = ref
        recentRecords.removeAll { it.id == ref.id }
        recentRecords.addFirst(ref)
        while (recentRecords.size > 6) recentRecords.removeLast()
    }

    fun forgetRecord(id: String) {
        if (focus?.id == id) focus = null
        recentRecords.removeAll { it.id == id }
    }

    fun reset() {
        conversationId = Ids.newId()
        turns.clear(); recentRecords.clear()
        focus = null; topic = null; topicEntity = null
        pendingConfirmation = null; pendingChoice = null; pendingSlot = null
        lastCreated = null
        lastListAdded = emptyList()
        lastExpenseQuery = null
        lastSearch = null
        lastWrite = null
        pendingMoreWrite = null
        dialogMode = false
        appendMode = false
    }
}
