package ai.nova.desktop

import ai.nova.core.util.Logger
import com.sun.jna.Native
import com.sun.jna.Platform
import com.sun.jna.Pointer
import com.sun.jna.platform.win32.WinUser
import com.sun.jna.win32.StdCallLibrary
import java.util.concurrent.atomic.AtomicReference

/**
 * Глобальные сочетания клавиш: Нова отвечает из любой программы, даже когда свёрнута в трей.
 *
 * Сочетание задаётся строкой из настроек ([HotkeyCombo.parse]) — «Ctrl+Alt+Space» спрашивает,
 * «Ctrl+Alt+D» диктует в активное окно. На Windows это `RegisterHotKey`: система сама присылает
 * сообщение в наш поток; на других системах глобальные сочетания требуют отдельных прав
 * (macOS — «Универсальный доступ»), поэтому там те же действия живут в меню значка в трее.
 *
 * Почему сочетания не работали: регистрация шла в фоновом потоке, и если хоть одно из двух
 * сочетаний занимала другая программа, второе молча не включалось, а человеку об этом никто не
 * говорил. Теперь занятое сочетание не мешает остальным, а причина видна в настройках.
 */
class GlobalHotkey(private val bindings: List<Binding>) {

    /** Одно сочетание. [label] — как оно записано в настройках, для журнала и настроек. */
    data class Binding(val id: Int, val combo: HotkeyCombo, val label: String, val onPress: () -> Unit)

    /** Что получилось при запуске: видно в настройках, а не только в журнале. */
    enum class State { IDLE, ON, PARTIAL, FAILED, UNSUPPORTED }

    private val _state = AtomicReference(State.IDLE)
    val state: State get() = _state.get()

    /** Пояснение для настроек: что именно не занялось. */
    @Volatile
    var problem: String? = null
        private set

    private fun setState(value: State, why: String? = null) {
        _state.set(value)
        problem = why
        lastState = value
        lastProblem = why
    }

    private var running = false
    private var worker: Thread? = null

    /** Сочетания работают только там, где их умеет зарегистрировать система. */
    val available: Boolean get() = Platform.isWindows()

    /** Запускает ожидание сочетаний. Возвращает false, если система не поддерживает или всё занято. */
    fun start(): Boolean {
        if (!available) {
            setState(State.UNSUPPORTED, "Глобальные сочетания есть в версии для Windows. Здесь те же действия — в меню значка.")
            return false
        }
        if (running) return true
        paused = false
        running = true
        val thread = Thread({ loop() }, "nova-hotkey").apply { isDaemon = true }
        worker = thread
        thread.start()
        return true
    }

    fun stop() {
        running = false
        // Сообщение WM_QUIT выводит поток из GetMessage — иначе он так и висел бы до выхода из программы.
        threadId?.let { id -> runCatching { User32Ex.INSTANCE.PostThreadMessageW(id, WM_QUIT, null, null) } }
        worker = null
    }

    private fun loop() {
        try {
            val lib = User32Ex.INSTANCE
            // Регистрация в этом же потоке: сообщения о сочетаниях приходят именно ему.
            val registered = bindings.filter { b -> lib.RegisterHotKey(null, b.id, b.combo.modifiers, b.combo.key) }.toMutableList()
            if (registered.isEmpty()) {
                setState(
                    State.FAILED,
                    "Сочетания заняты другой программой — вызов из других окон выключен. Смените их в настройках.",
                )
                Logger.w("Hotkey", problem!!)
                return
            }
            report(registered)
            // GetCurrentThreadId живёт в kernel32, а не в user32: раньше поток сочетаний падал
            // с UnsatisfiedLinkError, и глобальные клавиши не включались вовсе.
            threadId = Kernel32Ex.INSTANCE.GetCurrentThreadId()
            try {
                val msg = WinUser.MSG()
                while (running) {
                    val result = lib.GetMessageW(msg, null, 0, 0)
                    if (result <= 0) break
                    // Настройки просят отпустить клавиши, пока человек записывает новое сочетание:
                    // зарегистрированное системой сочетание до окна просто не доходит.
                    if (msg.message == WM_PAUSE) {
                        if (paused) {
                            registered.forEach { runCatching { lib.UnregisterHotKey(null, it.id) } }
                            registered.clear()
                        } else {
                            bindings.forEach { b ->
                                if (lib.RegisterHotKey(null, b.id, b.combo.modifiers, b.combo.key)) registered.add(b)
                            }
                            report(registered)
                        }
                        continue
                    }
                    if (msg.message != WM_HOTKEY) continue
                    val id = runCatching { msg.wParam.toInt() }.getOrNull()
                    registered.firstOrNull { it.id == id }?.let { press(it) }
                }
            } finally {
                registered.forEach { runCatching { lib.UnregisterHotKey(null, it.id) } }
            }
        } catch (e: Throwable) {
            setState(State.FAILED, "Глобальные сочетания не запустились: ${e.message ?: e::class.simpleName}")
            Logger.w("Hotkey", "Глобальные сочетания не запустились", e)
        } finally {
            running = false
        }
    }

