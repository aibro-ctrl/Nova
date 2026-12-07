package ai.nova.desktop

import ai.nova.core.util.Logger
import com.sun.jna.Native
import com.sun.jna.Platform
import com.sun.jna.Pointer
import com.sun.jna.platform.win32.WinUser
import com.sun.jna.win32.StdCallLibrary

/**
 * Глобальные сочетания клавиш: Нова отвечает из любой программы, даже когда свёрнута в трей.
 *
 * Ctrl+Alt+Пробел — спросить, Ctrl+Alt+D — надиктовать в активное окно. На Windows это
 * `RegisterHotKey`: система сама присылает сообщение в поток. На других системах глобальные
 * сочетания требуют отдельных прав (macOS — «Универсальный доступ»), поэтому там те же действия
 * живут в меню значка в трее.
 */
class GlobalHotkey(private val bindings: List<Binding>) {

    /** Одно сочетание. [modifiers] и [key] — коды Win32, [label] — для журнала и подсказок в интерфейсе. */
    data class Binding(val id: Int, val modifiers: Int, val key: Int, val label: String, val onPress: () -> Unit)

    private var running = false
    private var worker: Thread? = null

    /** Сочетания работают только там, где их умеет зарегистрировать система. */
    val available: Boolean get() = Platform.isWindows()

    /** Запускает ожидание сочетаний. Возвращает false, если система не поддерживает или всё занято. */
    fun start(): Boolean {
        if (!available || running) return false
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
        val lib = User32Ex.INSTANCE
        // Регистрация в этом же потоке: сообщения о сочетаниях приходят именно ему.
        val registered = bindings.filter { b -> lib.RegisterHotKey(null, b.id, b.modifiers, b.key) }
        if (registered.isEmpty()) {
            Logger.w("Hotkey", "Глобальные сочетания заняты другой программой — вызов из других окон выключен")
            running = false
            return
        }
        registered.forEach { Logger.i("Hotkey", "Глобальное сочетание ${it.label} включено") }
        if (registered.size < bindings.size) {
            val missing = bindings.filterNot { b -> registered.any { it.id == b.id } }
            Logger.w("Hotkey", "Не заняли сочетания: ${missing.joinToString { it.label }} — их использует другая программа")
        }
        threadId = lib.GetCurrentThreadId()
        try {
            val msg = WinUser.MSG()
            while (running) {
                val result = lib.GetMessageW(msg, null, 0, 0)
                if (result <= 0) break
                if (msg.message == WM_HOTKEY) {
                    val id = runCatching { msg.wParam.toInt() }.getOrNull()
                    registered.firstOrNull { it.id == id }?.let { binding ->
                        runCatching { binding.onPress() }
                            .onFailure { Logger.e("Hotkey", "Сочетание ${binding.label} не сработало", it) }
                    }
                }
            }
        } finally {
            registered.forEach { runCatching { lib.UnregisterHotKey(null, it.id) } }
        }
    }

    /** Своя граница Win32: нужны только пять функций, и все — из user32. */
    private interface User32Ex : StdCallLibrary {
        fun RegisterHotKey(hWnd: Pointer?, id: Int, fsModifiers: Int, vk: Int): Boolean
        fun UnregisterHotKey(hWnd: Pointer?, id: Int): Boolean
        fun GetMessageW(msg: WinUser.MSG, hWnd: Pointer?, min: Int, max: Int): Int
        fun PostThreadMessageW(idThread: Int, msg: Int, wParam: Pointer?, lParam: Pointer?): Boolean
        fun GetCurrentThreadId(): Int

        companion object {
            val INSTANCE: User32Ex = Native.load("user32", User32Ex::class.java)
        }
    }

    companion object {
        private const val WM_HOTKEY = 0x0312
        private const val WM_QUIT = 0x0012
        private const val MOD_ALT = 0x0001
        private const val MOD_CONTROL = 0x0002
        private const val MOD_NOREPEAT = 0x4000
        private const val VK_SPACE = 0x20
        private const val VK_D = 0x44

        /** Ctrl+Alt без повторов: удержание клавиши не должно вызывать Нову десять раз. */
        const val MODS = MOD_ALT or MOD_CONTROL or MOD_NOREPEAT

        /** Ctrl+Alt+Пробел — «спросить». */
        fun ask(onPress: () -> Unit) = Binding(0x4E56, MODS, VK_SPACE, "Ctrl+Alt+Пробел", onPress)

        /** Ctrl+Alt+D — «надиктовать в активное окно». */
        fun dictate(onPress: () -> Unit) = Binding(0x4E57, MODS, VK_D, "Ctrl+Alt+D", onPress)

        @Volatile
        private var threadId: Int? = null
    }
}
