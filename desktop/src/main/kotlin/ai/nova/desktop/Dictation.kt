package ai.nova.desktop

import ai.nova.core.model.NoteKind
import ai.nova.core.util.Logger
import ai.nova.desktop.voice.VoiceController
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * Диктовка в чужое окно: человек говорит, Нова распознаёт и вставляет текст туда, где стоит курсор —
 * в письмо, документ, чат. Отдельного разрешения не нужно: текст кладётся в буфер и вставляется
 * через Ctrl+V, поэтому работает в любой программе.
 *
 * Окно диктовки не забирает фокус, так что набор идёт в то приложение, где человек работает.
 */
class Dictation(private val c: DesktopContainer) {
    sealed interface State {
        data object Idle : State
        /** [percent] null — модель загружается в память без процентов. */
        data class Preparing(val percent: Int?) : State
        data class Listening(val level: Float, val partial: String, val said: String) : State
        /** Диктовка закончена: окно остаётся с полным текстом, чтобы его можно было прочитать и сохранить. */
        data class Done(val text: String, val saved: Boolean) : State
        data class Error(val message: String) : State
    }

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state
    private var job: Job? = null

    /** Идёт диктовка прямо сейчас. */
    val active: Boolean get() = job?.isActive == true

    /** Пункт трея и сочетание клавиш: начать диктовать или закончить. */
    fun toggle() {
        when {
            active -> stop()
            // Окно с готовым текстом закрываем тем же сочетанием, а не начинаем диктовку заново.
            _state.value is State.Done -> _state.value = State.Idle
            else -> start()
        }
    }

    fun stop() {
        runCatching { c.voice.input.stop() }
    }

    fun start() {
        if (active) return
        // Микрофон один: голосовой диалог, ожидание имени и диктовка не могут идти одновременно.
        if (c.voice.state.value !is VoiceController.State.Idle) c.voice.stopAll()
        val wakeWord = c.settings.value.wakeWord
        if (wakeWord) c.voice.stopWakeWord()
        // Окно, в которое вернётся текст: запоминаем до того, как что-то покажем.
        val target = SystemPaste.foregroundWindow()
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
                val said = StringBuilder()
                _state.value = State.Listening(0f, "", "")
                input.dictate(
                    onPhrase = { phrase ->
                        said.append(phrase).append(' ')
                        // Вставляем каждый готовый кусок сразу: человек видит текст у себя в окне.
                        SystemPaste.paste("$phrase ", target)
                        _state.value = State.Listening(0f, "", said.toString().trim())
                    },
                    onState = { level, partial ->
                        _state.value = State.Listening(level, partial, said.toString().trim())
                    },
                )
                val transcript = said.toString().trim()
                if (transcript.isBlank()) {
                    _state.value = State.Idle
                } else {
                    // Текст уже вставлен в чужое окно, но диктовку не теряем: кладём её в заметки,
                    // чтобы её можно было найти позже и прочитать целиком.
                    val title = "Диктовка " + c.time.now().atZone(c.time.zone()).format(TITLE_TIME)
                    val saved = runCatching {
                        c.store.notes.create(NoteKind.NOTE, title, transcript)
                    }.onFailure { Logger.w("Dictation", "Не удалось сохранить диктовку в заметки", it) }.isSuccess
                    _state.value = State.Done(transcript, saved)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Logger.e("Dictation", "Диктовка не удалась", e)
                fail("Диктовка не сработала: ${e.message ?: e::class.simpleName}")
            } finally {
                // Ожидание имени возвращаем при любом исходе: микрофон снова свободен.
                if (wakeWord) c.voice.startWakeWord()
            }
        }
    }

    private fun fail(message: String) {
        _state.value = State.Error(message)
        c.scope.launch {
            kotlinx.coroutines.delay(6_000)
            if (_state.value is State.Error) _state.value = State.Idle
        }
    }

    private companion object {
        val TITLE_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM HH:mm")
    }
}