    private fun press(binding: Binding) {
        runCatching { binding.onPress() }
            .onFailure { Logger.e("Hotkey", "Сочетание ${binding.label} не сработало", it) }
    }

    private fun report(registered: List<Binding>) {
        registered.forEach { Logger.i("Hotkey", "Глобальное сочетание ${it.label} включено") }
        val missing = bindings.filterNot { b -> registered.any { it.id == b.id } }
        if (missing.isEmpty()) {
            setState(State.ON)
        } else {
            setState(State.PARTIAL, "Не заняли сочетания: ${missing.joinToString { it.label }} — их использует другая программа")
            Logger.w("Hotkey", problem!!)
        }
    }

    /** Своя граница Win32: регистрация и очередь сообщений — из user32. */
    private interface User32Ex : StdCallLibrary {
        fun RegisterHotKey(hWnd: Pointer?, id: Int, fsModifiers: Int, vk: Int): Boolean
        fun UnregisterHotKey(hWnd: Pointer?, id: Int): Boolean
        fun GetMessageW(msg: WinUser.MSG, hWnd: Pointer?, min: Int, max: Int): Int
        fun PostThreadMessageW(idThread: Int, msg: Int, wParam: Pointer?, lParam: Pointer?): Boolean

        companion object {
            val INSTANCE: User32Ex = Native.load("user32", User32Ex::class.java)
        }
    }

    /** GetCurrentThreadId — из kernel32: в user32 такой функции нет. */
    private interface Kernel32Ex : StdCallLibrary {
        fun GetCurrentThreadId(): Int

        companion object {
            val INSTANCE: Kernel32Ex = Native.load("kernel32", Kernel32Ex::class.java)
        }
    }

    companion object {
        private const val WM_HOTKEY = 0x0312
        private const val WM_QUIT = 0x0012
        /** Своё сообщение потоку сочетаний: «отпусти клавиши» / «займи снова». */
        private const val WM_PAUSE = 0x0400 + 1

        /** Id сочетаний в диапазоне приложения: 0x0000–0xBFFF. */
        const val ID_ASK = 0x4E56
        const val ID_DICTATE = 0x4E57

        /** Сочетание по умолчанию, если настройка не разобралась. */
        val DEFAULT_ASK: HotkeyCombo = HotkeyCombo(HotkeyCombo.WIN_CONTROL or HotkeyCombo.WIN_ALT or HotkeyCombo.WIN_NOREPEAT, 0x20)
        val DEFAULT_DICTATE: HotkeyCombo = HotkeyCombo(HotkeyCombo.WIN_CONTROL or HotkeyCombo.WIN_ALT or HotkeyCombo.WIN_NOREPEAT, 0x44)

        @Volatile
        private var threadId: Int? = null

        /** Сочетания отпущены, пока человек записывает новое. */
        @Volatile
        private var paused: Boolean = false

        /**
         * Отпустить сочетания на время записи нового: иначе занятое системой сочетание до окна
         * не доходит и записать его в настройках невозможно. Возврат — [resume].
         */
        fun pause() {
            if (!Platform.isWindows() || paused) return
            paused = true
            threadId?.let { id -> runCatching { User32Ex.INSTANCE.PostThreadMessageW(id, WM_PAUSE, null, null) } }
        }

        /** Снова занять сочетания — уже с новыми значениями из настроек. */
        fun resume() {
            if (!Platform.isWindows() || !paused) return
            paused = false
            threadId?.let { id -> runCatching { User32Ex.INSTANCE.PostThreadMessageW(id, WM_PAUSE, null, null) } }
        }

        /** Последний исход запуска: его показывает раздел «Горячие клавиши» в настройках. */
        @Volatile
        var lastState: State = State.IDLE
            private set

        @Volatile
        var lastProblem: String? = null
            private set
    }
}
