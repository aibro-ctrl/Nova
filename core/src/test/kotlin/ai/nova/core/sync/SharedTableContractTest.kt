package ai.nova.core.sync

import ai.nova.core.data.LocalStore
import ai.nova.core.db.NovaDatabase
import ai.nova.core.model.NoteKind
import ai.nova.core.util.FixedTimeSource
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import java.time.Instant
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Контракт общей серверной таблицы (см. docs/adr/0001-health-sync-as-notes.md).
 *
 * Две локальные таблицы могут жить в одной таблице на сервере (здоровье — строками заметок).
 * Тогда обязательны три вещи: разные ключи синхронизации (свои курсоры и свои тумблеры),
 * взаимная фильтрация строк и отсутствие «третьей стороны», которая не знает о разделении.
 * Тест падает, если кто-то добавит таблицу в общую серверную и забудет это правило.
 */
class SharedTableContractTest {
    private val time = FixedTimeSource(Instant.parse("2026-12-05T09:00:00Z"), ZoneId.of("Europe/Moscow"))

    private fun device(): LocalStore =
        LocalStore(JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { NovaDatabase.Schema.create(it) }, time, Dispatchers.Unconfined)

    @Test fun tablesWithSameRemoteTableHaveOwnCursorAndOwnRows() = runTest {
        val store = device()
        val from = time.today().atStartOfDay(time.zone()).toInstant()
        store.notes.create(NoteKind.NOTE, "Список покупок", "молоко, хлеб", emptyList())
        store.habits.putDay("steps", "часы", 5_000.0, from, time.now())

        val groups = store.syncTables.groupBy { it.remoteTable }
        for ((remoteTable, tables) in groups.filter { it.value.size > 1 }) {
            assertEquals(
                tables.size,
                tables.map { it.syncKey }.toSet().size,
                "$remoteTable: у каждой локальной таблицы должен быть свой ключ синхронизации",
            )
            for (table in tables) {
                val own = table.allRows().map { it.payload }
                assertTrue(own.isNotEmpty(), "${table.syncKey}: в тесте должна быть хотя бы одна своя строка")
                val foreign = tables.filter { it !== table }.flatMap { other -> other.allRows().map { other to it.payload } }
                for (payload in own) assertTrue(table.accepts(payload), "${table.syncKey}: не принимает собственную строку")
                for ((other, payload) in foreign) {
                    assertFalse(table.accepts(payload), "${table.syncKey}: приняла строку таблицы ${other.syncKey}")
                }
            }
        }
    }

    @Test fun everySyncKeyIsUniqueAndStable() = runTest {
        val store = device()
        // Ключ синхронизации — это ещё и ключ курсора в базе: две таблицы с одним ключом
        // перетирали бы друг другу прогресс, поэтому одинаковых быть не должно.
        assertEquals(
            store.syncTables.size,
            store.syncTables.map { it.syncKey }.toSet().size,
            "ключи синхронизации должны быть уникальны: ${store.syncTables.map { "${it.remoteTable}->${it.syncKey}" }}",
        )
        assertTrue(store.syncTables.all { it.syncKey.isNotBlank() })
    }
}
