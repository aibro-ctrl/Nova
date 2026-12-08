package ai.nova.core.health

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.time.Instant

/**
 * Кольца активности на часах: часы спрашивают — телефон отдаёт сегодняшние цифры.
 *
 * Считать самой часам нечего: шаги за день собирает телефон (Health Connect и свой счётчик),
 * поэтому кольца на часах — те же самые, что в приложении, а не отдельный счёт.
 */
object WearRings {
    /** Часы → телефон: «покажи сегодняшние кольца». */
    const val ASK = "/nova/rings/ask"

    /** Телефон → часы: шаги, активность, калории и расстояние за сегодня. */
    const val STATE = "/nova/rings"

    /** Кольца — не разговор: ждать дольше пары секунд незачем, экран должен ожить сразу. */
    const val TIMEOUT_MS = 4_000L

    data class State(
        val steps: Int = 0,
        val activeMinutes: Int = 0,
        val calories: Int = 0,
        val distanceMeters: Int = 0,
        val at: Instant = Instant.now(),
    ) {
        /** Те же кольца, что рисует телефон: одна правда для обоих экранов. */
        val rings: ActivityRings.Rings get() = ActivityRings.Rings(steps, activeMinutes, calories, distanceMeters)

        val isEmpty: Boolean get() = steps <= 0 && activeMinutes <= 0 && calories <= 0
    }

    fun of(rings: ActivityRings.Rings, at: Instant = Instant.now()): State = State(
        steps = rings.steps,
        activeMinutes = rings.activeMinutes,
        calories = rings.calories,
        distanceMeters = rings.distanceMeters,
        at = at,
    )

    fun encode(state: State): ByteArray = Json.encodeToString(
        JsonObject.serializer(),
        JsonObject(
            mapOf(
                "steps" to JsonPrimitive(state.steps),
                "active" to JsonPrimitive(state.activeMinutes),
                "calories" to JsonPrimitive(state.calories),
                "distance" to JsonPrimitive(state.distanceMeters),
                "at" to JsonPrimitive(state.at.toEpochMilli()),
            ),
        ),
    ).toByteArray()

    fun decode(bytes: ByteArray): State? = runCatching {
        val o = Json.parseToJsonElement(bytes.decodeToString()) as? JsonObject ?: return null
        val at = o["at"]?.jsonPrimitive?.contentOrNull?.toLongOrNull()?.let(Instant::ofEpochMilli) ?: Instant.now()
        State(
            steps = o["steps"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: 0,
            activeMinutes = o["active"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: 0,
            calories = o["calories"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: 0,
            distanceMeters = o["distance"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: 0,
            at = at,
        )
    }.getOrNull()
}
