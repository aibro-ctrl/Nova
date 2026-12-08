/** Возможности телефона: сообщения, экран, контакты, места и таймеры. */

package ai.nova.core.skills

import ai.nova.core.assistant.AssistantAction
import ai.nova.core.assistant.AssistantPlan
import ai.nova.core.assistant.AssistantSettings
import ai.nova.core.assistant.DeviceCommand
import ai.nova.core.assistant.DevicePhrases
import ai.nova.core.assistant.LocalCommandParser
import ai.nova.core.assistant.LockPolicy
import ai.nova.core.assistant.SkillAccess
import ai.nova.core.assistant.RuFormat
import ai.nova.core.finance.FinanceAnswers
import ai.nova.core.finance.FinanceSummary
import ai.nova.core.nlp.RuStemmer
import ai.nova.core.nlp.RuTokenizer
import ai.nova.core.util.Logger
import ai.nova.core.util.TimeSource
import io.ktor.client.HttpClient
import kotlinx.coroutines.CancellationException
import java.time.Duration
import java.time.LocalDate
import java.time.ZoneId

internal suspend fun Skills.runReadMessages(
    cmd: SkillCommand.ReadMessages,
    cfg: AssistantSettings,
    ai: SkillAi?,
): SkillOutcome? = run {
     readMessages(cmd.from)
}

internal suspend fun Skills.runReplyMessage(
    cmd: SkillCommand.ReplyMessage,
    cfg: AssistantSettings,
    ai: SkillAi?,
): SkillOutcome? = run {
     replyMessage(cmd)
}

internal suspend fun Skills.runScreen(
    cmd: SkillCommand.Screen,
    cfg: AssistantSettings,
    ai: SkillAi?,
): SkillOutcome? = run {
     screen(cmd.mode, cfg, ai)
}

internal suspend fun Skills.runContactNumber(
    cmd: SkillCommand.ContactNumber,
    cfg: AssistantSettings,
    ai: SkillAi?,
): SkillOutcome? = run {
     contact(cmd.name)
}

internal suspend fun Skills.runWhereAmI(
    cmd: SkillCommand.WhereAmI,
    cfg: AssistantSettings,
    ai: SkillAi?,
): SkillOutcome? = run {
     whereAmI()
}

internal suspend fun Skills.runFindPhone(
    cmd: SkillCommand.FindPhone,
    cfg: AssistantSettings,
    ai: SkillAi?,
): SkillOutcome? = run {
     SkillOutcome.Say(if (host.ringPhone()) "Я здесь! Звоню погромче — коснитесь уведомления, чтобы остановить." else "Я здесь!")
}

internal suspend fun Skills.runTimersLeft(
    cmd: SkillCommand.TimersLeft,
    cfg: AssistantSettings,
    ai: SkillAi?,
): SkillOutcome? = run {
     timersLeft()
}

internal suspend fun Skills.runTimersCancel(
    cmd: SkillCommand.TimersCancel,
    cfg: AssistantSettings,
    ai: SkillAi?,
): SkillOutcome? = run {
    // «Отмени таймер на 5 минут» — ищем таймер по длительности, а не по названию.
    val seconds = cmd.label?.let { DevicePhrases.duration(it) }
    val n = if (seconds != null) {
        val active = host.timers().filter { it.endsAt.isAfter(time.now()) }
        val byLength = active.filter { it.seconds == seconds }.ifEmpty { active.takeIf { it.size == 1 && it.single().seconds == 0 }.orEmpty() }
        byLength.count { host.cancelTimer(it.id) }
    } else host.cancelTimers(cmd.label)
    SkillOutcome.Say(
        when {
            n > 0 -> "Отменила ${if (n == 1) "таймер" else RuFormat.count(n, "таймер", "таймера", "таймеров")}."
            // Таймер уже прозвенел и убран из списка — глушим его сигнал, если он ещё звенит.
            host.stopRing() -> "Выключила сигнал таймера."
            else -> "Активных таймеров нет."
        },
    )
}

