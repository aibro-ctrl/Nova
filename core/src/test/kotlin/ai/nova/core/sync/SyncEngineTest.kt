package ai.nova.core.sync

import ai.nova.core.data.LocalStore
import ai.nova.core.db.NovaDatabase
import ai.nova.core.model.NoteKind
import ai.nova.core.remote.RemoteDataSource
import ai.nova.core.remote.RemoteException
import ai.nova.core.util.FixedTimeSource
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * Эмулятор Supabase: хранит строки по владельцу (как RLS), проставляет server_updated_at
 * и применяет last-write-wins как серверный триггер из миграции.
 */
class FakeSupabase {
    var currentUser = "user-a"
    var offline = false
    /** Как в Postgres: все строки одного запроса получают одну и ту же метку server_updated_at. */
    var sharedStamp = false
    private var serverClock = Instant.parse("2026-09-25T00:00:00Z")
    val tables = HashMap<String, LinkedHashMap<String, JsonObject>>()

    fun remoteFor(user: String): RemoteDataSource = object : RemoteDataSource {
        override suspend fun upsert(table: String, rows: List<JsonObject>) {
            currentUser = user
            if (offline) throw RemoteException.Offline()
            val t = tables.getOrPut(table) { LinkedHashMap() }
            if (sharedStamp) serverClock = serverClock.plusSeconds(1)
            for (row in rows) {
                val id = (row["id"] as JsonPrimitive).content
                val existing = t[id]
                if (existing != null && existing.s("user_id") != user) throw RemoteException.Http(403, "row-level security")
                if (existing != null && Instant.parse(row.s("updated_at")!!).isBefore(Instant.parse(existing.s("updated_at")!!))) continue
                if (!sharedStamp) serverClock = serverClock.plusSeconds(1)
                t[id] = JsonObject(row + mapOf("user_id" to JsonPrimitive(user), "server_updated_at" to JsonPrimitive(serverClock.toString())))
            }
        }

        override suspend fun fetchChanges(table: String, since: Instant?, afterId: String?, limit: Int): List<JsonObject> {
            if (offline) throw RemoteException.Offline()
            fun stamp(r: JsonObject) = Instant.parse(r.s("server_updated_at")!!)
            return tables[table].orEmpty().values
                .filter { it.s("user_id") == user }
                .filter { r ->
                    since == null || stamp(r).isAfter(since) ||
                        (afterId != null && stamp(r) == since && r.s("id")!! > afterId)
                }
                .sortedWith(compareBy({ stamp(it) }, { it.s("id") }))
                .take(limit)
        }

        override suspend fun fetchSingle(table: String): JsonObject? =
            tables[table]?.values?.firstOrNull { it.s("user_id") == user }
    }

    private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull
}

class SyncEngineTest {
    private val time = FixedTimeSource(Instant.parse("2026-09-25T09:00:00Z"), ZoneId.of("Europe/Moscow"))
    private fun device(): LocalStore = LocalStore(JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { NovaDatabase.Schema.create(it) }, time, Dispatchers.Unconfined)
    private fun engine(store: LocalStore, remote: RemoteDataSource) = SyncEngine(store, remote, userId = { "user-a" })

    @Test fun localDataUploadedAndDownloadedOnSecondDevice() = runTest {
        val server = FakeSupabase()
        val phone = device(); val pc = device()
        phone.notes.create(NoteKind.IDEA, "Приложение для холодильника", "учёт продуктов")
        phone.expenses.create(85_000, "RUB", "Продукты", "", LocalDate.of(2026, 9, 25))
        phone.tasks.create("Купить молоко")
        val r1 = engine(phone, server.remoteFor("user-a")).sync()
        assertTrue(r1.ok)
        assertEquals(3, r1.pushed)
        assertEquals(0, phone.pendingChanges())

        val r2 = engine(pc, server.remoteFor("user-a")).sync()
        assertEquals(3, r2.pulled)
        assertEquals("Приложение для холодильника", pc.notes.all().single().title)
        assertEquals(85_000, pc.expenses.all().single().amountMinor)
        assertEquals(0, pc.pendingChanges(), "скачанные записи не должны помечаться к отправке")
    }

