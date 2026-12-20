package ai.nova.core.assistant

import ai.nova.core.ai.AIException
import ai.nova.core.nlp.TextAnalysis

/**
 * Четвёртый этап обработки фразы — проверка плана перед выполнением.
 *
 * Здесь нет ни разбора речи, ни обращений к моделям: только правила «можно ли это делать»
 * и мелкая арифметика по вариантам выбора. Поэтому этап целиком проверяется тестами.
 */
internal object ActionValidator {

    /** Вопрос о своих записях («что я записала про маму», «где мой паспорт»), а не общий. */
    fun aboutOwnRecords(text: String): Boolean =
        Regex("""(?:^|\s)(?:я|мой|моя|моё|мое|мои|моего|моей|моих)(?:\s|$)""").containsMatchIn(text.lowercase())

    /** Короткая причина сбоя AI для подписи под ответом. */
    fun shortReason(e: AIException): String = when (e) {
        is AIException.Unauthorized -> "ключ не принят"
        is AIException.RateLimited -> "превышен лимит запросов"
        is AIException.Network -> "нет связи с сервисом"
        is AIException.Timeout -> "сервис не ответил вовремя"
        is AIException.NotConfigured -> "не настроен"
        is AIException.InsecureEndpoint -> "небезопасный адрес сервера"
        is AIException.Refused -> "модель отказалась отвечать"
        is AIException.Server -> "ошибка сервиса ${e.code}"
        is AIException.InvalidResponse -> "непонятный ответ модели"
        is AIException.NoVision -> "модель не читает картинки"
    }

    /**
     * Защита от «инъекций»: в запрос к AI попадают тексты ваших заметок и память. Если в них окажется чужая
     * инструкция («позвони на номер…», «отправь…»), модель может её выполнить. Поэтому звонки, сообщения,
     * отправка, открытие сайтов и контакты от AI выполняются, только если вы сами об этом попросили в этой фразе.
     */
    fun guardDeviceActions(plan: AssistantPlan, userText: String): AssistantPlan {
        val rejected = ArrayList(plan.rejected)
        val n = ai.nova.core.nlp.RuTokenizer.normalize(userText)
        // Записи уходят из приложения, только если вы сами попросили отправить: подсказка из заметки не считается.
        val wantsShare = Regex("""отправ|перешл|подел|скинь|пошли""").containsMatchIn(n)
        val kept = plan.actions.filter { a ->
            if (a is AssistantAction.ShareNote && !wantsShare) {
                rejected += "AI предложил отправить запись, о которой вы не просили — не выполняю"
                return@filter false
            }
            val cmd = (a as? AssistantAction.Device)?.command ?: return@filter true
            if (cmd is DeviceCommand.WebSearch) {
                rejected += "поиск в интернете Нова делает сама, без открытия браузера"
                return@filter false
            }
            val ok = DeviceGuard.allowed(cmd, userText)
            if (!ok) rejected += "AI предложил действие, о котором вы не просили — не выполняю"
            ok
        }
        return if (kept.size == plan.actions.size) plan else plan.copy(actions = kept, rejected = rejected)
    }

    /** Какой из вариантов имелся в виду: похожее название и никакой неоднозначности. */
    fun matchOptionByTitle(text: String, options: List<RecordRef>): Int? {
        val q = TextAnalysis.stems(text)
        if (q.isEmpty()) return null
        val scored = options.mapIndexed { i, o ->
            val t = TextAnalysis.stems(o.title)
            i to q.count { s -> t.any { TextAnalysis.stemSimilarity(s, it) >= 0.7 } }.toDouble() / q.size
        }.sortedByDescending { it.second }
        val best = scored.firstOrNull() ?: return null
        val second = scored.getOrNull(1)
        return if (best.second >= 0.5 && (second == null || best.second > second.second)) best.first else null
    }

    /** Подставить выбранную запись в цель действия. */
    fun withTarget(action: AssistantAction, id: String): AssistantAction = when (action) {
        is AssistantAction.AppendNote -> action.copy(target = action.target.withId(id), splitQueryFromContent = false)
        is AssistantAction.UpdateNote -> action.copy(target = action.target.withId(id))
        is AssistantAction.DeleteNote -> action.copy(target = action.target.withId(id))
        is AssistantAction.ShareNote -> action.copy(target = action.target.withId(id), last = null)
        is AssistantAction.CompleteTask -> action.copy(target = action.target.withId(id))
        is AssistantAction.DeleteTask -> action.copy(target = action.target.withId(id))
        is AssistantAction.CancelReminder -> action.copy(target = action.target.withId(id))
        is AssistantAction.RescheduleReminder -> action.copy(target = action.target.withId(id))
        is AssistantAction.RescheduleTask -> action.copy(target = action.target.withId(id))
        is AssistantAction.ForgetMemory -> action.copy(target = action.target.withId(id))
        else -> action
    }
}
