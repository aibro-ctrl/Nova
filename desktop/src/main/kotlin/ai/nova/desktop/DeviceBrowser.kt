package ai.nova.desktop

import java.awt.Desktop
import java.io.File
import java.net.URI

/** Браузер и программы по умолчанию: открыть ссылку или файл так же, как двойным щелчком. */
object DeviceBrowser {
    fun open(url: String): Boolean = runCatching {
        val desktop = Desktop.getDesktop()
        if (!Desktop.isDesktopSupported() || !desktop.isSupported(Desktop.Action.BROWSE)) return false
        desktop.browse(URI(url))
        true
    }.getOrDefault(false)

    fun openFile(file: File): Boolean = runCatching {
        val desktop = Desktop.getDesktop()
        if (!file.exists() || !Desktop.isDesktopSupported() || !desktop.isSupported(Desktop.Action.OPEN)) return false
        desktop.open(file)
        true
    }.getOrDefault(false)
}
