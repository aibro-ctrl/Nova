package ai.nova.core.sync

import ai.nova.core.data.LocalStore
import ai.nova.core.data.NovaJson
import ai.nova.core.db.NovaDatabase
import ai.nova.core.model.MessageRole
import ai.nova.core.model.NoteKind
import ai.nova.core.util.FixedTimeSource
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.time.Instant
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Google Таблица: что уехало, что вернулось и как отключается история разговоров. */
class SheetsSyncEngineTest {

    private val time = FixedTimeSource(Instant.parse("2026-09-25T09:00:00Z"), ZoneId.of("Europe/Moscow"))
    private val jsonHeaders = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())

    private fun store(): LocalStore = LocalStore(
        JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { NovaDatabase.Schema.create(it) },
        time,
        Dispatchers.Unconfined,
    )

    @Test
    fun sendsLocalRowsAndReportsSuccess() = runTest {
        val store = store()
        store.notes.create(NoteKind.NOTE, "Заголовок", "текст")
        var body: String? = null
        val engine = SheetsSyncEngine(
            store = store,
            http = HttpClient(MockEngine { req ->
                body = (req.body as TextContent).text
                respond("""{"ok":true,"rows":[],"tooLong":0}""", HttpStatusCode.OK, jsonHeaders)
            }),
            config = { SheetsSyncEngine.Config("sheet-id", "https://script", "token") },
        )

        val report = engine.sync()

        assertTrue(report.ok)
        assertEquals(1, report.sent)
        val sent = NovaJson.parseToJsonElement(assertNotNull(body)).jsonObject
        assertEquals("sync", sent["action"]!!.jsonPrimitive.content)
        assertEquals("sheet-id", sent["spreadsheetId"]!!.jsonPrimitive.content)
    }

    @Test
    fun newerRemoteRowIsPulledIntoStore() = runTest {
        val store = store()
        store.notes.create(NoteKind.NOTE, "Старое", "текст")
        val local = store.notes.allRows().single()
        val remote = buildJsonObject {
            put("ok", true)
            put("rows", JsonArray(listOf(buildJsonObject {
                put("table", "notes")
                put("id", local.id)
                put("updatedAt", local.updatedAt + 5_000)
                put("deleted", false)
                put("payload", local.payload.toString())
            })))
            put("tooLong", 0)
        }
        var syncedAt: Instant? = null
        val engine = SheetsSyncEngine(
            store = store,
            http = HttpClient(MockEngine { respond(remote.toString(), HttpStatusCode.OK, jsonHeaders) }),
            config = { SheetsSyncEngine.Config("sheet-id", "https://script", "token") },
            onSynced = { syncedAt = it },
        )

        val report = engine.sync()

        assertEquals(1, report.pulled)
        assertNotNull(syncedAt)
    }

    @Test
    fun chatHistoryCanBeExcluded() = runTest {
        val store = store()
        store.conversations.add("conv-1", MessageRole.USER, "привет")
        val engine = SheetsSyncEngine(
            store = store,
            http = HttpClient(MockEngine { respond("""{"ok":true,"rows":[],"tooLong":0}""", HttpStatusCode.OK, jsonHeaders) }),
            config = { SheetsSyncEngine.Config("sheet-id", "https://script", "token") },
            includeChat = { false },
        )

        assertEquals(0, engine.sync().sent)
    }

    @Test
    fun unconfiguredSyncDoesNotTouchNetwork() = runTest {
        val engine = SheetsSyncEngine(
            store = store(),
            http = HttpClient(MockEngine { error("сеть не должна вызываться") }),
            config = { null },
        )

        assertEquals(SheetsSyncEngine.NOT_CONFIGURED, engine.sync().error)
        assertEquals(SheetsSyncEngine.NOT_CONFIGURED, engine.test().error)
    }
}
