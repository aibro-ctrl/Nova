package ai.nova.core.health

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.security.MessageDigest
import java.time.Instant

/**
 * Передача здоровья телефон → компьютер по домашней сети: без аккаунта и без интернета.
 *
 * Как это работает: компьютер в разделе «Здоровье» показывает код и слушает порт. Телефон находит
 * компьютер широковещательным запросом в той же сети, отправляет данные с кодом в заголовке,
 * компьютер отвечает, сколько записей принял. Содержимое идёт по сети открытым текстом, но только
 * внутри локальной сети и только по нажатию человека — обычной синхронизацией оно едет зашифрованным.
 */
object HealthTransfer {
    /** HTTP-порт приёма на компьютере. */
    const val PORT = 8793
    /** Широковещательный порт поиска компьютера в сети. */
    const val DISCOVER_PORT = 8794
    const val DISCOVER = "NOVA-HEALTH?"
    const val ANSWER = "NOVA-HERE"
    const val PATH = "/health"
    const val HEADER_CODE = "X-Nova-Code"
    /** Код живёт до перезапуска компьютера: приложение выдаёт новый при старте. */
    const val CODE_LENGTH = 6

    /**
     * Код в виде QR: на компьютере он рисуется рядом с цифрами, на телефоне — наводится камера.
     * Внутри только сам код: ни адреса, ни данных здоровья, поэтому кодом можно делиться так же смело,
     * как и цифрами на экране.
     */
    fun qrText(code: String): String = "nova://health/" + code.filter { it.isDigit() }.take(CODE_LENGTH)

    /** Код из отсканированного QR; null — это не наш код. */
    fun codeFromQr(text: String): String? = runCatching {
        val t = text.trim()
        if (!t.startsWith("nova://health/", ignoreCase = true)) return null
        val digits = t.substringAfterLast('/').filter { it.isDigit() }
        digits.takeIf { it.length == CODE_LENGTH }
    }.getOrNull()

    fun encode(entries: List<HabitEntry>): String = Json.encodeToString(
        JsonObject.serializer(),
        JsonObject(
            mapOf(
                "version" to JsonPrimitive(1),
                "entries" to JsonArray(
                    entries.map { e ->
                        JsonObject(
                            mapOf(
                                "id" to JsonPrimitive(e.id),
                                "kind" to JsonPrimitive(e.kind),
                                "name" to JsonPrimitive(e.name),
                                "amount" to JsonPrimitive(e.amount),
                                "at" to JsonPrimitive(e.at.toEpochMilli()),
                            ),
                        )
                    },
                ),
            ),
        ),
    )

    fun decode(text: String): List<HabitEntry> = runCatching {
        val root = Json.parseToJsonElement(text) as? JsonObject ?: return emptyList()
        val list = root["entries"] as? JsonArray ?: return emptyList()
        list.mapNotNull { element ->
            val o = element as? JsonObject ?: return@mapNotNull null
            val id = o["id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            HabitEntry(
                id = id,
                kind = o["kind"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                name = o["name"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                amount = o["amount"]?.jsonPrimitive?.contentOrNull?.toDoubleOrNull() ?: 1.0,
                at = Instant.ofEpochMilli(o["at"]?.jsonPrimitive?.longOrNull ?: Instant.now().toEpochMilli()),
            )
        }
    }.getOrDefault(emptyList())

    fun randomCode(): String = (0 until CODE_LENGTH).map { ('0'..'9').random() }.joinToString("")

    /**
     * Отпечаток сводки: по нему телефон понимает, есть ли что отправлять на компьютер.
     * За день цифра может измениться, а записей остаться столько же, поэтому сравниваем содержимое, а не количество.
     */
    fun fingerprint(entries: List<HabitEntry>): String =
        entries.sortedBy { it.id }
            .joinToString("|") { "${it.id}:${it.kind}:${it.amount}:${it.at.toEpochMilli()}" }
            .let { MessageDigest.getInstance("SHA-256").digest(it.toByteArray()) }
            .joinToString("") { "%02x".format(it) }
}
