package ai.nova.core.sync

import ai.nova.core.data.NovaJson
import ai.nova.core.data.instant
import ai.nova.core.data.jsonOf
import ai.nova.core.data.str
import ai.nova.core.remote.RemoteDataSource
import ai.nova.core.remote.SupabaseConfig
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RealtimeCommandsTest {

    @Test fun `адрес realtime строится из адреса проекта`() {
        val cfg = SupabaseConfig("https://abc.supabase.co/", "sb_publishable_x")
        assertEquals(
            "wss://abc.supabase.co/realtime/v1/websocket?apikey=sb_publishable_x&vsn=1.0.0",
            RealtimeCommands.realtimeUrl(cfg),
        )
    }

    @Test fun `подписка слушает только вставки своих команд`() {
        val json = NovaJson.parseToJsonElement(RealtimeCommands.joinMessage("user-1", "token-1", "r1")).jsonObject
        assertEquals("realtime:phone_commands", json["topic"]?.jsonPrimitive?.content)
        assertEquals("phx_join", json["event"]?.jsonPrimitive?.content)
        val payload = json["payload"]!!.jsonObject
        assertEquals("token-1", payload["access_token"]?.jsonPrimitive?.content)
        val change = payload["config"]!!.jsonObject["postgres_changes"]!!.jsonArray.single().jsonObject
        assertEquals("INSERT", change["event"]?.jsonPrimitive?.content)
        assertEquals("phone_commands", change["table"]?.jsonPrimitive?.content)
        assertEquals("user_id=eq.user-1", change["filter"]?.jsonPrimitive?.content)
    }

    private class FakeRemote(private val rows: List<JsonObject>) : RemoteDataSource {
        var lastFilters: Map<String, String>? = null
        var consumed: String? = null

        override suspend fun upsert(table: String, rows: List<JsonObject>) {
            consumed = rows.firstOrNull()?.str("id")
        }

        override suspend fun fetchChanges(table: String, since: Instant?, afterId: String?, limit: Int): List<JsonObject> = rows

        override suspend fun fetchSingle(table: String): JsonObject? = null

        override suspend fun fetchFiltered(table: String, filters: Map<String, String>, order: String, limit: Int): List<JsonObject> {
            lastFilters = filters
            return rows
        }
    }

    @Test fun `ждут только невыполненные свежие команды`() = runTest {
        val now = Instant.parse("2026-12-20T10:00:00Z")
        val old = now.minusSeconds(2 * 24 * 3600)
        val remote = FakeRemote(
            listOf(
                jsonOf("id" to "c1", "kind" to "ring", "note" to "ПК", "created_at" to now.minusSeconds(5), "consumed_at" to null, "deleted" to false),
                jsonOf("id" to "c2", "kind" to "find_watch", "note" to "ПК", "created_at" to now.minusSeconds(2), "consumed_at" to null, "deleted" to false),
                jsonOf("id" to "c3", "kind" to "ring", "note" to "старое", "created_at" to old, "consumed_at" to null, "deleted" to false),
            ),
        )
        val commands = PhoneCommands({ remote }, { now })
        val pending = commands.pending()
        assertEquals(listOf("c1", "c2"), pending.map { it.id })
        assertTrue(pending[0].isRing)
        assertTrue(pending[1].isFindWatch)
        assertFalse(pending[1].isRing)
        assertTrue(commands.consume(pending.first()))
        assertEquals("c1", remote.consumed)
        assertTrue(commands.ringWatch("ПК"))
        assertEquals("find_watch", PhoneCommands.KIND_FIND_WATCH)
    }
}
