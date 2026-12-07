package ai.nova.core.assistant

import ai.nova.core.nlp.RuTokenizer

/**
 * Карточки: «добавь карточку», «сколько карточек», проверка с повторением по Лейтнеру.
 * Вынесено из движка: состояние повторения живёт рядом с обработчиком, а движок только зовёт его.
 */

internal suspend fun AssistantEngine.cardsTurn(text: String, cfg: AssistantSettings): AssistantReply? {
    if (quiz != null && java.time.Duration.between(quizAt, time.now()) > java.time.Duration.ofMinutes(20)) quiz = null
    quiz?.let { q ->
        val card = q.current ?: run { quiz = null; return null }
        val n = RuTokenizer.normalize(text).trim().trimEnd('.', '!', '?')
        if (Regex("""^(?:хватит|стоп|закончим|закончили|достаточно|всё|все)$""").matches(n)) {
            quiz = null
            return AssistantReply("Закончили. " + q.score(), endsDialog = true)
        }
        // Новая команда посреди проверки — проверку оставляем, фразу отдаём дальше.
        val skip = Regex("""^(?:не\s+знаю|не\s+помню|сдаюсь|пропусти|подскажи|забыл[аи]?|дальше)$""").matches(n)
        if (!skip && (localParser.startsWithCommand(text) && text.trim().split(Regex("\\s+")).size > 3)) return null
        val ok = !skip && ai.nova.core.skills.Flashcards.correct(text, card.back)
        cards.grade(card, ok, time.today())
        q.answer(ok)
        quizAt = time.now()
        val verdict = if (ok) listOf("Верно!", "Правильно!", "Точно!")[q.index % 3] else "Правильно: ${RuFormat.quote(card.back)}."
        if (q.finished) { quiz = null; return AssistantReply("$verdict ${q.score()}", changedData = true, endsDialog = true) }
        return AssistantReply("$verdict ${q.question()}", changedData = true, expectFollowUp = true, awaitingAnswer = true)
    }
    val cmd = ai.nova.core.skills.Flashcards.parse(text) ?: return null
    val policy = cfg.lockPolicy ?: if (cfg.locked) LockPolicy.SAFE else null
    if (policy != null && !(if (cmd is ai.nova.core.skills.Flashcards.Command.Add) policy.create else policy.view)) return AssistantReply("Разблокируйте телефон, чтобы заниматься с карточками.")
    return when (cmd) {
        is ai.nova.core.skills.Flashcards.Command.Add -> {
            val replaced = cards.add(cmd.front, cmd.back, time.today())
            AssistantReply("${if (replaced) "Обновила" else "Добавила"} карточку: ${cmd.front} — ${cmd.back}. Проверить — «проверь меня по словам».", changedData = true)
        }
        ai.nova.core.skills.Flashcards.Command.Count -> {
            val all = cards.all()
            val due = all.count { !it.due.isAfter(time.today()) }
            val learned = all.count { it.box >= 4 }
            AssistantReply(if (all.isEmpty()) "Карточек пока нет. Скажите, например: «запомни слово apple — яблоко»." else "Карточек: ${all.size}, на сегодня к повторению: $due, выучено: $learned.")
        }
        is ai.nova.core.skills.Flashcards.Command.Remove -> {
            val n = cards.remove(cmd.front)
            AssistantReply(if (n == 0) "Не нашла карточку ${RuFormat.quote(cmd.front)}." else "Убрала карточку ${RuFormat.quote(cmd.front)}.", changedData = n > 0)
        }
        ai.nova.core.skills.Flashcards.Command.Quiz -> {
            val list = cards.dueToday(time.today())
            if (list.isEmpty()) return AssistantReply("Карточек пока нет. Скажите, например: «запомни слово apple — яблоко».")
            val q = ai.nova.core.skills.QuizSession(list)
            quiz = q; quizAt = time.now(); workout = null; cook = null
            AssistantReply("Поехали! Отвечайте; «не знаю» — подскажу, «хватит» — закончим. ${q.question()}", expectFollowUp = true, awaitingAnswer = true)
        }
    }
}