    @Test fun offlineChangesAreKeptAndSyncedLater() = runTest {
        val server = FakeSupabase()
        val phone = device()
        server.offline = true
        phone.tasks.create("Задача без интернета")
        val report = engine(phone, server.remoteFor("user-a")).sync()
        assertTrue(report.offline)
        assertEquals(1, phone.pendingChanges(), "данные не теряются без сети")
        assertEquals("Задача без интернета", phone.tasks.all().single().title)

        server.offline = false
        val retry = engine(phone, server.remoteFor("user-a")).sync()
        assertTrue(retry.ok)
        assertEquals(0, phone.pendingChanges())
        assertEquals(1, server.tables["tasks"]!!.size)
    }

    @Test fun concurrentNoteEditsAreMergedWithoutLoss() = runTest {
        val server = FakeSupabase()
        val phone = device(); val pc = device()
        val note = phone.notes.create(NoteKind.NOTE, "Идеи для дня рождения", "")
        engine(phone, server.remoteFor("user-a")).sync()
        engine(pc, server.remoteFor("user-a")).sync()

        // Оба устройства офлайн дописывают в одну заметку.
        phone.notes.append(note.id, "Игра Secret Identity")
        time.advanceMillis(1000)
        pc.notes.append(note.id, "Парфюмерный адвент")

        engine(phone, server.remoteFor("user-a")).sync()
        val pcReport = engine(pc, server.remoteFor("user-a")).sync()
        assertEquals(1, pcReport.conflicts)
        engine(phone, server.remoteFor("user-a")).sync()

        for (d in listOf(phone, pc)) {
            val content = d.notes.get(note.id)!!.content
            assertTrue(content.contains("Secret Identity"), content)
            assertTrue(content.contains("Парфюмерный адвент"), content)
        }
        assertEquals(phone.notes.get(note.id)!!.content, pc.notes.get(note.id)!!.content)
    }

    @Test fun lastWriteWinsForSimpleRecordsAndDeletesPropagate() = runTest {
        val server = FakeSupabase()
        val phone = device(); val pc = device()
        val task = phone.tasks.create("Позвонить клиенту")
        engine(phone, server.remoteFor("user-a")).sync()
        engine(pc, server.remoteFor("user-a")).sync()

        phone.tasks.setDone(task.id, true)
        time.advanceMillis(5000)
        pc.tasks.update(pc.tasks.get(task.id)!!.copy(title = "Позвонить клиенту до обеда"))
        engine(phone, server.remoteFor("user-a")).sync()
        engine(pc, server.remoteFor("user-a")).sync()
        engine(phone, server.remoteFor("user-a")).sync()
        assertEquals("Позвонить клиенту до обеда", phone.tasks.get(task.id)!!.title)

        pc.tasks.delete(task.id)
        engine(pc, server.remoteFor("user-a")).sync()
        engine(phone, server.remoteFor("user-a")).sync()
        assertTrue(phone.tasks.all().isEmpty(), "удаление (tombstone) должно синхронизироваться")
    }

    @Test fun otherUsersDataIsNeverVisible() = runTest {
        val server = FakeSupabase()
        val alice = device(); val bob = device()
        alice.memories.create("Секрет Алисы", "fact")
        engine(alice, server.remoteFor("user-a")).sync()
        SyncEngine(bob, server.remoteFor("user-b"), userId = { "user-b" }).sync()
        assertTrue(bob.memories.all().isEmpty())
    }

    @Test fun cannotOverwriteForeignRowById() = runTest {
        val server = FakeSupabase()
        val alice = device()
        val m = alice.memories.create("Секрет", "fact")
        engine(alice, server.remoteFor("user-a")).sync()
        val row = server.tables["memories"]!![m.id]!!
        assertFailsWith<RemoteException.Http> {
            server.remoteFor("user-b").upsert("memories", listOf(JsonObject(row + ("content" to JsonPrimitive("взлом")))))
        }
    }

