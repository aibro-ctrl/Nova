package ai.nova.app.voice

import ai.nova.core.voice.ListenOptions

/**
 * Параметры запроса распознавания, собранные чистыми значениями: провайдер только раскладывает их по Intent.
 *
 * Две ошибки, которые здесь исправлены:
 *  - «Сколько тишины считать концом фразы» Google читает через getIntExtra. Мы клали Long, сервис падал
 *    в ClassCastException и брал 0 — фраза обрывалась на первом вдохе, половина сказанного терялась.
 *  - Google играет «дзынь» при начале и при ошибке распознавания, и ключ MUTE_AUDIO_BEEPS его
 *    на практике не выключает (проверено на телефоне). Поэтому тишину обеспечивает ListeningBeepSilencer.
 */
internal object RecognitionExtras {
    const val COMPLETE_SILENCE = "android.speech.extras.SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS"
    const val POSSIBLY_COMPLETE_SILENCE = "android.speech.extras.SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS"
    const val MINIMUM_LENGTH = "android.speech.extras.SPEECH_INPUT_MINIMUM_LENGTH_MILLIS"
    const val MAX_RESULTS = "android.speech.extra.MAX_RESULTS"
    const val BIASING = "android.speech.extra.BIASING_STRINGS"

    /** Ключ Google: не играть звук при старте и при ошибке распознавания. */
    const val MUTE_AUDIO_BEEPS = "com.google.recognition.extra.MUTE_AUDIO_BEEPS"

    /** Окно до первого слова: успевает и нажать на сферу, и заговорить. */
    private const val SPEECH_START_WINDOW_MS = 6000

    /** Числовые параметры. Именно Int: Long сервис не читает. */
    fun numbers(options: ListenOptions): Map<String, Int> {
        val silence = options.silenceMillis.coerceIn(500L, 10_000L)
        return mapOf(
            COMPLETE_SILENCE to silence.toInt(),
            POSSIBLY_COMPLETE_SILENCE to (silence * 3 / 4).toInt(),
            // Сколько ждать начала речи, прежде чем решить, что человек промолчал. Проверено на телефоне:
            // это не «минимальная длина фразы», а окно до первого слова — с 1,2 с Нова замолкала раньше,
            // чем человек успевал заговорить, и на любой запрос отвечала «не расслышала».
            MINIMUM_LENGTH to SPEECH_START_WINDOW_MS,
            // Лишние варианты для диктовки вредны: из них выбирался «понятный» текст, а не сказанный.
            MAX_RESULTS to if (options.freeForm) 1 else 5,
        )
    }

    /** Подсказки слов: для свободной речи пусто, иначе имя ассистента и частые команды. */
    fun biasing(options: ListenOptions): List<String> =
        if (options.freeForm) emptyList() else options.biasing.filter { it.isNotBlank() }

    /** Глушить звуки распознавателя, когда «Звук микрофона» выключен. */
    fun muteBeeps(options: ListenOptions): Boolean = !options.cueSounds
}
