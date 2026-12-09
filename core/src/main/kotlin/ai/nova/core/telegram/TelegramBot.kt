package ai.nova.core.telegram

import ai.nova.core.data.NovaJson
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * Telegram Bot API: отправка сообщений в личные чаты, группы и каналы.
 *
 * Бот не может первым написать незнакомому человеку: пользователь должен сам отправить боту
 * любое сообщение. После этого [findChats] видит его chat_id, а голосовая команда может писать
 * по имени. Публичные каналы и группы можно указывать как @username.
 */
class TelegramBot(
    private val http: HttpClient,
    private val token: String,
) {
    data class Chat(
        val id: String,
        val title: String,
        val username: String? = null,
        val type: String = "",
    )

    data class Result(
        val ok: Boolean,
        val error: String? = null,
    )

    /** Проверка токена: возвращает имя бота. */
    suspend fun me(): kotlin.Result<String> = runCatching {
        val root = get("getMe")
        val user = root["result"]?.jsonObject
        user?.get("username")?.jsonPrimitive?.contentOrNull
            ?: user?.get("first_name")?.jsonPrimitive?.contentOrNull
            ?: "бот"
    }

    /** Чаты, которые писали боту: личные, группы и каналы. */
    suspend fun findChats(): kotlin.Result<List<Chat>> = runCatching {
        val root = get("getUpdates?offset=-100&limit=100&allowed_updates=%5B%22message%22%2C%22channel_post%22%5D")
        val updates = root["result"] as? JsonArray ?: emptyList()
        val found = LinkedHashMap<String, Chat>()
        for (el in updates) {
            val update = el as? JsonObject ?: continue
            val message = update["message"]?.jsonObject
                ?: update["channel_post"]?.jsonObject
                ?: continue
            val chat = message["chat"]?.jsonObject ?: continue
            val id = chat["id"]?.jsonPrimitive?.longOrNull?.toString() ?: continue
            val type = chat["type"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val username = chat["username"]?.jsonPrimitive?.contentOrNull
            val title = chat["title"]?.jsonPrimitive?.contentOrNull
                ?: listOfNotNull(
                    chat["first_name"]?.jsonPrimitive?.contentOrNull,
                    chat["last_name"]?.jsonPrimitive?.contentOrNull,
                ).joinToString(" ").ifBlank { null }
                ?: username
                ?: id
            found[id] = Chat(id = id, title = title, username = username, type = type)
        }
        found.values.toList()
    }

    /** Отправить текст в чат по id или @username. */
    suspend fun send(chatIdOrUsername: String, text: String): Result {
        if (token.isBlank()) return Result(false, "Не задан токен Telegram-бота")
        if (text.isBlank()) return Result(false, "Пустое сообщение")
        return try {
            val body = buildJsonObject {
                put("chat_id", chatIdOrUsername)
                put("text", text)
                put("disable_web_page_preview", true)
            }
            val response = http.post("$BASE/bot$token/sendMessage") {
                contentType(ContentType.Application.Json)
                setBody(body.toString())
            }
            val root = NovaJson.parseToJsonElement(response.bodyAsText()).jsonObject
            if (root["ok"]?.jsonPrimitive?.booleanOrNull == true) {
                Result(true)
            } else {
                Result(false, telegramError(root))
            }
        } catch (e: Exception) {
            Result(false, e.message ?: e::class.simpleName ?: "Telegram не ответил")
        }
    }

    private suspend fun get(method: String): JsonObject {
        val text = http.get("$BASE/bot$token/$method").bodyAsText()
        val root = NovaJson.parseToJsonElement(text).jsonObject
        if (root["ok"]?.jsonPrimitive?.booleanOrNull == false) error(telegramError(root))
        return root
    }

    private fun telegramError(root: JsonObject): String =
        root["description"]?.jsonPrimitive?.contentOrNull ?: "Telegram вернул ошибку"

    private companion object {
        const val BASE = "https://api.telegram.org"
    }
}