    @Test fun accountSwitchDoesNotPushOldRowsIntoNewAccount() = runTest {
        val server = FakeSupabase()
        val pc = device()
        val task = pc.tasks.create("Задача прежнего аккаунта")
        assertTrue(engine(pc, server.remoteFor("user-a")).sync().ok)

        // На компьютере вышли и вошли в другой аккаунт, а локальная база осталась (старые сборки).
        val asB = SyncEngine(pc, server.remoteFor("user-b"), userId = { "user-b" }).sync()
        assertTrue(asB.ok, "смена аккаунта не должна давать 403: ${asB.error}")
        assertTrue(pc.tasks.all().isEmpty(), "записи прежнего аккаунта не переносятся в новый")
        assertEquals(
            "user-a",
            (server.tables["tasks"]!![task.id]!!["user_id"] as JsonPrimitive).content,
            "строка осталась у своего владельца",
        )

        // Возврат в прежний аккаунт снова подтягивает его данные из облака.
        assertTrue(SyncEngine(pc, server.remoteFor("user-a"), userId = { "user-a" }).sync().ok)
        assertEquals("Задача прежнего аккаунта", pc.tasks.all().single().title)
    }

    @Test fun pagesWithSharedTimestampLoseNothing() = runTest {
        val server = FakeSupabase().apply { sharedStamp = true }
        val laptop = device(); val phone = device()
        // 7 записей одним запросом: у всех одна метка сервера; страница — 3 строки, граница режет группу.
        repeat(7) { laptop.memories.create("факт $it", "fact") }
        engine(laptop, server.remoteFor("user-a")).sync()
        SyncEngine(phone, server.remoteFor("user-a"), userId = { "user-a" }, pageSize = 3).sync()
        assertEquals(7, phone.memories.all().size, "ни одна строка с общей меткой не должна потеряться на границе страницы")
    }

    @Test fun chatTableSkippedUntilEnabled() = runTest {
        val server = FakeSupabase()
        val a = device(); val b = device()
        a.conversations.add("conv-1", ai.nova.core.model.MessageRole.USER, "личная переписка")
        a.notes.create(NoteKind.NOTE, "заметка", "текст")
        SyncEngine(a, server.remoteFor("user-a"), userId = { "user-a" }, tableEnabled = { it != "conversation_messages" }).sync()
        assertTrue(server.tables["conversation_messages"].isNullOrEmpty(), "переписка не должна уходить на сервер без согласия")
        assertEquals(1, server.tables["notes"]?.size)
        SyncEngine(a, server.remoteFor("user-a"), userId = { "user-a" }).sync()
        assertEquals(1, server.tables["conversation_messages"]?.size, "после включения переписка синхронизируется")
    }

    @Test fun profilePushedWithoutColumnsMissingOnServer() = runTest {
        val server = FakeSupabase()
        val phone = device()
        val profile = FakeProfile()
        // Миграция с новыми полями не применена: сервер знает только старые колонки.
        val remote = server.remoteFor("user-a").rejectingColumns(
            setOf("user_name", "city", "birthday", "age_years", "gender", "shoe_size", "top_size", "bottom_size", "settings"),
        )
        val report = SyncEngine(phone, remote, profile, userId = { "user-a" }).sync()

        assertTrue(report.ok, "профиль не должен ломать синхронизацию целиком: ${report.error}")
        val row = server.tables["profiles"]!!.values.single()
        assertEquals("Нова", (row["assistant_name"] as JsonPrimitive).content, "остальные поля профиля должны уехать")
        assertTrue("age_years" !in row, "колонки, которой нет на сервере, в запросе быть не должно")
        assertTrue(profile.dirty, "профиль остаётся неотправленным: после миграции он дошлётся сам")
    }

    @Test fun profileMarkedSyncedWhenServerAcceptsEverything() = runTest {
        val server = FakeSupabase()
        val phone = device()
        val profile = FakeProfile()
        SyncEngine(phone, server.remoteFor("user-a"), profile, userId = { "user-a" }).sync()
        assertTrue(!profile.dirty)
        assertEquals("Москва", (server.tables["profiles"]!!.values.single()["city"] as JsonPrimitive).content)
    }

    @Test fun encryptedProfileRestoresProfileFieldsOnSecondDevice() = runTest {
        val server = FakeSupabase()
        val key = ByteArray(32) { (it + 1).toByte() }
        val phoneProfile = MutableProfile(name = "Ася", city = "Москва", userName = "Алексей")
        SyncEngine(
            device(),
            ai.nova.core.crypto.EncryptedRemote(server.remoteFor("user-a")) { key },
            phoneProfile,
            userId = { "user-a" },
        ).sync()

        val row = server.tables["profiles"]!!.values.single()
        assertTrue("enc" in row, "профиль лежит в зашифрованной колонке")
        assertTrue(row["user_name"].toString() == "null", "имя не остаётся открытым текстом")

        val pcProfile = MutableProfile()
        val report = SyncEngine(
            device(),
            ai.nova.core.crypto.EncryptedRemote(server.remoteFor("user-a")) { key },
            pcProfile,
            userId = { "user-a" },
        ).sync()

        assertTrue(report.ok, "синхронизация второго устройства: ${report.error}")
        assertEquals("Ася", pcProfile.name)
        assertEquals("Москва", pcProfile.city)
        assertEquals("Алексей", pcProfile.userName)
    }

