package ai.nova.core.health

import java.time.Instant

/**
 * Поиск часов: телефон просит часы подать голос, часы подтверждают, что услышали, и звонят,
 * пока человек не нажмёт на них «нашёл».
 *
 * Пути общие для приложения на телефоне и на часах — меняются в одном месте. Сообщения идут
 * напрямую между своими устройствами (Wear OS Data Layer), без сервера и без интернета.
 */
object WearFind {
    /** Телефон → часы: «подай голос». [Signal.at] — когда попросили, чтобы часы не зазвенели повторно. */
    const val PATH = "/nova/find"

    /** Часы → телефон: «услышал, звоню». Есть ответ — значит, приложение Нова на часах установлено. */
    const val ACK = "/nova/find/ack"

    /** Часы → телефон: «нашёл, выключил». */
    const val STOP = "/nova/find/stop"

    data class Signal(val at: Instant = Instant.now())

    fun encode(signal: Signal): ByteArray = signal.at.toEpochMilli().toString().toByteArray()

    fun decode(bytes: ByteArray): Signal? = runCatching {
        val at = bytes.decodeToString().trim().toLongOrNull() ?: return null
        Signal(Instant.ofEpochMilli(at))
    }.getOrNull()

    /** Сколько ждём ответа часов: дольше — и человек уже ушёл искать сам. */
    const val ACK_TIMEOUT_MS = 3_000L
}
