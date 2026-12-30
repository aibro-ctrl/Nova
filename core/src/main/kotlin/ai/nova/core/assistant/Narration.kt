package ai.nova.core.assistant

import ai.nova.core.domain.MemoryRepository
import ai.nova.core.domain.ReminderRepository
import ai.nova.core.domain.TaskRepository
import ai.nova.core.model.userVisibleReminders
import ai.nova.core.nlp.Gender
import ai.nova.core.nlp.RuGender
import ai.nova.core.nlp.RuTokenizer
import ai.nova.core.util.TimeSource

/**
 * Пятый этап обработки фразы — как ответ прозвучит.
 *
 * Здесь всё, что модель не видит: род ассистента по имени, характер, одно предложение помощи
 * по реальным данным дня и короткие реплики вроде «начни разговор» или «спасибо».
 * Ни разбора команд, ни выполнения действий — поэтому этап проверяется отдельно от движка.
 */
internal class Narration(
    private val time: TimeSource,
    private val tasks: TaskRepository,
    private val reminders: ReminderRepository,
    private val habits: ai.nova.core.health.Habits?,
    private val memories: MemoryRepository,
    private val context: ConversationContext,
    private val dialog: AssistantEngine.DialogState,
    private val expensesBetween: suspend (java.time.LocalDate, java.time.LocalDate) -> List<ai.nova.core.model.Expense>,
    private val onPersona: (Persona) -> Unit,
) {

    /** Отступление заботливой Новы: не чаще одного раза в несколько минут. */
    private val SUGGESTION_COOLDOWN: java.time.Duration = java.time.Duration.ofMinutes(4)

    /**
     * Характер в ответе: шутливая иногда добавляет фразу к сделанному, деловая обходится без восклицаний,
     * заботливая — предлагает одно полезное действие по реальным данным дня (не чаще, чем раз в несколько минут).
     * Основная работа характера — в системном промпте; здесь только то, что модель не видит (данные приложения).
     */
    suspend fun decorate(reply: AssistantReply, cfg: AssistantSettings): AssistantReply =
        agree(decoratePersona(reply, cfg), cfg)

    /**
     * Род ассистента: ответы написаны в женском роде, и для мужского имени («Джарвис», «Максим»)
     * «Записала» превращается в «Записал». Перевод и чужие цитаты не трогаем.
     */
    fun agree(reply: AssistantReply, cfg: AssistantSettings): AssistantReply {
        if (reply.speakLanguage != null || reply.text.isEmpty()) return reply
        val gender = Gender.ofAssistant(cfg.assistantName, cfg.assistantGender)
        if (!gender.isMasculine) return reply
        return reply.copy(text = RuGender.masculine(reply.text))
    }

    suspend fun decoratePersona(reply: AssistantReply, cfg: AssistantSettings): AssistantReply {
        val seed = time.now().epochSecond
        val voiced = if (reply.personaStyled) reply else reply.copy(
            text = PersonaVoice.apply(
                reply.text, cfg.persona, seed,
                PersonaVoice.Flags(
                    changedData = reply.changedData,
                    sensitive = reply.sensitive,
                    awaitingAnswer = reply.awaitingAnswer,
                    awaitingConfirmation = reply.awaitingConfirmation,
                    speakLanguage = reply.speakLanguage,
                ),
            ),
        )
        return when (cfg.persona) {
            Persona.CARING -> withSuggestion(voiced)
            else -> voiced
        }
    }

    /** Предложение помощи заботливой Новы — одно на ответ, с паузой и без повторов. */
    private suspend fun withSuggestion(reply: AssistantReply): AssistantReply {
        if (reply.sensitive || reply.awaitingAnswer || reply.awaitingConfirmation || reply.endsDialog) return reply
        // Под ответом со списком источников предложение помощи не по теме: оно встанет после ссылок.
        if (reply.sources.isNotEmpty()) return reply
        val now = time.now()
        if (java.time.Duration.between(dialog.lastSuggestionAt, now) < SUGGESTION_COOLDOWN) return reply
        val data = runCatching { suggestionData() }.getOrNull() ?: return reply
        val suggestion = Suggestions.caring(data, dialog.shownSuggestions) ?: return reply
        dialog.shownSuggestions += suggestion.key
        while (dialog.shownSuggestions.size > 20) dialog.shownSuggestions.remove(dialog.shownSuggestions.first())
        dialog.lastSuggestionAt = now
        return reply.copy(text = reply.text.trimEnd() + " " + suggestion.text)
    }

    /** Что реально происходит у пользователя: задачи, ближайшее напоминание, траты. */
    private suspend fun suggestionData(): SuggestionData {
        val today = time.today()
        val nowTime = time.zonedNow().toLocalTime()
        val open = tasks.all().filter { !it.done }
        val reminder = reminders.active().userVisibleReminders().minByOrNull { it.triggerAt }
        val minutes = reminder?.triggerAt?.let { java.time.Duration.between(time.now(), it).toMinutes() }
        val spentToday = expensesBetween(today, today).filter { it.amountMinor > 0 }.sumOf { it.amountMinor } / 100
        val week = expensesBetween(today.minusDays(6), today).filter { it.amountMinor > 0 }.sumOf { it.amountMinor } / 100
        return SuggestionData(
            tasksToday = open.count { it.dueDate == today },
            overdue = open.count { it.isOverdue(today, nowTime) },
            reminderInMinutes = minutes?.takeIf { it >= 0 },
            reminderText = reminder?.text,
            spentToday = spentToday,
            usualDaySpend = week / 7,
        )
    }

    /** «Будь деловой», «какой у тебя характер», а также приветствие и «как дела» в своём характере. */
    suspend fun personaTurn(text: String, cfg: AssistantSettings): AssistantReply? {
        val gender = Gender.ofAssistant(cfg.assistantName, cfg.assistantGender)
        Persona.switch(text)?.let { p ->
            runCatching { onPersona(p) }
            return AssistantReply(Persona.switched(p, gender), personaStyled = true)
        }
        if (Persona.isAsk(text)) {
            val change = if (gender.isMasculine) "«будь заботливым», «будь деловым», «будь шутливым» или «будь послушным»"
            else "«будь заботливой», «будь деловой», «будь шутливой» или «будь послушной»"
            return AssistantReply(
                "Сейчас я ${cfg.persona.titleFor(gender).lowercase()}: ${cfg.persona.hintFor(gender)}. Можно сменить: $change.",
                personaStyled = true,
            )
        }
        return null
    }

    /**
     * «Начни разговор», «давай поговорим», «поболтаем» — приглашение к беседе.
     * Отвечаем мгновенно и переходим в диалог: раньше фраза уходила к модели, и на телефоне
     * человек ждал десятки секунд вместо ответа.
     */
    fun dialogOpener(text: String, cfg: AssistantSettings): AssistantReply? {
        if (!ai.nova.core.ai.LocalChat.isDialogOpener(text)) return null
        context.dialogMode = true
        val hour = time.zonedNow().hour
        val text = when (cfg.persona) {
            Persona.BUSINESS -> "Слушаю. О чём поговорим?"
            Persona.PLAYFUL -> "Обожаю поболтать! О чём поговорим?"
            Persona.OBEDIENT -> "Слушаюсь! О чём поговорим?"
            Persona.CARING -> when (hour) {
                in 5..11 -> "Доброе утро! Давайте поговорим — как вы?"
                in 12..17 -> "Добрый день! Давайте поговорим — как вы?"
                in 18..22 -> "Добрый вечер! Давайте поговорим — как прошёл день?"
                else -> "Давайте поговорим. Не поздно для вас?"
            }
        }
        return AssistantReply(text, expectFollowUp = true, awaitingAnswer = true, personaStyled = true)
    }

    suspend fun smallTalk(text: String, cfg: AssistantSettings): AssistantReply? {
        val low = runCatching { habits?.moodLow() == true && !cfg.locked }.getOrDefault(false)
        val gender = Gender.ofAssistant(cfg.assistantName, cfg.assistantGender)
        return cfg.persona.smallTalk(text, time.zonedNow().hour, cfg.userName, low, cfg.assistantName, gender)
            ?.let { AssistantReply(it, personaStyled = true) }
    }

    /**
     * Последний шанс для живой реплики, когда ни правила, ни модель не ответили.
     *
     * «Окей, спасибо», «ты тут?», «я устал» — это разговор, а не непонятная команда: человеку
     * не нужно слышать про модель. Здесь короткий ответ по характеру, без выдуманных фактов.
     */
    suspend fun reaction(text: String, cfg: AssistantSettings): AssistantReply? = smallTalk(text, cfg)

    /** «У меня кот Барсик» — предлагаем запомнить, если такого в памяти ещё нет. */
    suspend fun offerFact(text: String): AssistantReply? {
        val slot = FactOffer.offer(text) ?: return null
        val key = RuTokenizer.normalize(slot.content).trim()
        if (memories.all().any { RuTokenizer.normalize(it.content).trim() == key }) return null
        context.pendingSlot = slot
        return AssistantReply(slot.question, awaitingAnswer = true, expectFollowUp = true)
    }

    /** Голосовой разговор закончился (тишина, лимит, кнопка «стоп») — выходим из диалогового режима. */

    /**
     * Фразу не поняли ни правила, ни модель. Раньше здесь звучало «модель не ответила» и человек
     * решал, что приложение сломано. Теперь ответ короткий и спокойный, один на все причины:
     * подробности (ключ, память, сеть) остаются в логах, а не в разговоре.
     */
    fun notUnderstoodText(cfg: AssistantSettings): String = when (cfg.persona) {
        Persona.CARING -> "Этого я ещё не умею. Загляните в раздел «Что умеет Нова» — там мои команды."
        Persona.BUSINESS -> "Этого я ещё не умею. Список команд — в разделе «Что умеет Нова»."
        Persona.PLAYFUL -> "Этого я ещё не умею. А вот что умею — в разделе «Что умеет Нова»."
        Persona.OBEDIENT -> "Такого приказа я пока не знаю. Список команд — в разделе «Что умеет Нова»."
    }

}