    @Test fun explicitLoginRestoresProfileEvenIfLocalLooksNewer() = runTest {
        val server = FakeSupabase()
        val key = ByteArray(32) { (it + 7).toByte() }
        val phoneProfile = MutableProfile(name = "Ася", city = "Москва", userName = "Алексей")
        SyncEngine(
            device(),
            ai.nova.core.crypto.EncryptedRemote(server.remoteFor("user-a")) { key },
            phoneProfile,
            userId = { "user-a" },
        ).sync()

        // На устройстве остались локальные значения с прошлой сессии, помеченные более новыми.
        val stale = MutableProfile(
            name = "Старое имя",
            city = "Старый город",
            userName = "Старый пользователь",
            initialUpdated = Instant.parse("2030-01-01T00:00:00Z"),
        )
        val engine = SyncEngine(
            device(),
            ai.nova.core.crypto.EncryptedRemote(server.remoteFor("user-a")) { key },
            stale,
            userId = { "user-a" },
        )

        assertTrue(engine.restoreProfile(), "явный вход должен забрать профиль из аккаунта")
        assertEquals("Ася", stale.name)
        assertEquals("Москва", stale.city)
        assertEquals("Алексей", stale.userName)
    }

    @Test fun profileMarkedSyncedWithTimestampRaisedWhileReadingLocal() = runTest {
        val server = FakeSupabase()
        val phone = device()
        // Настройки меняются без touchProfile: local() сам поднимает метку, и dirty снимается уже по ней.
        val profile = TimestampingProfile()
        SyncEngine(phone, server.remoteFor("user-a"), profile, userId = { "user-a" }).sync()

        assertEquals(profile.bumped, profile.marked, "markSynced должен получить новую метку, а не старую")
        assertTrue(!profile.dirty)
    }

    /** Ответ PostgREST ровно в том виде, в каком его возвращает сервер без применённой миграции. */
    private fun RemoteDataSource.rejectingColumns(missing: Set<String>): RemoteDataSource {
        val base = this
        return object : RemoteDataSource by base {
            override suspend fun upsert(table: String, rows: List<JsonObject>) {
                val bad = rows.flatMap { it.keys }.firstOrNull { it in missing }
                if (table == SyncEngine.PROFILE_TABLE && bad != null) {
                    throw RemoteException.Http(400, """{"code":"PGRST204","message":"Could not find the '$bad' column of 'profiles' in the schema cache"}""")
                }
                base.upsert(table, rows)
            }
        }
    }

    /** Простейший профиль, который запоминает приехавшие поля. */
    private class MutableProfile(
        var name: String = "Нова",
        var city: String = "",
        var userName: String = "",
        initialUpdated: Instant? = null,
    ) : ProfileSync {
        private var updated: Instant? = initialUpdated
        private var dirty = true

        override suspend fun local(): JsonObject = JsonObject(
            mapOf(
                "assistant_name" to JsonPrimitive(name),
                "city" to JsonPrimitive(city),
                "user_name" to JsonPrimitive(userName),
                "updated_at" to JsonPrimitive((updated ?: Instant.ofEpochMilli(1)).toString()),
            ),
        )

        override suspend fun localUpdatedAt(): Instant? = updated
        override suspend fun isDirty(): Boolean = dirty
        override suspend fun applyRemote(profile: JsonObject) {
            fun s(k: String) = (profile[k] as? JsonPrimitive)?.contentOrNull
            name = s("assistant_name") ?: name
            city = s("city") ?: city
            userName = s("user_name") ?: userName
            updated = s("updated_at")?.let(Instant::parse) ?: updated
            dirty = false
        }
        override suspend fun markSynced(updatedAt: Instant) { dirty = false }
    }

