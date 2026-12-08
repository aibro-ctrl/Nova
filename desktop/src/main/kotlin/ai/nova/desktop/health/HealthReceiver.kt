package ai.nova.desktop.health

import ai.nova.core.health.HealthTransfer
import ai.nova.core.health.HabitStore
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.SocketException

/**
 * Приём здоровья с телефона по домашней сети.
 *
 * Компьютер отвечает на широковещательный поиск (чтобы на телефоне не вводить IP-адрес) и принимает
 * данные по HTTP с кодом из шести цифр. Код показывает раздел «Здоровье»; он живёт до перезапуска
 * приложения, поэтому чужой телефон в той же сети ничего не пришлёт, не увидев код на экране.
 *
 * Содержимое идёт по локальной сети открытым текстом — но только по нажатию человека;
 * обычная синхронизация с телефоном возит те же данные зашифрованными.
 */
class HealthReceiver(
    private val habits: HabitStore,
    private val scope: CoroutineScope,
    code: String? = null,
    private val onReceived: (count: Int) -> Unit = {},
    /**
     * Порт приёма. По умолчанию стандартный — его знает телефон. 0 означает «любой свободный»:
     * так проверки в тестах не зависят от запущенной рядом Новы, которая этот порт уже заняла.
     */
    private val port: Int = HealthTransfer.PORT,
) {
    /** Порт, который приёмник занял на самом деле: нужен, когда просили свободный. */
    val boundPort: Int get() = http?.address?.port ?: port

    /** Код приёма: показывается в разделе «Здоровье» и запоминается телефоном. */
    @Volatile
    var code: String = code?.takeIf { it.length == HealthTransfer.CODE_LENGTH } ?: HealthTransfer.randomCode()
        private set

    /** Последняя удачная передача — для строки состояния на экране. */
    @Volatile
    var lastReceived: String? = null
        private set

    /** Почему приём не поднялся: порт занят, сеть запрещена. Молчащий приём выглядел бы как «не работает». */
    @Volatile
    var lastError: String? = null
        private set

    private var http: HttpServer? = null
    private var discovery: DatagramSocket? = null

    /** Сменить код на ходу: приём при этом перезапускать не нужно — сравнивается текущее значение. */
    fun setCode(value: String) {
        if (value.length == HealthTransfer.CODE_LENGTH) code = value
    }

    fun start() {
        lastError = null
        runCatching { startHttp() }.onFailure { lastError = "Приём по сети не запустился: ${it.message ?: it::class.simpleName}" }
        // Нестандартный порт — это не рабочий режим, а проверка: искать компьютер в сети незачем.
        if (port == HealthTransfer.PORT) runCatching { startDiscovery() }.onFailure { lastError = lastError ?: "Поиск компьютера в сети не запустился: ${it.message ?: it::class.simpleName}" }
    }

    fun stop() {
        runCatching { http?.stop(0) }
        runCatching { discovery?.close() }
        http = null
        discovery = null
    }

    private fun startHttp() {
        val server = HttpServer.create(InetSocketAddress(port), 0)
        server.createContext(HealthTransfer.PATH) { exchange ->
            val provided = exchange.requestHeaders.getFirst(HealthTransfer.HEADER_CODE).orEmpty()
            val body = exchange.requestBody.readBytes().decodeToString()
            if (provided != code) {
                exchange.sendResponseHeaders(403, 0)
                exchange.close()
                return@createContext
            }
            val entries = HealthTransfer.decode(body)
            val answer = "Принято записей: ${entries.size}".toByteArray()
            exchange.sendResponseHeaders(200, answer.size.toLong())
            exchange.responseBody.use { it.write(answer) }
            scope.launch(Dispatchers.IO) {
                entries.forEach { entry -> runCatching { habits.restore(entry) } }
                lastReceived = "Принято записей: ${entries.size}"
                onReceived(entries.size)
            }
        }
        server.start()
        http = server
    }

    private fun startDiscovery() {
        val socket = DatagramSocket(null).apply {
            reuseAddress = true
            broadcast = true
            bind(InetSocketAddress(HealthTransfer.DISCOVER_PORT))
        }
        discovery = socket
        scope.launch(Dispatchers.IO) {
            val buffer = ByteArray(256)
            while (!socket.isClosed) {
                try {
                    val packet = DatagramPacket(buffer, buffer.size)
                    socket.receive(packet)
                    val text = String(packet.data, 0, packet.length).trim()
                    if (!text.startsWith(HealthTransfer.DISCOVER)) continue
                    val reply = HealthTransfer.ANSWER.toByteArray()
                    socket.send(DatagramPacket(reply, reply.size, packet.address, packet.port))
                } catch (_: SocketException) {
                    return@launch
                } catch (_: Exception) {
                    // Один неудачный пакет не должен останавливать приём.
                }
            }
        }
    }
}
