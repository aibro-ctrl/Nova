package ai.nova.core.assistant

import ai.nova.core.ai.AIProvider
import ai.nova.core.ai.AIRequest
import ai.nova.core.ai.ChatMessage
import ai.nova.core.domain.MemoryRepository
import ai.nova.core.domain.NoteRepository
import ai.nova.core.domain.ReminderRepository
import ai.nova.core.domain.TaskRepository
import ai.nova.core.model.NoteKind
import ai.nova.core.model.RecordType
import ai.nova.core.model.userVisibleReminders
import ai.nova.core.search.SearchService
import ai.nova.core.util.Logger
import ai.nova.core.util.TimeSource

/**
 * Третий этап обработки фразы — составить план: что именно сделать.
 *
 * Модель присылает действия, а мы даём ей только то, на что можно сослаться (найденные записи,
 * фокус, недавние), и разбираем ответ в действия. Если правил не хватило и модель не нужна,
 * здесь же лежит офлайн-запасной план: дописать сказанное в открытую запись.
 */
internal class Planner(
    private val time: TimeSource,
    private val notes: NoteRepository,
    private val tasks: TaskRepository,
    private val reminders: ReminderRepository,
    private val memories: MemoryRepository,
    private val search: SearchService,
    private val context: ConversationContext,
) {

    private companion object {
        const val TAG = "Assistant"
        const val MAX_CANDIDATES = 20
    }

    suspend fun planWithAI(provider: AIProvider, text: String, cfg: AssistantSettings): AssistantPlan {
        // На экране блокировки модель не видит личных данных — ответ не сможет их раскрыть.
        val candidates = if (cfg.locked) emptyList() else gatherCandidates(text)
        val handles = candidates.associate { it.handle to it.id }
        val memoryItems = if (cfg.locked) emptyList() else memories.all().take(25)
        val system = PromptBuilder.build(
            cfg.assistantName, time.now(), time.zone(), memoryItems, candidates, context.focus, context.topic, context.dialogMode,
            userName = cfg.userName, persona = cfg.persona, assistantGender = cfg.assistantGender,
        )
        // На блокировке прошлый разговор модели не показываем: в нём могли быть личные данные.
        val history = if (cfg.locked) emptyList() else context.messages
        // Модель умеет инструменты — описываем их: вызов надёжнее, чем «верни JSON и не ошибись».
        // На блокировке инструменты не даём: там нельзя ни читать, ни менять личные данные.
        val tools = if (provider.supportsTools && !cfg.locked) ai.nova.core.ai.AiTools.forAssistant() else emptyList()
        val request = AIRequest(
            system = system,
            messages = history + ChatMessage(ChatMessage.Role.USER, text),
            tools = tools,
        )
        val response = provider.complete(request)
        val plan = ActionParser(time.now(), time.zone(), handles, userText = text).parse(response.text)
        plan.topic?.let { context.topic = it }
        if (plan.rejected.isNotEmpty()) Logger.w(TAG, "Отклонено действий: ${plan.rejected.size}")
        return plan
    }


    /** Записи, на которые AI может сослаться: найденные по смыслу + фокус + недавние + активные задачи/напоминания. */
    suspend fun gatherCandidates(text: String): List<Candidate> {
        val seen = LinkedHashMap<String, Candidate>()
        fun add(type: RecordType, id: String, title: String, snippet: String, extra: String = "") {
            if (seen.containsKey(id) || seen.size >= MAX_CANDIDATES) return
            seen[id] = Candidate("#${seen.size + 1}", type, id, title, snippet, extra)
        }
        context.focus?.let { f -> lookup(f)?.let { add(it.type, it.id, it.title, it.snippet) } }
        val query = listOfNotNull(text, context.topic).joinToString(" ")
        runCatching { search.search(query, limit = 8, minScore = 0.25) }.getOrDefault(emptyList())
            .forEach { add(it.doc.type, it.doc.id, it.doc.title, it.doc.body) }
        context.recent.forEach { r -> lookup(r)?.let { add(it.type, it.id, it.title, it.snippet) } }
        notes.all().take(5).forEach { add(if (it.kind == NoteKind.IDEA) RecordType.IDEA else RecordType.NOTE, it.id, it.title, it.content) }
        tasks.all().filter { !it.done }.take(8).forEach { add(RecordType.TASK, it.id, it.title, it.details, it.dueDate?.let { d -> "срок $d" } ?: "") }
        reminders.active().userVisibleReminders().take(6).forEach { add(RecordType.REMINDER, it.id, it.text, "", "сработает ${it.triggerAt.atZone(time.zone()).toLocalDateTime()}") }
        return seen.values.toList()
    }


    private suspend fun lookup(ref: RecordRef): Candidate? = when (ref.type) {
        RecordType.NOTE, RecordType.IDEA -> notes.get(ref.id)?.let { Candidate("", ref.type, it.id, it.title, it.content) }
        RecordType.TASK -> tasks.get(ref.id)?.let { Candidate("", ref.type, it.id, it.title, it.details) }
        RecordType.REMINDER -> reminders.get(ref.id)?.let { Candidate("", ref.type, it.id, it.text, "") }
        RecordType.MEMORY -> memories.get(ref.id)?.let { Candidate("", ref.type, it.id, it.content, "") }
        RecordType.EXPENSE -> null
    }


    /**
     * Фраза не распознана локальными правилами. Единственный оставшийся случай — диалог о записи
     * (мозговой штурм): дописываем сказанное в неё. Всё остальное уходит модели, а не в «сохранить
     * заметкой?»: человек мог задать вопрос, и превращать его в заметку нельзя.
     */
    fun localFallback(text: String, cfg: AssistantSettings): AssistantPlan? {
        val focus = context.focus
        if (context.appendMode && focus != null && (focus.type == RecordType.NOTE || focus.type == RecordType.IDEA)) {
            return AssistantPlan(
                "", listOf(AssistantAction.AppendNote(TargetRef(focus.id, null, setOf(focus.type)), text.trim().replaceFirstChar { it.uppercase() })),
                expectFollowUp = true,
            )
        }
        return null
    }

}