    /** local() обновляет метку (так делает SettingsRepository), markSynced должен получить именно её. */
    private class TimestampingProfile : ProfileSync {
        var dirty = true
        val bumped = Instant.parse("2026-10-01T10:00:00Z")
        var marked: Instant? = null
        private var updated: Instant? = Instant.parse("2026-09-25T09:00:00Z")

        override suspend fun local(): JsonObject {
            updated = bumped
            return JsonObject(
                mapOf(
                    "assistant_name" to JsonPrimitive("Нова"),
                    "updated_at" to JsonPrimitive(bumped.toString()),
                ),
            )
        }

        override suspend fun localUpdatedAt(): Instant? = updated
        override suspend fun isDirty(): Boolean = dirty
        override suspend fun applyRemote(profile: JsonObject) = Unit
        override suspend fun markSynced(updatedAt: Instant) {
            marked = updatedAt
            dirty = false
        }
    }

    private class FakeProfile : ProfileSync {
        var dirty = true
        private val updated = Instant.parse("2026-09-25T09:00:00Z")
        override suspend fun local(): JsonObject = JsonObject(
            mapOf(
                "assistant_name" to JsonPrimitive("Нова"),
                "user_name" to JsonPrimitive("Алексей"),
                "city" to JsonPrimitive("Москва"),
                "birthday" to JsonPrimitive("1990-05-04"),
                "age_years" to JsonPrimitive(35),
                "gender" to JsonPrimitive("male"),
                "shoe_size" to JsonPrimitive("42"),
                "top_size" to JsonPrimitive("L"),
                "bottom_size" to JsonPrimitive("32"),
                "settings" to JsonObject(mapOf("theme" to JsonPrimitive("dark"))),
                "updated_at" to JsonPrimitive(updated.toString()),
            )
        )
        override suspend fun localUpdatedAt(): Instant = updated
        override suspend fun isDirty(): Boolean = dirty
        override suspend fun applyRemote(profile: JsonObject) = Unit
        override suspend fun markSynced(updatedAt: Instant) { dirty = false }
    }

    @Test fun legacyLocalDataFromAnotherAccountIsWipedBeforeFirstSync() = runTest {
        val server = FakeSupabase()
        val phone = device()
        val old = phone.notes.create(NoteKind.NOTE, "Заметка старого аккаунта", "текст")
        assertTrue(engine(phone, server.remoteFor("user-a")).sync().ok)

        // Старая сборка не хранила метку аккаунта, но курсор таблицы уже был.
        phone.db.syncStateQueries.deleteAll()
        phone.setCursor("notes", Instant.parse("2026-09-25T09:00:00Z").toString())

        val asB = SyncEngine(phone, server.remoteFor("user-b"), userId = { "user-b" }).sync()
        assertTrue(asB.ok, "старые данные не должны давать RLS 403: ${asB.error}")
        assertTrue(phone.notes.all().isEmpty(), "заметки прежнего аккаунта не остаются у нового")
        assertEquals("user-a", (server.tables["notes"]!![old.id]!!["user_id"] as JsonPrimitive).content)
    }

    @Test fun foreignDirtyRowIsHiddenAndDoesNotBlockOtherNotes() = runTest {
        val server = FakeSupabase()
        val phone = device()
        val foreign = phone.notes.create(NoteKind.NOTE, "Чужая заметка", "текст")
        assertTrue(engine(phone, server.remoteFor("user-a")).sync().ok)

        // Аккаунт уже помечен как новый, но в локальной базе осталась изменённая строка прежнего.
        phone.notes.append(foreign.id, "правка")
        phone.setCursor(SyncEngine.ACCOUNT_KEY, "user-b")
        phone.notes.create(NoteKind.NOTE, "Своя заметка", "текст")
        val report = SyncEngine(phone, server.remoteFor("user-b"), userId = { "user-b" }).sync()

        assertTrue(report.ok, "RLS одной строки не должен ломать синхронизацию: ${report.error}")
        assertEquals(listOf("Своя заметка"), phone.notes.all().map { it.title })
        assertEquals(0, phone.pendingChanges(), "скрытая чужая строка не должна снова и снова отправляться")
        assertEquals(2, server.tables["notes"]!!.size)
        assertEquals("user-a", (server.tables["notes"]!![foreign.id]!!["user_id"] as JsonPrimitive).content)
    }
}
