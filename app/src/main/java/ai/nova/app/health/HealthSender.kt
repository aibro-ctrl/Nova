package ai.nova.app.health

import android.content.Context
import ai.nova.core.health.HealthTransfer
import ai.nova.core.health.HabitStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.OutputStreamWriter
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.net.URL

/**
 * Отправка здоровья на компьютер по домашней сети (без аккаунта и интернета).
 *
 * Компьютер ищется широковещательным запросом: человеку не нужно вводить IP-адрес — только
 * шестизначный код, который компьютер показывает в разделе «Здоровье». Код запоминается, поэтому
 * дальше передача идёт сама: как только оба устройства оказались в одной сети, Нова отправляет
 * то, что изменилось с прошлого раза.
 */
class HealthSender(
    private val context: Context,
    private val store: HabitStore,
) {
    /** Последний код: подставляем в поле, чтобы не вводить каждый раз. */
    fun code(): String? = prefs().getString(KEY_CODE, null)

    suspend fun send(code: String): String = withContext(Dispatchers.IO) {
        val clean = code.filter { it.isDigit() }
        if (clean.length != HealthTransfer.CODE_LENGTH) return@withContext "Код должен быть из ${HealthTransfer.CODE_LENGTH} цифр — он показан на компьютере."
        val entries = store.snapshot()
        if (entries.isEmpty()) return@withContext "Пока нечего отправлять: нет записей здоровья."
        val host = discover() ?: return@withContext "Компьютер не найден. Проверьте, что Нова запущена на компьютере и оба устройства в одной сети Wi-Fi."
        val body = HealthTransfer.encode(entries)
        val response = runCatching { post(host, clean, body) }.getOrElse { "Не удалось передать: ${it.message ?: "ошибка сети"}" }
        if (response.startsWith("OK")) {
            prefs().edit().putString(KEY_CODE, clean)
                .putString(KEY_SENT, HealthTransfer.fingerprint(entries))
                .putLong(KEY_SENT_AT, System.currentTimeMillis())
                .apply()
        }
        response.removePrefix("OK ")
    }

    /**
     * Тихая отправка, когда компьютер оказался рядом: только если код уже знаком, есть что отправлять
     * и данные с прошлой удачной передачи изменились. Возвращает текст для журнала (null — ничего не делали).
     */
    suspend fun autoSend(): String? = withContext(Dispatchers.IO) {
        val clean = code() ?: return@withContext null
        val entries = store.snapshot()
        if (entries.isEmpty()) return@withContext null
        val fingerprint = HealthTransfer.fingerprint(entries)
        if (fingerprint == prefs().getString(KEY_SENT, null)) return@withContext null
        val host = discover() ?: return@withContext null
        val response = runCatching { post(host, clean, HealthTransfer.encode(entries)) }.getOrNull() ?: return@withContext null
        if (response.startsWith("OK")) {
            prefs().edit().putString(KEY_SENT, fingerprint).putLong(KEY_SENT_AT, System.currentTimeMillis()).apply()
            response.removePrefix("OK ")
        } else {
            null
        }
    }

    /** Когда передавали в прошлый раз — для строки состояния. */
    fun lastSentAt(): Long? = prefs().getLong(KEY_SENT_AT, 0L).takeIf { it > 0 }

    /** Широковещательный поиск компьютера в локальной сети. */
    private fun discover(): String? {
        runCatching {
            DatagramSocket().use { socket ->
                socket.broadcast = true
                socket.soTimeout = 1_500
                val payload = HealthTransfer.DISCOVER.toByteArray()
                val targets = listOf("255.255.255.255", "192.168.0.255", "192.168.1.255", "10.0.0.255", "10.0.1.255")
                targets.forEach { address ->
                    runCatching {
                        socket.send(DatagramPacket(payload, payload.size, InetAddress.getByName(address), HealthTransfer.DISCOVER_PORT))
                    }
                }
                val buffer = ByteArray(256)
                while (true) {
                    val packet = DatagramPacket(buffer, buffer.size)
                    try {
                        socket.receive(packet)
                    } catch (_: SocketTimeoutException) {
                        return null
                    }
                    val text = String(packet.data, 0, packet.length).trim()
                    if (text.startsWith(HealthTransfer.ANSWER)) return packet.address.hostAddress
                }
                @Suppress("UNREACHABLE_CODE")
                null
            }
        }
        return null
    }

    private fun post(host: String, code: String, body: String): String {
        val url = URL("http://$host:${HealthTransfer.PORT}${HealthTransfer.PATH}")
        val connection = url.openConnection() as HttpURLConnection
        connection.requestMethod = "POST"
        connection.connectTimeout = 4_000
        connection.readTimeout = 8_000
        connection.doOutput = true
        connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
        connection.setRequestProperty(HealthTransfer.HEADER_CODE, code)
        OutputStreamWriter(connection.outputStream, Charsets.UTF_8).use { it.write(body) }
        val responseCode = connection.responseCode
        val stream = if (responseCode in 200..299) connection.inputStream else connection.errorStream
        val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
        connection.disconnect()
        return when {
            responseCode == 200 -> "OK $text"
            responseCode == 403 -> "Компьютер не принял код. Посмотрите код в разделе «Здоровье» на компьютере."
            else -> "Компьютер ответил ошибкой $responseCode."
        }
    }

    private fun prefs() = context.getSharedPreferences("nova_health_transfer", Context.MODE_PRIVATE)

    private companion object {
        const val KEY_CODE = "code"
        /** Отпечаток последней отправленной сводки: по нему понимаем, есть ли что отправлять. */
        const val KEY_SENT = "sent"
        const val KEY_SENT_AT = "sent_at"
    }
}
