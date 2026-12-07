package ai.nova.core.assistant

import ai.nova.core.util.Logger
import kotlinx.coroutines.CancellationException

/**
 * Составные фразы: «найди рецепт борща и запиши его в заметки» — несколько намерений за раз.
 * Вынесено из движка: агент разбирает цепочку и отдаёт её обычному выполнению действий.
 */

internal suspend fun AssistantEngine.agentTurn(text: String, cfg: AssistantSettings): AssistantReply? {
    val core = agent ?: return null
    if (insideAgent) return null
    // Ждём короткого ответа («да/нет», «какую запись?», название блюда) — это не составная команда.
    if (context.pendingConfirmation != null || context.pendingChoice != null || context.pendingSlot != null) return null
    val plan = core.plan(text) ?: return null
    val known = core.lastEntity()
    // «его/её» разрешимо, если сущность уже есть или её найдёт предыдущий шаг этой же фразы.
    val resolvable = plan.intents.withIndex().all { (i, intent) ->
        !intent.needsEntity || known != null ||
            plan.intents.take(i).any { core.registry.byId(it.skill)?.producesEntity != null }
    }
    if (!resolvable) return null
    val clauses = plan.intents.map { it.text }
    if (clauses.size < 2) return null
    val task = core.beginTask(plan, plan.intents.map { it.skill })
    val parts = ArrayList<String>()
    var changed = false
    var awaiting = false
    var followUp = false
    var sensitive = false
    var ends = false
    var permission: ai.nova.core.skills.Permission? = null
    var found = known
    insideAgent = true
    try {
        for ((i, original) in clauses.withIndex()) {
            val intent = plan.intents[i]
            // Ссылку «запиши его в заметки» превращаем в конкретную команду по найденному рецепту,
            // а «найди рецепт борща» — в вопрос «дай рецепт борща», который понимает кухня.
            val clause = when {
                intent.needsEntity -> found?.let { rewriteIntent(intent, it) } ?: original
                intent.skill == ai.nova.core.agent.SkillRegistry.RECIPE -> IntentRouter.canonicalRecipe(original)
                else -> original
            }
            val started = time.now().toEpochMilli()
            val step = try {
                process(clause, cfg)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Logger.w(AssistantEngine.TAG, "Шаг задачи не выполнен", e)
                AssistantReply("Не получилось: ${e.message ?: "ошибка"}. Скажите ещё раз.")
            }
            val spent = time.now().toEpochMilli() - started
            core.context.recordStep(
                task, i, intent.skill, clause,
                ai.nova.core.agent.ToolResult(step.text.isNotBlank(), step.text), spent,
            )
            if (step.text.isNotBlank()) parts += step.text.trim()
            changed = changed || step.changedData || step.outcomes.isNotEmpty()
            sensitive = sensitive || step.sensitive
            permission = step.permission ?: permission
            if (i == clauses.lastIndex) {
                awaiting = step.awaitingAnswer || step.awaitingConfirmation
                followUp = step.expectFollowUp
                ends = step.endsDialog
            }
            step.entity?.let { found = it }
        }
        val waiting = awaiting || followUp
        core.context.transition(task, if (waiting) ai.nova.core.agent.TaskState.WAITING_FOR_USER else ai.nova.core.agent.TaskState.COMPLETED, clauses.size - 1)
        if (!waiting) core.context.close()
    } finally {
        insideAgent = false
    }
    found?.let { runCatching { core.remember(it) } }
    return AssistantReply(
        parts.joinToString(" "), changedData = changed, awaitingAnswer = awaiting, expectFollowUp = followUp || awaiting,
        sensitive = sensitive, endsDialog = ends, permission = permission, entity = found,
    )
}