internal suspend fun Skills.runTimersExtend(
    cmd: SkillCommand.TimersExtend,
    cfg: AssistantSettings,
    ai: SkillAi?,
): SkillOutcome? = run {
    val now = time.now()
    val active = host.timers().filter { it.endsAt.isAfter(now) }.sortedBy { it.endsAt }
    if (active.isEmpty()) return SkillOutcome.Say("Активных таймеров нет — продлевать нечего.")
    // При нескольких таймерах продлеваем ближайший и называем его: так предсказуемее.
    val target = active.first()
    val updated = host.extendTimer(target.id, cmd.seconds)
        ?: return SkillOutcome.Say("Не получилось продлить таймер — попробуйте ещё раз.")
    val label = target.label.takeIf { it.isNotBlank() }?.let { " «$it»" }.orEmpty()
    val left = Skills.durationText(Duration.between(now, updated.endsAt))
    SkillOutcome.Say("Продлила таймер$label на ${DevicePhrases.describeDuration(cmd.seconds)} — осталось $left.")
}

internal suspend fun Skills.runSavePlace(
    cmd: SkillCommand.SavePlace,
    cfg: AssistantSettings,
    ai: SkillAi?,
): SkillOutcome? = run {
    val p = host.savePlace(cmd.name) ?: return SkillOutcome.Say("Не удалось определить, где вы. Включите геолокацию и повторите.", permission = Permission.LOCATION)
    SkillOutcome.Say("Запомнила: здесь — ${Skills.placeTitle(p.name)}. Теперь можно говорить «напомни, когда буду ${Skills.placeWhen(p.name)}…».")
}

internal suspend fun Skills.runPlaceRemind(
    cmd: SkillCommand.PlaceRemind,
    cfg: AssistantSettings,
    ai: SkillAi?,
): SkillOutcome? = run {
     placeRemind(cmd)
}

internal suspend fun Skills.runListPlaces(
    cmd: SkillCommand.ListPlaces,
    cfg: AssistantSettings,
    ai: SkillAi?,
): SkillOutcome? = run {
     listPlaces()
}

internal fun Skills.matches(sender: String, who: String): Boolean {
        val s = RuTokenizer.normalize(sender)
        val w = RuTokenizer.normalize(who).trim()
        if (w.isEmpty()) return false
        if (s.contains(w)) return true
        val ws = RuStemmer.stem(w).take(maxOf(3, w.length - 2))
        return s.split(Regex("""[\s,.:]+""")).any { part -> part.isNotEmpty() && (RuStemmer.stem(part).startsWith(ws) || part.startsWith(ws)) }
    }

internal suspend fun Skills.readMessages(from: String?): SkillOutcome {
        val all = host.messages()
        val filtered = if (from == null) all else all.filter { matches(it.sender, from) || matches(it.app, from) }
        if (filtered.isEmpty()) return SkillOutcome.Say(if (from == null) "Новых сообщений нет." else "От «$from» новых сообщений нет.")
        val list = filtered.take(6)
        val bySender = list.groupBy { it.sender }
        val lines = bySender.entries.map { (sender, msgs) ->
            "$sender (${msgs.first().app}): " + msgs.take(3).reversed().joinToString(" · ") { it.text.take(200) }
        }
        replyTarget = list.first().takeIf { it.canReply }
        val ask = replyTarget?.let { "\nЧтобы ответить ${it.sender}, скажите «ответь: …»." } ?: ""
        val head = if (filtered.size == 1) "Сообщение" else "Сообщений: ${filtered.size}"
        return SkillOutcome.Say("$head.\n" + lines.joinToString("\n") + ask, followUp = replyTarget != null)
    }

