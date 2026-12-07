package ai.nova.core.health

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.time.Instant

/**
 * Что часы присылают телефону: шаги, пульс и сон за день.
 *
 * Формат общий для приложения на часах и приёма на телефоне — меняется в одном месте.
 * Данные идут напрямую между своими устройствами (Wear OS Data Layer), без сервера.
 */
object WearHealth {
    /** Путь сообщения в Data Layer. */
    const val PATH = "/nova/health"

    /** Как называть источник в журнале: «часы». */
    const val SOURCE = "часы"

    data class Sample(
        val steps: Int = 0,
        val pulse: Int = 0,
        val sleepHours: Double = 0.0,
        val at: Instant = Instant.now(),
    ) {
        val isEmpty: Boolean get() = steps <= 0 && pulse <= 0 && sleepHours <= 0.0

        /** Описание для экрана часов и журнала. */
        fun describe(): String = buildList {
            if (steps > 0) add("$steps шагов")
            if (pulse > 0) add("пульс $pulse")
            if (sleepHours > 0.0) add("сон $sleepHours ч")
        }.joinToString(" · ").ifEmpty { "нет данных" }
    }

    fun encode(sample: Sample): ByteArray = Json.encodeToString(
        JsonObject.serializer(),
        JsonObject(
            mapOf(
                "steps" to JsonPrimitive(sample.steps),
                "pulse" to JsonPrimitive(sample.pulse),
                "sleep" to JsonPrimitive(sample.sleepHours),
                "at" to JsonPrimitive(sample.at.toEpochMilli()),
            ),
        ),
    ).toByteArray()

    fun decode(bytes: ByteArray): Sample? = runCatching {
        val o = Json.parseToJsonElement(bytes.decodeToString()) as? JsonObject ?: return null
        val at = o["at"]?.jsonPrimitive?.contentOrNull?.toLongOrNull()?.let(Instant::ofEpochMilli) ?: Instant.now()
        Sample(
            steps = o["steps"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: 0,
            pulse = o["pulse"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: 0,
            sleepHours = o["sleep"]?.jsonPrimitive?.contentOrNull?.toDoubleOrNull() ?: 0.0,
            at = at,
        )
    }.getOrNull()
}
