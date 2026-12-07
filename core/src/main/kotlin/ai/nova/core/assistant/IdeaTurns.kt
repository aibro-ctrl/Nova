package ai.nova.core.assistant

import ai.nova.core.model.NoteKind
import ai.nova.core.nlp.RuTokenizer

/**
 * Идеи: «Нова, у меня идея» — вопрос, что именно записать, и сохранение следующей фразы.
 * Вынесено из движка: короткий обработчик, который легко проверить отдельно.
 */

internal suspend fun AssistantEngine.ideaTurn(text: String, cfg: AssistantSettings): AssistantReply? {
    val asked = ideaAskedAt?.let { java.time.Duration.between(it, time.now()) <= java.time.Duration.ofMinutes(3) } == true
    val bare = AssistantEngine.BARE_IDEA.matches(RuTokenizer.normalize(text).trim().trimEnd('.', '!', '?', ','))
    if (!bare) {
        if (!asked) return null
        // Вопрос или команда — это не идея: уходим в обычную обработку.
        if (text.trim().endsWith("?") || localParser.startsWithCommand(text) || AssistantEngine.NOT_IDEA.containsMatchIn(text.trim()) ||
            ai.nova.core.skills.Cuisine.ask(text) != null
        ) { ideaAskedAt = null; return null }
        val idea = text.trim().trim('«', '»', '"', '.', ',').replaceFirstChar { it.uppercase() }
        if (idea.length < 3) return null
        ideaAskedAt = null
        val plan = AssistantPlan("", listOf(AssistantAction.CreateNote(NoteKind.IDEA, idea.take(120), if (idea.length > 120) idea else "")))
        return turns.execute(plan, usedAI = false, offline = false, name = cfg.assistantName)
    }
    ideaAskedAt = time.now()
    return AssistantReply(
        "Записываю. Расскажите идею одной фразой — например «у меня идея: приложение для холодильника».",
        awaitingAnswer = true, expectFollowUp = true,
    )
}
