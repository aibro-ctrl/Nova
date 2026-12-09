package ai.nova.app.telegram

import ai.nova.app.security.KeystoreSecretStore
import ai.nova.app.settings.SettingsRepository
import ai.nova.core.data.NovaJson
import ai.nova.core.nlp.TextAnalysis
import ai.nova.core.telegram.TelegramBot
import io.ktor.client.HttpClient
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * Telegram-бот Нова: хранит токен в Keystore, помнит чаты, которые писали боту, и отправляет сообщения
 * по голосовой команде. Бот не может написать первым: человек или группа должны сначала написать ему.
 */
class TelegramBridge(
    private val http: HttpClient,
    private val secrets: KeystoreSecretStore,
    private val settings: SettingsRepository,
) {
    data class SendResult(val ok: Boolean, val chat: String? = null, val error: String? = null)

    fun token(): String = secrets.get(KeystoreSecretStore.TELEGRAM_BOT_TOKEN)?.trim().orEmpty()

    fun saveToken(raw: String) {
        secrets.put(KeystoreSecretStore.TELEGRAM_BOT_TOKEN, raw.trim().take(200).ifBlank { null })
    }

    /** Проверка токена и сразу обновление списка чатов. Возвращает имя бота. */
    suspend fun connect(): kotlin.Result<String> {
        val bot = bot() ?: return kotlin.Result.failure(IllegalStateException("Сначала вставьте токен бота от @BotFather."))
        val me = bot.me()
        if (me.isFailure) return kotlin.Result.failure(me.exceptionOrNull() ?: IllegalStateException("Telegram не ответил"))
        val chats = bot.findChats()
        if (chats.isSuccess) saveChats(chats.getOrDefault(emptyList()))
        return kotlin.Result.success(me.getOrThrow())
    }

    /** Перечитать, кому бот уже может писать: личные чаты, группы и каналы. */
    suspend fun refreshChats(): kotlin.Result<List<TelegramBot.Chat>> {
        val bot = bot() ?: return kotlin.Result.failure(IllegalStateException("Сначала вставьте токен бота от @BotFather."))
        return bot.findChats().onSuccess { saveChats(it) }
    }

    fun cachedChats(): List<TelegramBot.Chat> = decodeChats(settings.settings.value.telegramChats)

    suspend fun send(who: String, text: String): SendResult {
        val bot = bot() ?: return SendResult(
            ok = false,
            error = "Telegram-бот не настроен. Откройте Настройки → Действия → Telegram-бот и вставьте токен от @BotFather.",
        )
        if (text.isBlank()) return SendResult(ok = false, error = "Пустое сообщение.")

        val direct = directChatId(who)
        if (direct != null) {
            val result = bot.send(direct, text)
            return SendResult(result.ok, direct, result.error)
        }

        var chats = cachedChats()
        var chat = bestChat(who, chats)
        if (chat == null) {
            // Бот мог получить сообщение уже после прошлого обновления — пробуем ещё раз, без ручной кнопки.
            chats = bot.findChats().getOrElse { emptyList() }
            if (chats.isNotEmpty()) saveChats(chats)
            chat = bestChat(who, chats)
        }
        if (chat == null) {
            val names = chats.take(6).joinToString(", ") { it.title }
            val hint = if (names.isBlank()) {
                "Напишите боту любое сообщение в Telegram — после этого я увижу чат."
            } else {
                "Известные чаты: $names. Напишите боту в нужный чат и повторите."
            }
            return SendResult(false, error = "Не нашла чат «${who.trim()}» в Telegram. $hint")
        }

        val result = bot.send(chat.id, text)
        return if (result.ok) {
            SendResult(true, chat.title)
        } else {
            SendResult(false, chat.title, result.error)
        }
    }

    private fun bot(): TelegramBot? {
        val token = token()
        return if (token.isBlank()) null else TelegramBot(http, token)
    }

    private suspend fun saveChats(chats: List<TelegramBot.Chat>) {
        val encoded = buildJsonArray {
            chats.forEach { chat ->
                add(
                    buildJsonObject {
                        put("id", chat.id)
                        put("title", chat.title)
                        put("username", chat.username)
                        put("type", chat.type)
                    },
                )
            }
        }.toString()
        settings.setTelegramChats(encoded)
    }

    private fun decodeChats(raw: String): List<TelegramBot.Chat> {
        if (raw.isBlank()) return emptyList()
        val array = runCatching { NovaJson.parseToJsonElement(raw) as? JsonArray }.getOrNull() ?: return emptyList()
        return array.mapNotNull { element ->
            val obj = element as? kotlinx.serialization.json.JsonObject ?: return@mapNotNull null
            val id = obj["id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            TelegramBot.Chat(
                id = id,
                title = obj["title"]?.jsonPrimitive?.contentOrNull ?: id,
                username = obj["username"]?.jsonPrimitive?.contentOrNull,
                type = obj["type"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            )
        }
    }

    /** «@канал» или числовой id можно отправить сразу, не дожидаясь сообщения боту. */
    private fun directChatId(who: String): String? {
        val clean = who.trim().trim('«', '»', '"', '\'')
        if (clean.startsWith("@") && clean.length > 1) return clean
        val digits = clean.filter { it.isDigit() || it == '-' }
        if (digits.length >= 5 && digits.count { it.isDigit() } == clean.count { it.isDigit() }) return digits
        return null
    }

    private fun bestChat(who: String, chats: List<TelegramBot.Chat>): TelegramBot.Chat? {
        val key = normalizeRecipient(who)
        if (key.isBlank()) return null
        val keyStems = TextAnalysis.stems(key)
        return chats.mapNotNull { chat ->
            val title = normalize(chat.title)
            val username = normalize(chat.username.orEmpty())
            val score = when {
                title == key || username == key || chat.id == key -> 100
                username.isNotBlank() && (username.startsWith(key) || key.startsWith(username)) -> 85
                title.startsWith(key) || key.startsWith(title) -> 80
                title.contains(key) || key.contains(title) -> 70
                keyStems.isNotEmpty() && TextAnalysis.stems(chat.title).any { it in keyStems } -> 60
                else -> 0
            }
            if (score > 0) chat to score else null
        }.maxByOrNull { it.second }?.first
    }

    private fun normalizeRecipient(who: String): String = normalize(who)
        .replace(Regex("""^(?:в\s+)?(?:чат|групп\w*|канал\w*|пользовател\w*|контакт\w*|человек\w*)\s+"""), "")
        .removePrefix("@")
        .trim()

    private fun normalize(value: String): String = value.lowercase()
        .replace('ё', 'е')
        .replace(Regex("""[«»"'`]"""), "")
        .replace(Regex("""\s+"""), " ")
        .trim()
}
