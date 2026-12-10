package ai.nova.desktop

import ai.nova.core.nlp.RuQuery
import ai.nova.core.nlp.TextAnalysis
import ai.nova.core.util.Logger
import java.awt.GraphicsEnvironment
import java.awt.Robot
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import java.awt.event.KeyEvent
import java.net.URI
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * Сообщение в Telegram с компьютера от имени владельца, без бота и токена.
 *
 * Открываем установленный Telegram по ссылке `tg://search`, выбираем первый результат поиска,
 * вставляем текст из буфера и нажимаем Enter. Telegram должен быть установлен и уже открыт
 * в аккаунте владельца; пароль и сессия остаются в самом Telegram.
 */
class TelegramDesktopSender {
    data class Result(val ok: Boolean, val error: String? = null)

    private val windows = System.getProperty("os.name").orEmpty().lowercase().contains("win")
    private val mac = System.getProperty("os.name").orEmpty().lowercase().contains("mac")

    fun send(chat: String, text: String): Result {
        if (GraphicsEnvironment.isHeadless()) return Result(false, "На компьютере без экрана Telegram открыть нельзя.")
        val query = telegramQuery(chat)
        if (query.isBlank() || text.isBlank()) return Result(false, "Не поняла, кому и что отправить.")
        if (!openSearch(query)) {
            return Result(
                false,
                "Не удалось открыть Telegram. Проверьте, что Telegram Desktop установлен и вы вошли в аккаунт.",
            )
        }
        return runCatching {
            val robot = Robot()
            robot.autoDelay = 40
            // Telegram запускается не мгновенно: ждём окно и выдачу поиска.
            robot.delay(2500)
            tap(robot, KeyEvent.VK_ENTER)
            robot.delay(1200)

            val clipboard = Toolkit.getDefaultToolkit().systemClipboard
            val previous = runCatching {
                clipboard.getData(DataFlavor.stringFlavor) as? String
            }.getOrNull()
            clipboard.setContents(StringSelection(text), null)
            robot.delay(120)
            chord(robot, if (mac) KeyEvent.VK_META else KeyEvent.VK_CONTROL, KeyEvent.VK_V)
            robot.delay(180)
            tap(robot, KeyEvent.VK_ENTER)
            robot.delay(500)

            // Не держим чужой текст в буфере: возвращаем прежнее содержимое после вставки.
            if (previous != null) {
                Thread {
                    runCatching {
                        TimeUnit.MILLISECONDS.sleep(1200)
                        clipboard.setContents(StringSelection(previous), null)
                    }
                }.apply { isDaemon = true }.start()
            }
            Result(true)
        }.onFailure { Logger.w(TAG, "Telegram не отправился", it) }
            .getOrElse { Result(false, "Не получилось отправить в Telegram: ${it.message ?: "нет окна Telegram"}") }
    }

    private fun openSearch(query: String): Boolean {
        val uri = "tg://search?query=" + URLEncoder.encode(query, Charsets.UTF_8)
        // Сначала системный обработчик ссылок, затем — команды системы: на части сборок Desktop.browse не знает tg://.
        val viaDesktop = runCatching {
            if (java.awt.Desktop.isDesktopSupported() && java.awt.Desktop.getDesktop().isSupported(java.awt.Desktop.Action.BROWSE)) {
                java.awt.Desktop.getDesktop().browse(URI(uri)); true
            } else false
        }.getOrDefault(false)
        if (viaDesktop) return true
        val command = when {
            windows -> listOf("cmd", "/c", "start", "", uri)
            mac -> listOf("open", uri)
            else -> listOf("xdg-open", uri)
        }
        return runCatching { ProcessBuilder(command).start(); true }
            .onFailure { Logger.w(TAG, "Telegram не открылся: $command", it) }
            .getOrDefault(false)
    }

    private fun telegramQuery(chat: String): String {
        val clean = chat.trim()
            .replace(Regex("""^(?:в\s+)?(?:чат|групп\w*|канал\w*|пользовател\w*|контакт\w*|человек\w*)\s+""", RegexOption.IGNORE_CASE), "")
            .removePrefix("@")
            .trim()
        if (clean.isBlank()) return ""
        val oneWord = !clean.contains(' ')
        val searchable = RuQuery.toSearchForm(clean)
        if (!oneWord) return searchable
        val stem = TextAnalysis.stems(searchable).firstOrNull().orEmpty()
        return if (stem.length >= 3 && stem.length < searchable.length) stem else searchable
    }

    private fun tap(robot: Robot, key: Int) {
        robot.keyPress(key)
        robot.keyRelease(key)
    }

    private fun chord(robot: Robot, modifier: Int, key: Int) {
        robot.keyPress(modifier)
        robot.keyPress(key)
        robot.keyRelease(key)
        robot.keyRelease(modifier)
    }

    private companion object {
        const val TAG = "TelegramDesktop"
    }
}
