package ai.nova.core.assistant

import ai.nova.core.domain.ConversationRepository
import ai.nova.core.model.MessageRole
import ai.nova.core.util.Logger

/**
 * Четвёртый этап обработки фразы — выполнить план и собрать ответ.
 *
 * Действия выполняет [ActionExecutor]; здесь только то, что видно человеку: порядок частей ответа,
 * уточнения и подтверждения, продолжение разговора, а ещё запись реплик в историю.
 */
internal class TurnExecutor(
    private val executor: ActionExecutor,
    private val context: ConversationContext,
    private val conversations: ConversationRepository,
    private val onExecuted: (List<AssistantAction>, AssistantReply) -> Unit,
    private val dialogAllowedDefault: () -> Boolean,
) {

    private companion object {
        const val TAG = "Assistant"
    }

    suspend fun execute(
        plan: AssistantPlan,
        usedAI: Boolean,
        offline: Boolean,
        carriedConfirmation: PendingConfirmation? = null,
        name: String = "Нова",
        dialogAllowed: Boolean = dialogAllowedDefault(),
    ): AssistantReply {
        val executed = executor.execute(plan.actions, context)
        // Подтверждение, заданное до уточнения, не теряется — объединяем с новыми.
        val result = if (carriedConfirmation == null) executed else executed.copy(
            pendingConfirmation = executed.pendingConfirmation?.let {
                PendingConfirmation(carriedConfirmation.question + " " + it.question, carriedConfirmation.operations + it.operations)
            } ?: carriedConfirmation,
        )
        context.pendingConfirmation = result.pendingConfirmation
        context.pendingChoice = result.pendingChoice
        val changed = result.outcomes.any { it.kind == Outcome.Kind.CHANGED }
        val onlyMutations = result.outcomes.all { it.kind == Outcome.Kind.CHANGED }
        val parts = ArrayList<String>()
        when {
            plan.actions.isEmpty() -> parts += plan.reply.ifBlank { "Уточните, что сделать?" }
            // Для изменений AI-ответ звучит естественнее, но только если всё действительно выполнено.
            onlyMutations && plan.reply.isNotBlank() && !result.hasErrors && result.outcomes.isNotEmpty() -> parts += plan.reply
            else -> parts += result.outcomes.map { it.text }
        }
        result.pendingConfirmation?.let { parts += it.question }
        if (plan.rejected.isNotEmpty()) parts += "Часть команды не выполнила: ${plan.rejected.joinToString("; ")}."
        if (plan.preface.isNotBlank()) parts.add(0, plan.preface)
        // Недостающие данные спрашиваем после выполненного (если уточнений по записям не требуется).
        plan.slot?.takeIf { result.pendingChoice == null }?.let { slot ->
            context.pendingSlot = slot
            if (plan.actions.isEmpty()) parts.clear()
            parts += slot.question
        }
        val awaitingAnswer = result.pendingChoice != null || plan.slot != null || result.outcomes.any { it.kind == Outcome.Kind.QUESTION }
        if (plan.expectFollowUp && dialogAllowed) {
            context.dialogMode = true
            context.appendMode = true
        }
        // В диалоге продолжаем слушать, пока пользователь не скажет «хватит» (или не замолчит).
        val followUp = plan.expectFollowUp || context.dialogMode || awaitingAnswer || result.pendingConfirmation != null
        // Запись голосовой заметки займёт микрофон: разговор на этом заканчиваем.
        val recording = plan.actions.any { (it as? AssistantAction.Device)?.command == DeviceCommand.VoiceMemo }
        // Включили музыку или видео — микрофон и приглушение только испортят воспроизведение.
        val media = result.outcomes.isNotEmpty() && plan.actions.any {
            it is AssistantAction.Device && (it.command is DeviceCommand.Play || it.command is DeviceCommand.Media)
        }
        // Ведёт ответ модель — значит, её слова уже в характере по промпту: механические правила
        // (деловые точки, «Золотце!») наложились бы на чужой стиль. Когда текст собрали действия
        // или уточнение, говорит код — такой ответ характер и раскрашивает.
        val modelLed = usedAI && (
            plan.preface.isNotBlank() ||
                (plan.actions.isEmpty() && plan.reply.isNotBlank()) ||
                (onlyMutations && plan.reply.isNotBlank() && !result.hasErrors && result.outcomes.isNotEmpty())
            )
        val reply = AssistantReply(
            endsDialog = recording || media,
            personaStyled = modelLed,
            text = parts.filter { it.isNotBlank() }.joinToString("\n").trim().replace("{name}", name),
            outcomes = result.outcomes,
            awaitingConfirmation = result.pendingConfirmation != null,
            awaitingAnswer = awaitingAnswer,
            expectFollowUp = followUp,
            usedAI = usedAI,
            offline = offline,
            changedData = changed,
            link = result.outcomes.firstNotNullOfOrNull { it.link },
            isSearch = plan.actions.isNotEmpty() && plan.actions.all { it is AssistantAction.Search },
        )
        // Журнал: только реально выполненные действия (не уточнения и не разговор).
        if (plan.actions.isNotEmpty() && result.outcomes.any { it.kind != Outcome.Kind.ERROR }) {
            runCatching { onExecuted(plan.actions, reply) }
        }
        return reply
    }


    suspend fun record(userText: String, reply: AssistantReply) {
        // Личное (сообщения, экран, контакты) остаётся в истории на телефоне, но не уходит AI в следующих запросах.
        context.addTurn(userText, if (reply.sensitive) "(личные данные — показаны пользователю, не пересказываю)" else reply.text)
        // Ссылку храним в истории, а не только показываем: «открой ещё раз» должно работать и через день.
        val withCards = ai.nova.core.shopping.ShoppingCards.append(reply.text, reply.products)
        val stored = reply.link?.takeIf { it.isNotBlank() }
            ?.let { withCards + "\n" + "[Открыть снова]($it)" } ?: withCards
        runCatching {
            conversations.add(context.conversationId, MessageRole.USER, userText)
            if (stored.isNotBlank()) conversations.add(context.conversationId, MessageRole.ASSISTANT, stored)
        }.onFailure { Logger.w(TAG, "Не удалось сохранить историю", it) }
    }

}
