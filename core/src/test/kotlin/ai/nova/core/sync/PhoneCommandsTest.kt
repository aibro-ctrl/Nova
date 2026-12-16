package ai.nova.core.sync

import ai.nova.core.remote.RemoteDataSource
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PhoneCommandsTest {

    @Test
    fun `подтверждение проходит при отстающих часах телефона`() = runBlocking {
        val table = FakePhoneCommandsTable()
        val createdAt = Instant.parse("2026-12-16T10:00:00Z")
        val pc = PhoneCommands({ table }, { createdAt })
        assertTrue(pc.ring("DESKTOP-NOVA"))

        // Часы телефона отстали на пять минут: подтверждение всё равно должно пережить last-write-wins.
        val phone = PhoneCommands({ table }, { createdAt.minusSeconds(300) })
        val pending = phone.pending()
        assertEquals(1, pending.size)
        assertTrue(phone.consume(pending.single()), "подтверждение должно отправиться")
        assertTrue(phone.pending().isEmpty(), "выполненная команда больше не приходит")
    }

    @Test
    fun `новые команды находятся после старых выполненных`() = runBlocking {
        val table = FakePhoneCommandsTable()
        val at = Instant.parse("2026-12-16T10:00:00Z")
        val pc = PhoneCommands({ table }, { at })
        val phone = PhoneCommands({ table }, { at.plusSeconds(60) })

        repeat(205) { pc.ring("компьютер-$it") }
        assertEquals(205, phone.pending().size, "старые строки не должны прятать новые команды")

        val first = phone.pending().first()
        assertTrue(phone.consume(first))
        assertEquals(204, phone.pending().size)
        assertTrue(phone.pending().none { it.id == first.id })
    }

    /**
     * Фальшивая таблица phone_commands: повторяет важные свойства PostgREST и триггера.
     * При upsert обязательный kind нужен даже для существующей строки (Postgres проверяет
     * вставляемую строку до разрешения конфликта), а более старый updated_at не перезаписывает новый.
     */
    private class FakePhoneCommandsTable : RemoteDataSource {
        private val rows = LinkedHashMap<String, MutableMap<String, JsonPrimitive>>()
        private var tick = 0L

        override suspend fun upsert(table: String, rows: List<JsonObject>) {
            rows.forEach { row ->
                val id = row["id"]?.jsonPrimitive?.content ?: return@forEach
                val kind = row["kind"]
                if (kind == null || kind is JsonNull) error("null value in column kind violates not-null constraint")
                val existing = this.rows[id]
                if (existing != null) {
                    val oldUpdated = existing["updated_at"]?.content
                    val newUpdated = row["updated_at"]?.jsonPrimitive?.content
                    if (oldUpdated != null && newUpdated != null && newUpdated < oldUpdated) return@forEach
                }
                val merged = LinkedHashMap(existing ?: emptyMap())
                row.forEach { (key, value) -> (value as? JsonPrimitive)?.let { merged[key] = it } }
                merged["server_updated_at"] = JsonPrimitive(nextServerTime())
                this.rows[id] = merged
            }
        }

        override suspend fun fetchChanges(table: String, since: Instant?, afterId: String?, limit: Int): List<JsonObject> {
            val all = rows.map { (id, fields) ->
                JsonObject(fields + ("id" to JsonPrimitive(id)))
            }.sortedWith(compareBy({ it["server_updated_at"]!!.jsonPrimitive.content }, { it["id"]!!.jsonPrimitive.content }))
            val filtered = all.filter { row ->
                if (since == null) return@filter true
                val at = Instant.parse(row["server_updated_at"]!!.jsonPrimitive.content)
                val id = row["id"]!!.jsonPrimitive.content
                at > since || (at == since && (afterId == null || id > afterId))
            }
            return filtered.take(limit)
        }

        override suspend fun fetchSingle(table: String): JsonObject? = fetchChanges(table, null, null, 1).firstOrNull()

        private fun nextServerTime(): String =
            Instant.parse("2026-12-16T11:00:00Z").plusSeconds(++tick).toString()
    }
}