internal suspend fun Skills.replyMessage(cmd: SkillCommand.ReplyMessage): SkillOutcome {
        val all = host.messages()
        val pronouns = setOf("ему", "ей", "им", "ней", "нему", "им всем")
        var target: IncomingMessage? = null
        var text = cmd.text
        val to = cmd.to?.let { RuTokenizer.normalize(it).trim(' ', ',', ':', '.', '!') }?.takeIf { it.isNotEmpty() && it !in pronouns }
        if (to != null) {
            target = all.firstOrNull { it.canReply && matches(it.sender, to) }
            if (target == null) {
                // «ответь маме: скоро буду» — адресат назван явно, но его сообщения нет: не отправляем кому попало.
                if (cmd.explicitTo || all.any { matches(it.sender, to) }) {
                    return SkillOutcome.Say("Не нашла сообщения от «${cmd.to.trim(' ', ',', ':')}», на которое можно ответить. Скажите «прочитай сообщения».")
                }
                // «ответь буду через 10 минут» — первое слово не имя: весь текст — ответ.
                text = cmd.raw
            }
        }
        target = target ?: replyTarget?.let { rt -> all.firstOrNull { it.key == rt.key } ?: rt } ?: all.firstOrNull { it.canReply }
        if (target == null) return SkillOutcome.Say("Не нашла сообщение, на которое можно ответить. Скажите «прочитай сообщения».")
        if (text.isBlank()) {
            replyTarget = target
            awaitReply = true
            return SkillOutcome.Say("Что ответить ${target.sender}?", followUp = true)
        }
        val ok = host.reply(target, text.replaceFirstChar { it.uppercase() })
        replyTarget = null
        return SkillOutcome.Say(if (ok) "Ответила ${target.sender} в ${target.app}: «${text.replaceFirstChar { it.uppercase() }}»." else "Не получилось ответить в ${target.app} — это приложение не даёт отвечать из уведомления.")
    }

    // ------------------------------------------------------------------ Экран

internal suspend fun Skills.screen(mode: ScreenMode, cfg: AssistantSettings, ai: SkillAi?): SkillOutcome {
        val text = host.screenText()?.trim().orEmpty()
        if (text.length < 3) return SkillOutcome.Say("На экране нет текста, который я могу прочитать — или это приложение банка, кошелька или паролей: их экран я не читаю.")
        val clipped = text.take(6000)
        if (mode != ScreenMode.READ && !host.screenAiAllowed()) {
            return SkillOutcome.Say(
                "Для пересказа и перевода текст экрана уходит облачному AI — это могут быть чужие данные. " +
                    "Разрешите это в Настройки → Безопасность → «Экран в облачный AI» или скажите «прочитай экран».",
            )
        }
        when (mode) {
            ScreenMode.READ -> return SkillOutcome.Say(clipped.take(900))
            ScreenMode.SUMMARY -> {
                val out = ai?.invoke("Кратко перескажи по-русски текст с экрана телефона: 2–4 предложения, без вступлений.", clipped, 400)
                return SkillOutcome.Say(out?.takeIf { it.isNotBlank() } ?: ("Без AI могу только прочитать начало: " + clipped.take(500)))
            }
            ScreenMode.TRANSLATE -> {
                val out = ai?.invoke("Переведи текст с экрана телефона на русский язык. Ответь только переводом.", clipped, 900)
                return SkillOutcome.Say(out?.takeIf { it.isNotBlank() } ?: "Чтобы переводить экран, подключите облачный AI в настройках.")
            }
        }
    }

    // ------------------------------------------------------------------ Контакты

internal suspend fun Skills.contact(name: String): SkillOutcome {
        val c = host.contact(name) ?: return SkillOutcome.Say("Не нашла «$name» в контактах.")
        if (c.phones.isEmpty()) return SkillOutcome.Say("У контакта ${c.name} нет номера.")
        val list = c.phones.distinct().take(3).joinToString(", ") { Skills.spacedPhone(it) }
        return SkillOutcome.Say("${c.name}: $list.")
    }

    // ------------------------------------------------------------------ Календарь

internal fun Skills.timersLeft(): SkillOutcome {
        val now = time.now()
        val list = host.timers().filter { it.endsAt.isAfter(now) }.sortedBy { it.endsAt }
        if (list.isEmpty()) return SkillOutcome.Say("Активных таймеров нет.")
        return SkillOutcome.Say(list.joinToString("\n") { t ->
            val left = Duration.between(now, t.endsAt)
            val label = t.label.takeIf { it.isNotBlank() }?.let { "«$it»: " } ?: if (list.size > 1) "" else "Осталось "
            "$label${Skills.durationText(left)}"
        })
    }

    // ------------------------------------------------------------------ Места

