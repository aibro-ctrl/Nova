package ai.nova.core.assistant

/**
 * «Нова, выключись»: ползунок «Слышать Нову без нажатия» гаснет, микрофон освобождается,
 * и дальше Нова отвечает только на нажатие сферы.
 */
internal fun AssistantEngine.voiceSwitchTurn(text: String, cfg: AssistantSettings): AssistantReply? {
    if (!VoiceSwitchCommands.isSleepRequest(text)) return null
    if (!cfg.wakeWord) return AssistantReply("Я и так слушаю только по нажатию сферы.", endsDialog = true)
    runCatching { onWakeWordOff() }
    return AssistantReply(
        "Выключаюсь. Фоновое ожидание и микрофон освободила — услышу вас, когда нажмёте на сферу.",
        endsDialog = true,
        changedData = true,
    )
}
