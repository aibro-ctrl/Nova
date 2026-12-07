package ai.nova.desktop

import ai.nova.core.assistant.RuFormat
import ai.nova.core.model.NoteKind
import ai.nova.core.util.Logger
import ai.nova.desktop.voice.VoiceController
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * Заметки встречи: пока идёт разговор, Нова слушает и расшифровывает его локально (Vosk, без интернета).
 * По кнопке «Стоп и сохранить» расшифровка превращается в заметку: сверху — короткое резюме от модели,
 * ниже — полный текст. Так не нужно ничего печатать по ходу встречи.
 *
 * Это не диктовка: текст никуда не вставляется, он собирается в памяти и остаётся заметкой.
 */
class MeetingNotes(private val c: DesktopContainer) {
    sealed interface State {
        data object Idle : State
        /** [percent] null — модель загружается в память без процентов. */
        data class Preparing(val percent: Int?) : State
        data class Recording(val text: String, val level: Float, val startedAt: Long) : State
        data class Saving(val text: String) : State
        data class Saved(val title: String, val summary: String?, val words: Int) : State
        data class Error(val message: String) : State
    }

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state
    private var job: Job? = null

    /** Просят сохранить: запись остановится и превратится в заметку. */
    @Volatile private var saveRequested = false

    val active: Boolean get() = job?.isActive == true

    fun start() {
        if (active) return
        saveRequested = false
        // Микрофон один: разговор с Новой, ожидание имени и диктовка на время записи уступают.
        if (c.voice.state.value !is VoiceController.State.Idle) c.voice.stopAll()
        val wakeWord = c.settings.value.wakeWord
        if (wakeWord) c.voice.stopWakeWord()
        if (c.dictation.active) c.dictation.stop()
        val input = c.voice.input
        _state.value = State.Preparing(null)
        job = c.scope.launch(Dispatchers.IO) {
            try {
                if (input.modelDir() == null) {
                    _state.value = State.Preparing(0)
                    if (!input.ensureModel { _state.value = State.Preparing(it) }) {
                        fail("Модель речи не скачалась. Проверьте интернет и попробуйте ещё раз.")
                        return@launch
                    }
                }
                if (!input.hasMicrophone()) {
                    fail("Микрофон не найден. Проверьте, что он подключён и разрешён приложениям.")
                    return@launch
                }
                if (!input.loaded && !input.prepare()) {
                    fail("Модель речи повреждена. Переустановите Нова.")
                    return@launch
                }
                val started = c.time.now().toEpochMilli()
                val text = StringBuilder()
                _state.value = State.Recording("", 0f, started)
                input.dictate(
                    onPhrase = { phrase ->
                        if (text.isNotEmpty()) text.append(' ')
                        text.append(phrase)
                        _state.value = State.Recording(text.toString(), 0f, started)
                    },
                    onState = { level, _ ->
                        val current = (_state.value as? State.Recording)?.text ?: text.toString()
                        _state.value = State.Recording(current, level, started)
                    },
                    // Паузы во встрече — норма: запись идёт, пока человек не нажмёт «Стоп».
                    endSilenceMs = 60 * 60_000,
                    maxMs = 60 * 60_000,
                )
                val transcript = text.toString().trim()
                if (!saveRequested) {
                    _state.value = State.Idle
                    return@launch
                }
                if (transcript.isBlank()) {
                    fail("Ничего не расслышала: запись пустая, заметку не создала.")
                    return@launch
                }
                _state.value = State.Saving(transcript)
                // Резюме — только если модель настроена; без неё заметка всё равно сохранится.
                val summary = c.summarize(transcript)
                val now = c.time.now()
                val title = "Встреча " + RuFormat.stamp(now, c.time.zone(), now.atZone(c.time.zone()).toLocalDate())
                val body = buildString {
                    if (summary != null) {
                        append("Кратко\n").append(summary).append("\n\nРасшифровка\n")
                    }
                    append(transcript)
                }
                c.store.notes.create(NoteKind.NOTE, title, body, listOf("встреча"))
                Logger.i("Notes", "Заметка встречи сохранена: ${transcript.length} символов")
                _state.value = State.Saved(title, summary, transcript.split(Regex("\\s+")).count { it.isNotBlank() })
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Logger.e("Notes", "Запись встречи не удалась", e)
                fail("Запись не удалась: ${e.message ?: e::class.simpleName}")
            } finally {
                // Запись закончилась — возвращаем ожидание имени, если оно было включено.
                if (wakeWord) c.voice.startWakeWord()
            }
        }
    }

    /** Остановить запись и сохранить заметку. */
    fun stopAndSave() {
        if (!active) return
        saveRequested = true
        _state.value = State.Saving((_state.value as? State.Recording)?.text.orEmpty())
        runCatching { c.voice.input.stop() }
    }

    /** Остановить запись без сохранения. */
    fun discard() {
        saveRequested = false
        runCatching { c.voice.input.stop() }
        _state.value = State.Idle
    }

    /** Убрать окно после сохранения: следующая встреча начинается с чистого листа. */
    fun reset() {
        if (active) return
        _state.value = State.Idle
    }

    private fun fail(message: String) {
        _state.value = State.Error(message)
    }
}