internal suspend fun Skills.placeRemind(cmd: SkillCommand.PlaceRemind): SkillOutcome {
        val known = host.places()
        val place = known.firstOrNull { it.name == cmd.place } ?: known.firstOrNull { RuStemmer.stem(it.name).take(4) == RuStemmer.stem(cmd.place).take(4) }
        if (place == null) {
            return SkillOutcome.Say("Я пока не знаю, где ${Skills.placeTitle(cmd.place)}. Когда будете там, скажите: «запомни, здесь ${Skills.placeSave(cmd.place)}» — и тогда поставлю напоминание.")
        }
        host.addPlaceReminder(cmd.text, place.name, cmd.onLeave) ?: return SkillOutcome.Say("Не получилось поставить напоминание по месту.")
        val whenText = if (cmd.onLeave) "когда уйдёте ${Skills.placeFrom(place.name)}" else "когда будете ${Skills.placeWhen(place.name)}"
        return SkillOutcome.Say("Напомню «${cmd.text}», $whenText.")
    }

    /**
     * «Где я?» — адрес по геолокации до улицы и ближайшего дома.
     * Нужно прежде всего тем, кто потерялся: адрес можно продиктовать прохожему или спасателям.
     */

    /**
     * «Где я?» — адрес по геолокации до улицы и ближайшего дома.
     * Нужно прежде всего тем, кто потерялся: адрес можно продиктовать прохожему или спасателям.
     */
internal suspend fun Skills.whereAmI(): SkillOutcome {
        val p = host.location() ?: return SkillOutcome.Say(
            "Не могу определить, где вы: включите геолокацию и спросите ещё раз.",
            permission = Permission.LOCATION,
        )
        val coords = coordinates(p)
        val svc = reverseGeo ?: return SkillOutcome.Say("Без интернета адрес не подскажу. Координаты: $coords.")
        val address = orNull { svc.address(p.lat, p.lon) }
            ?: return SkillOutcome.Say("Не получилось узнать адрес — связь слабая. Координаты: $coords.")
        val place = Skills.HelpPlace(address, coords, time.now())
        helpPlace = place
        // Близкие из контактов: без доступа к контактам список пустой и предложение просто короче.
        val relatives = orNull { host.contacts(4) }.orEmpty().filter { it.phones.isNotEmpty() }
        return SkillOutcome.Say(helpText(place, relatives), followUp = true, sensitive = true)
    }

    /** Адрес и что можно сделать дальше: скорая или близкий человек из контактов. */

    /** Адрес и что можно сделать дальше: скорая или близкий человек из контактов. */
internal fun Skills.helpText(h: Skills.HelpPlace, relatives: List<ContactInfo>): String = buildString {
        append("Вы сейчас здесь: ").append(h.address).append('.')
        append("\nКоординаты: ").append(h.coords).append(" — их можно продиктовать спасателям.")
        append("\n\nЕсли нужна помощь, скажите:")
        append("\n• «вызови скорую» — наберу 103;")
        append("\n• «позвони маме» — позвоню, «напиши маме» — отправлю адрес сообщением.")
        if (relatives.isNotEmpty()) append("\nБлизкие в контактах: ").append(relatives.joinToString(", ") { it.name }).append('.')
        else append("\nРазрешите доступ к контактам — и я смогу позвонить близкому.")
    }

internal fun Skills.coordinates(p: GeoPoint) = "%.5f, %.5f".format(java.util.Locale.US, p.lat, p.lon)

internal fun Skills.listPlaces(): SkillOutcome {
        val places = host.places()
        val reminders = host.placeReminders()
        if (places.isEmpty()) return SkillOutcome.Say("Я пока не знаю ваших мест. Скажите дома: «запомни, я дома».")
        val sb = StringBuilder("Места: " + places.joinToString(", ") { it.name } + ".")
        if (reminders.isNotEmpty()) sb.append("\nНапоминания по месту:\n" + reminders.joinToString("\n") { "• ${it.text} — ${if (it.onLeave) "уходя ${Skills.placeFrom(it.place)}" else Skills.placeWhen(it.place)}" })
        return SkillOutcome.Say(sb.toString())
    }

    // ------------------------------------------------------------------ Сказки
