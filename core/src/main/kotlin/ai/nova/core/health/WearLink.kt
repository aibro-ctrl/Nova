package ai.nova.core.health

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.time.Instant

/**
 * Проверка связи «телефон ↔ часы»: телефон спрашивает — часы отвечают, что они за устройство
 * и что сейчас показывают.
 *
 * Нужно для настроек здоровья: человек видит, какие часы уже связаны, отвечают ли они и какие
 * цифры пойдут в приложение. Формат общий для обоих приложений — меняется здесь.
 */
object WearLink {
    /** Телефон → часы: «ты здесь?». */
    const val PING = "/nova/watch/ping"

    /** Часы → телефон: модель, шаги, пульс и сон — заодно видно, что датчики живы. */
    const val PONG = "/nova/watch/pong"

    /** Связанные часы обычно отвечают сразу; ждать дольше — значит, их нет рядом. */
    const val TIMEOUT_MS = 5_000L

    data class Pong(
        val model: String = "",
        val steps: Int = 0,
        val pulse: Int = 0,
        val sleepHours: Double = 0.0,
        val at: Instant = Instant.now(),
    ) {
        /** Короткая подпись для настроек: телефон и шаги часов. */
        fun describe(): String = buildList {
            add("шаги $steps")
            if (pulse > 0) add("пульс $pulse")
            if (sleepHours > 0.0) add("сон $sleepHours ч")
        }.joinToString(" · ")
    }

    fun encode(pong: Pong): ByteArray = Json.encodeToString(
        JsonObject.serializer(),
        JsonObject(
            mapOf(
                "model" to JsonPrimitive(pong.model),
                "steps" to JsonPrimitive(pong.steps),
                "pulse" to JsonPrimitive(pong.pulse),
                "sleep" to JsonPrimitive(pong.sleepHours),
                "at" to JsonPrimitive(pong.at.toEpochMilli()),
            ),
        ),
    ).toByteArray()

    fun decode(bytes: ByteArray): Pong? = runCatching {
        val o = Json.parseToJsonElement(bytes.decodeToString()) as? JsonObject ?: return null
        Pong(
            model = o["model"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            steps = o["steps"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: 0,
            pulse = o["pulse"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: 0,
            sleepHours = o["sleep"]?.jsonPrimitive?.contentOrNull?.toDoubleOrNull() ?: 0.0,
            at = o["at"]?.jsonPrimitive?.contentOrNull?.toLongOrNull()?.let(Instant::ofEpochMilli) ?: Instant.now(),
        )
    }.getOrNull()
}
