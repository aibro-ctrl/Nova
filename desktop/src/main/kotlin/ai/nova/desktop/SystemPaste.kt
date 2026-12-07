package ai.nova.desktop

import ai.nova.core.util.Logger
import com.sun.jna.Platform
import com.sun.jna.Pointer
import com.sun.jna.platform.win32.WinDef
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import java.awt.event.KeyEvent

/**
 * Буфер обмена и вставка в чужое окно.
 *
 * На компьютере ассистент полезен не только ответом в своём окне: «переведи то, что скопировал» и
 * «надиктуй в открытое письмо» — это как раз то, чего нет на телефоне. Текст кладём в буфер и
 * нажимаем Ctrl+V за человека: так работает в любом приложении, без интеграций под каждое.
 */
object SystemPaste {

    /** Что сейчас в буфере. null — если там не текст. */
    fun read(): String? = runCatching {
        val clipboard = Toolkit.getDefaultToolkit().systemClipboard
        (clipboard.getData(DataFlavor.stringFlavor) as? String)?.takeIf { it.isNotBlank() }
    }.getOrNull()

    fun write(text: String): Boolean = runCatching {
        Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null)
        true
    }.getOrDefault(false)

    /** Окно, которое было активным до открытия Новы: туда вернётся текст при вставке. */
    fun foregroundWindow(): Long? = runCatching {
        if (!Platform.isWindows()) return@runCatching null
        com.sun.jna.platform.win32.User32.INSTANCE.GetForegroundWindow()?.let { hwnd ->
            Pointer.nativeValue(hwnd.pointer)
        }
    }.getOrNull()

    /**
     * Вставляет текст в окно [target] (то, что было активным раньше).
     *
     * Сначала возвращаем фокус этому окну, потом жмём Ctrl+V. Если вставка не удалась,
     * текст всё равно остаётся в буфере — человек вставит сам.
     */
    fun paste(text: String, target: Long?): Boolean {
        if (!write(text)) return false
        return runCatching {
            if (Platform.isWindows() && target != null) {
                val hwnd = WinDef.HWND(Pointer.createConstant(target))
                com.sun.jna.platform.win32.User32.INSTANCE.SetForegroundWindow(hwnd)
                // Даём системе перевести фокус: без паузы Ctrl+V уходит в наше же окно.
                Thread.sleep(140)
            }
            val robot = java.awt.Robot()
            val modifier = if (Platform.isMac()) KeyEvent.VK_META else KeyEvent.VK_CONTROL
            robot.keyPress(modifier)
            robot.keyPress(KeyEvent.VK_V)
            robot.keyRelease(KeyEvent.VK_V)
            robot.keyRelease(modifier)
            true
        }.onFailure { Logger.w("Paste", "Вставка в активное окно не удалась", it) }.getOrDefault(false)
    }
}
