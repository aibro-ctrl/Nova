package ai.nova.core.sync

import ai.nova.core.data.NovaJson
import ai.nova.core.remote.SupabaseConfig
import ai.nova.core.util.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.io.BufferedInputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URLEncoder
import java.security.SecureRandom
import java.time.Instant
import javax.net.ssl.SSLSocket
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import javax.net.ssl.SSLSocketFactory

/**
 * Мгновенные команды с других устройств через Supabase Realtime.
 *
 * Держит WebSocket к Realtime и подписан на INSERT в `phone_commands` по своему user_id.
 * Пришло событие — зовём [onEvent]: он забирает невыполненные команды обычным REST-запросом
 * и звонит. Так доставка не зависит от формата события, а пропущенное после разрыва связи
 * всё равно доберёт синхронизация.
 *
 * Работает, пока жив процесс приложения (и внутри [WakeWordService], если включено прослушивание);
 * постоянного foreground-сервиса для этого не запускаем.
 */
class RealtimeCommands(
    private val config: () -> SupabaseConfig,
    /** access token текущей сессии; forceRefresh=true — обновить после ошибки авторизации. */
    private val token: suspend (forceRefresh: Boolean) -> String?,
    private val userId: () -> String?,
    /** Что сделать, когда в phone_commands появилась новая строка. */
    private val onEvent: suspend () -> Unit,
    private val clock: () -> Instant = Instant::now,
) {
    /** Подключение живёт, пока активна корутина и есть вход в аккаунт; разрывы переподключаем с паузой. */
    suspend fun run() {
        var backoff = INITIAL_BACKOFF_MS
        var forceRefresh = false
        while (currentCoroutineContext().isActive) {
            val cfg = config()
            val uid = userId()
            if (uid == null || !cfg.isConfigured) {
                forceRefresh = false
                delay(IDLE_WAIT_MS)
                continue
            }
            val access = token(forceRefresh)
            if (access == null) {
                delay(IDLE_WAIT_MS)
                continue
            }
            try {
                listen(cfg, uid, access)
                backoff = INITIAL_BACKOFF_MS
                forceRefresh = false
            } catch (e: CancellationException) {
                throw e
            } catch (e: Unauthorized) {
                // Токен мог истечь посреди соединения — обновляем и подключаемся снова.
                Logger.w(TAG, "Realtime отклонил токен — обновляю сессию")
                forceRefresh = true
            } catch (e: Exception) {
                Logger.w(TAG, "Realtime недоступен: ${e::class.simpleName}")
            }
            delay(backoff)
            backoff = (backoff * 2).coerceAtMost(MAX_BACKOFF_MS)
        }
    }

    private suspend fun listen(cfg: SupabaseConfig, uid: String, access: String) = withContext(Dispatchers.IO) {
        val ws = WsClient.open(realtimeUrl(cfg))
        try {
            val joinRef = "join-${clock().toEpochMilli()}"
            ws.sendText(joinMessage(uid, access, joinRef))
            val joinedAt = clock()
            var lastPing = clock()
            while (currentCoroutineContext().isActive) {
                // Если вышли из аккаунта или сменили сервер — закрываем соединение и переподключаемся позже.
                if (userId() != uid || config().url != cfg.url) break
                val text = ws.readText(READ_SLICE_MS)
                val now = clock()
                if (now.isAfter(joinedAt.plusMillis(TOKEN_REFRESH_MS))) break
                if (text == null) {
                    if (now.toEpochMilli() - lastPing.toEpochMilli() >= HEARTBEAT_MS) {
                        ws.sendText(HEARTBEAT_MESSAGE)
                        lastPing = now
                    }
                    continue
                }
                when (val reply = parseControl(text)) {
                    is Reply.Unauthorized -> throw Unauthorized()
                    is Reply.Failed -> {
                        Logger.w(TAG, "Realtime: ${reply.reason}")
                        break
                    }
                    Reply.Command -> runCatching { onEvent() }
                        .onFailure { if (it is CancellationException) throw it; Logger.w(TAG, "Команда не выполнена", it) }
                    Reply.Ignore -> Unit
                }
                currentCoroutineContext().ensureActive()
            }
        } finally {
            ws.close()
        }
    }

    private sealed interface Reply {
        data object Command : Reply
        data object Ignore : Reply
        data object Unauthorized : Reply
        data class Failed(val reason: String) : Reply
    }

    private fun parseControl(raw: String): Reply {
        val obj = runCatching { NovaJson.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return Reply.Ignore
        val event = obj.str("event")
        val payload = obj["payload"]?.let { runCatching { it.jsonObject }.getOrNull() }
        return when (event) {
            "postgres_changes", "INSERT" -> Reply.Command
            "phx_error" -> Reply.Failed(payload?.str("message") ?: "ошибка канала")
            "phx_reply" -> {
                val status = payload?.str("status")
                if (status == "ok") Reply.Ignore
                else {
                    val reason = payload?.get("response")?.let { r ->
                        runCatching { r.jsonObject.str("reason") ?: r.toString() }.getOrNull()
                    } ?: raw.take(200)
                    if (Regex("""(?i)(token|jwt|unauthor|401)""").containsMatchIn(reason)) Reply.Unauthorized
                    else Reply.Failed(reason)
                }
            }
            else -> Reply.Ignore
        }
    }

    private class Unauthorized : Exception()

    private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

    /**
     * Минимальный WebSocket-клиент поверх обычного сокета: одна текстовая подписка и heartbeat,
     * поэтому тянуть отдельную библиотеку ради него не нужно (и сборка не зависит от лишних модулей).
     */
    @OptIn(ExperimentalEncodingApi::class)
    internal class WsClient private constructor(
        private val socket: Socket,
        private val input: BufferedInputStream,
        private val output: OutputStream,
    ) {
        private val random = SecureRandom()

        @Synchronized
        fun sendText(text: String) {
            val payload = text.toByteArray(Charsets.UTF_8)
            val header = ArrayList<Byte>(payload.size + 14)
            header += 0x81.toByte() // FIN + text
            when {
                payload.size < 126 -> header += (0x80 or payload.size).toByte()
                payload.size <= 0xFFFF -> {
                    header += (0x80 or 126).toByte()
                    header += ((payload.size shr 8) and 0xFF).toByte()
                    header += (payload.size and 0xFF).toByte()
                }
                else -> {
                    header += (0x80 or 127).toByte()
                    for (shift in 56 downTo 0 step 8) header += ((payload.size.toLong() shr shift) and 0xFF).toByte()
                }
            }
            val mask = ByteArray(4).also { random.nextBytes(it) }
            header += mask.toList()
            val masked = ByteArray(payload.size) { i -> (payload[i].toInt() xor mask[i and 3].toInt()).toByte() }
            synchronized(output) {
                output.write(header.toByteArray())
                output.write(masked)
                output.flush()
            }
        }

        /**
         * Читает одно текстовое сообщение. null — за [timeoutMs] ничего не пришло (пора отправить heartbeat).
         * Служебные ping/pong обрабатываются здесь же; закрытие соединения — исключение.
         */
        fun readText(timeoutMs: Int): String? {
            socket.soTimeout = timeoutMs
            return try {
                val first = readFrame() ?: return null
                // Читаем весь цикл сообщения (fin=false → continuation).
                var opcode = first.first
                var fin = first.second
                var payload = first.third
                while (!fin) {
                    val next = readFrame() ?: throw java.io.EOFException("обрыв сообщения")
                    fin = next.second
                    payload += next.third
                }
                when (opcode) {
                    0x1 -> String(payload, Charsets.UTF_8)
                    else -> readText(timeoutMs) // бинарные и прочие кадры пропускаем
                }
            } catch (e: SocketTimeoutException) {
                null
            }
        }

        /** (opcode, fin, payload); обрабатывает ping/pong/close, для текстовых/бинарных возвращает данные. */
        private fun readFrame(): Triple<Int, Boolean, ByteArray>? {
            while (true) {
                val b0 = input.read()
                if (b0 < 0) throw java.io.EOFException("соединение закрыто")
                val b1 = input.read()
                if (b1 < 0) throw java.io.EOFException("соединение закрыто")
                val fin = (b0 and 0x80) != 0
                val opcode = b0 and 0x0F
                var len = b1 and 0x7F
                if (len == 126) {
                    len = (input.read().also { if (it < 0) throw java.io.EOFException() } shl 8) or
                        input.read().also { if (it < 0) throw java.io.EOFException() }
                } else if (len == 127) {
                    var value = 0L
                    repeat(8) {
                        val b = input.read()
                        if (b < 0) throw java.io.EOFException()
                        value = (value shl 8) or b.toLong()
                    }
                    if (value > MAX_FRAME) throw java.io.IOException("слишком большой кадр")
                    len = value.toInt()
                }
                if (len > MAX_FRAME) throw java.io.IOException("слишком большой кадр")
                val masked = (b1 and 0x80) != 0
                val mask = if (masked) ByteArray(4).also { input.read(it) } else null
                val payload = ByteArray(len)
                var read = 0
                while (read < len) {
                    val n = input.read(payload, read, len - read)
                    if (n < 0) throw java.io.EOFException()
                    read += n
                }
                if (mask != null) for (i in 0 until len) payload[i] = (payload[i].toInt() xor mask[i and 3].toInt()).toByte()
                when (opcode) {
                    0x9 -> { sendControl(0xA, payload); continue } // ping → pong
                    0xA -> continue // pong
                    0x8 -> throw java.io.EOFException("сервер закрыл соединение")
                    else -> return Triple(opcode, fin, payload)
                }
            }
        }

        @Synchronized
        private fun sendControl(opcode: Int, payload: ByteArray) {
            runCatching {
                val mask = ByteArray(4).also { random.nextBytes(it) }
                val frame = ByteArray(2 + 4 + payload.size)
                frame[0] = (0x80 or opcode).toByte()
                frame[1] = (0x80 or payload.size).toByte()
                System.arraycopy(mask, 0, frame, 2, 4)
                for (i in payload.indices) frame[6 + i] = (payload[i].toInt() xor mask[i and 3].toInt()).toByte()
                synchronized(output) { output.write(frame); output.flush() }
            }
        }

        fun close() {
            runCatching { sendControl(0x8, ByteArray(0)) }
            runCatching { socket.close() }
        }

        companion object {
            private const val MAX_FRAME = 256 * 1024

            fun open(url: String): WsClient {
                val uri = URI(url)
                val secure = uri.scheme.equals("wss", true) || uri.scheme.equals("https", true)
                val port = if (uri.port > 0) uri.port else if (secure) 443 else 80
                val raw = Socket()
                raw.connect(InetSocketAddress(uri.host, port), CONNECT_TIMEOUT_MS)
                raw.soTimeout = CONNECT_TIMEOUT_MS
                val socket: Socket = if (secure) {
                    val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
                    factory.createSocket(raw, uri.host, port, true).apply {
                        (this as SSLSocket).startHandshake()
                    }
                } else raw
                val path = (uri.rawPath?.ifBlank { "/" } ?: "/") + (uri.rawQuery?.let { "?$it" } ?: "")
                val keyBytes = ByteArray(16).also { SecureRandom().nextBytes(it) }
                val key = Base64.encode(keyBytes)
                val hostHeader = if (port == 443 || port == 80) uri.host else "${uri.host}:$port"
                val request = buildString {
                    append("GET $path HTTP/1.1\r\n")
                    append("Host: $hostHeader\r\n")
                    append("Upgrade: websocket\r\n")
                    append("Connection: Upgrade\r\n")
                    append("Sec-WebSocket-Key: $key\r\n")
                    append("Sec-WebSocket-Version: 13\r\n")
                    append("\r\n")
                }
                val out = socket.getOutputStream()
                out.write(request.toByteArray(Charsets.US_ASCII))
                out.flush()
                val input = BufferedInputStream(socket.getInputStream())
                val status = readLine(input)
                if (!status.contains(" 101")) throw java.io.IOException("WebSocket не принят: $status")
                while (true) {
                    val line = readLine(input)
                    if (line.isEmpty()) break
                }
                return WsClient(socket, input, out)
            }

            private fun readLine(input: BufferedInputStream): String {
                val sb = StringBuilder()
                while (true) {
                    val b = input.read()
                    if (b < 0) throw java.io.EOFException()
                    if (b == '\n'.code) break
                    if (b != '\r'.code) sb.append(b.toChar())
                    if (sb.length > 8192) throw java.io.IOException("слишком длинная строка")
                }
                return sb.toString()
            }

            private const val CONNECT_TIMEOUT_MS = 10_000
        }
    }

    companion object {
        private const val TAG = "Realtime"
        const val TABLE = PhoneCommands.TABLE
        const val TOPIC = "realtime:phone_commands"
        private const val HEARTBEAT_MS = 25_000L
        private const val READ_SLICE_MS = 1_000
        private const val TOKEN_REFRESH_MS = 55 * 60_000L
        private const val IDLE_WAIT_MS = 3_000L
        private const val INITIAL_BACKOFF_MS = 2_000L
        private const val MAX_BACKOFF_MS = 30_000L

        internal const val HEARTBEAT_MESSAGE = """{"topic":"phoenix","event":"heartbeat","payload":{},"ref":"hb"}"""

        /** Адрес WebSocket Supabase Realtime (тот же проект и anon key, что у REST). */
        fun realtimeUrl(cfg: SupabaseConfig): String {
            val ws = when {
                cfg.url.startsWith("https://") -> "wss://" + cfg.url.removePrefix("https://")
                cfg.url.startsWith("http://") -> "ws://" + cfg.url.removePrefix("http://")
                else -> cfg.url
            }
            val key = URLEncoder.encode(cfg.anonKey, "UTF-8")
            return "$ws/realtime/v1/websocket?apikey=$key&vsn=1.0.0"
        }

        /** Сообщение подписки: слушаем только INSERT в phone_commands по своему пользователю. */
        fun joinMessage(userId: String, accessToken: String, ref: String = "join"): String = buildJsonObject {
            put("topic", TOPIC)
            put("event", "phx_join")
            put("payload", buildJsonObject {
                put("config", buildJsonObject {
                    put("postgres_changes", buildJsonArray {
                        add(buildJsonObject {
                            put("event", "INSERT")
                            put("schema", "public")
                            put("table", TABLE)
                            put("filter", "user_id=eq.$userId")
                        })
                    })
                })
                put("access_token", accessToken)
            })
            put("ref", ref)
        }.toString()
    }
}
