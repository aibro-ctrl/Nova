package ai.nova.wear

import android.content.Context
import android.content.Intent
import android.os.Build
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.os.Bundle

/**
 * Микрофон часов: распознавание речи без экрана и без нажатий.
 *
 * Одна короткая сессия — одна фраза: система слушает, пока человек говорит, и сама заканчивает
 * по тишине. Кто именно слушает (ждём имя «Нова» или целую команду) решает вызывающий.
 */
class WatchVoice(private val context: Context) {

    private var recognizer: SpeechRecognizer? = null

    fun available(): Boolean = runCatching { SpeechRecognizer.isRecognitionAvailable(context) }.getOrDefault(false)

    /**
     * Слушать одну фразу.
     * [onPartial] — что слышно по мере речи (по нему ловим имя «Нова»),
     * [onResult] — итог или null, если ничего не разобрали,
     * [onError] — код ошибки [SpeechRecognizer], чтобы вызывающий решил, продолжать ли.
     */
    fun listen(
        onPartial: (String) -> Unit = {},
        onResult: (String?) -> Unit,
        onError: (Int) -> Unit = {},
        /** Громкость голоса 0…1 — по ней сфера «дышит», пока человек говорит. */
        onLevel: (Float) -> Unit = {},
    ) {
        stop()
        if (!available()) {
            onError(SpeechRecognizer.ERROR_CLIENT)
            return
        }
        val engine = SpeechRecognizer.createSpeechRecognizer(context)
        recognizer = engine
        engine.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) = Unit

            override fun onBeginningOfSpeech() = Unit

            override fun onRmsChanged(rmsdB: Float) {
                // Шкала распознавателя примерно −2…10 дБ: приводим к 0…1, чтобы сфера оживала от голоса.
                onLevel(((rmsdB + 2f) / 12f).coerceIn(0f, 1f))
            }

            override fun onBufferReceived(buffer: ByteArray?) = Unit

            override fun onEndOfSpeech() = Unit

            override fun onError(error: Int) {
                release()
                onError(error)
            }

            override fun onResults(results: Bundle?) {
                val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                release()
                onResult(text)
            }

            override fun onPartialResults(partialResults: Bundle?) {
                partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()
                    ?.let(onPartial)
            }

            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })
        runCatching { engine.startListening(intent()) }
            .onFailure {
                release()
                onError(SpeechRecognizer.ERROR_CLIENT)
            }
    }

    fun stop() {
        runCatching { recognizer?.cancel() }
        release()
    }

    private fun release() {
        runCatching { recognizer?.destroy() }
        recognizer = null
    }

    private fun intent() = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ru-RU")
        putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        // На часах запрос уходит в Google-приложение на самих часах: без интернета оно
        // попробует офлайн-модель и честно вернёт ошибку, если её нет.
        if (Build.VERSION.SDK_INT >= 23) putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, false)
    }
}
