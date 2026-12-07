package ai.nova.core.health

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

/**
 * Разговор с Новой с часов: часы спрашивают — телефон отвечает.
 *
 * Ответы и разбор фраз живут на телефоне (там модель и все данные), часы — только микрофон
 * и экран. Формат общий для обеих сторон, меняется в одном месте.
 */
object WearChat {
    /** Часы → телефон: вопрос или команда. */
    const val ASK = "/nova/chat"

    /** Телефон → часы: ответ на конкретный вопрос (по [Answer.id]). */
    const val ANSWER = "/nova/chat/answer"

    data class Request(val id: String, val text: String)

    data class Answer(val id: String, val text: String, val ok: Boolean = true)

    /** Номер вопроса: по нему часы отличают свой ответ от чужого. */
    fun nextId(at: Long = System.currentTimeMillis()): String = at.toString()

    fun encode(request: Request): ByteArray = Json.encodeToString(
        JsonObject.serializer(),
        JsonObject(mapOf("id" to JsonPrimitive(request.id), "text" to JsonPrimitive(request.text))),
    ).toByteArray()

    fun decodeRequest(bytes: ByteArray): Request? = runCatching {
        val o = Json.parseToJsonElement(bytes.decodeToString()) as? JsonObject ?: return null
        val text = o["text"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (text.isEmpty()) return null
        Request(id = o["id"]?.jsonPrimitive?.contentOrNull.orEmpty(), text = text)
    }.getOrNull()

    fun encode(answer: Answer): ByteArray = Json.encodeToString(
        JsonObject.serializer(),
        JsonObject(
            mapOf(
                "id" to JsonPrimitive(answer.id),
                "text" to JsonPrimitive(answer.text),
                "ok" to JsonPrimitive(answer.ok),
            ),
        ),
    ).toByteArray()

    fun decodeAnswer(bytes: ByteArray): Answer? = runCatching {
        val o = Json.parseToJsonElement(bytes.decodeToString()) as? JsonObject ?: return null
        Answer(
            id = o["id"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            text = o["text"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            ok = o["ok"]?.jsonPrimitive?.contentOrNull?.toBooleanStrictOrNull() ?: true,
        )
    }.getOrNull()

    /** Дольше ждать ответа на часах смысла нет: человек уже смотрит на телефон. */
    const val ANSWER_TIMEOUT_MS = 20_000L
}
