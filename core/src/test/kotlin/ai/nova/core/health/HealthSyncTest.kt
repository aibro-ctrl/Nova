package ai.nova.core.health

import ai.nova.core.data.LocalStore
import ai.nova.core.db.NovaDatabase
import ai.nova.core.model.NoteKind
import ai.nova.core.sync.FakeSupabase
import ai.nova.core.sync.HealthNotes
import ai.nova.core.sync.SyncEngine
import ai.nova.core.util.Ids
import ai.nova.core.util.FixedTimeSource
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import ai.nova.core.db.Habit_log as HabitRow
import ai.nova.core.db.Note as NoteRow

/**
 * Здоровье в синхронизации: телефон собрал шаги и сон — компьютер их получил и хранит.
 * Отдельно проверяем передачу по домашней сети: формат сообщения должен читаться на другой стороне.
 */
class HealthSyncTest {
    private val time = FixedTimeSource(Instant.parse("2026-12-05T09:00:00Z"), ZoneId.of("Europe/Moscow"))

    private fun device(): LocalStore =
        LocalStore(JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { NovaDatabase.Schema.create(it) }, time, Dispatchers.Unconfined)

    @Test fun stepsFromPhoneArriveOnComputer() = runTest {
        val server = FakeSupabase()
        val phone = device()
        val pc = device()
        val day = time.today()
        val from = day.atStartOfDay(time.zone()).toInstant()
        phone.habits.putDay(Vitals.STEPS, "счётчик телефона", 8_400.0, from, time.now())
        phone.habits.putDay(Vitals.SLEEP, "Health Connect", 7.5, from, time.now())

        SyncEngine(phone, server.remoteFor("user-a"), userId = { "user-a" }).sync()
        SyncEngine(pc, server.remoteFor("user-a"), userId = { "user-a" }).sync()

        val steps = pc.habits.since(from, Vitals.STEPS)
        assertEquals(1, steps.size, "шаги доехали до компьютера")
        assertEquals(8_400.0, steps.single().amount)
        assertEquals(7.5, pc.habits.since(from, Vitals.SLEEP).single().amount)
    }

    @Test fun deletingStepsLeavesNoDataOnComputer() = runTest {
        val server = FakeSupabase()
        val phone = device()
        val pc = device()
        val from = time.today().atStartOfDay(time.zone()).toInstant()
        val entry = phone.habits.putDay(Vitals.STEPS, "часы", 1_000.0, from, time.now())!!

        SyncEngine(phone, server.remoteFor("user-a"), userId = { "user-a" }).sync()
        SyncEngine(pc, server.remoteFor("user-a"), userId = { "user-a" }).sync()
        assertEquals(1_000.0, pc.habits.since(from, Vitals.STEPS).single().amount)

        phone.habits.delete(entry.id)
        SyncEngine(phone, server.remoteFor("user-a"), userId = { "user-a" }).sync()
        SyncEngine(pc, server.remoteFor("user-a"), userId = { "user-a" }).sync()
        assertTrue(pc.habits.since(from, Vitals.STEPS).isEmpty(), "удаление шагов доехало удалением, а не нулём")
    }

    @Test fun healthRowsDoNotBecomeNotes() = runTest {
        // Здоровье едет строками таблицы «заметки», но заметкой не становится: иначе шаги и вода
        // появились бы в списке записей на компьютере.
        val server = FakeSupabase()
        val phone = device()
        val pc = device()
        val from = time.today().atStartOfDay(time.zone()).toInstant()
        phone.habits.putDay(Vitals.STEPS, "счётчик телефона", 6_100.0, from, time.now())

        SyncEngine(phone, server.remoteFor("user-a"), userId = { "user-a" }).sync()
        SyncEngine(pc, server.remoteFor("user-a"), userId = { "user-a" }).sync()

        assertTrue(pc.notes.all(null).isEmpty(), "здоровье не превратилось в заметки")
        assertEquals(6_100.0, pc.habits.since(from, Vitals.STEPS).single().amount)
    }

    @Test fun notesDoNotBecomeHealth() = runTest {
        // Обратная сторона: обычная заметка не должна попасть в журнал здоровья.
        val server = FakeSupabase()
        val phone = device()
        val pc = device()
        phone.notes.create(NoteKind.NOTE, "Список покупок", "молоко, хлеб", emptyList())

        SyncEngine(phone, server.remoteFor("user-a"), userId = { "user-a" }).sync()
        SyncEngine(pc, server.remoteFor("user-a"), userId = { "user-a" }).sync()

        assertEquals(1, pc.notes.all(null).size, "заметка доехала заметкой")
        assertTrue(pc.habits.since(Instant.EPOCH).isEmpty(), "заметка не стала записью здоровья")
    }

    @Test fun bothTravelTogetherInOneSyncRun() = runTest {
        // Заметки и здоровье едут в одной таблице и в одном проходе синхронизации: ни одно не теряется.
        val server = FakeSupabase()
        val phone = device()
        val pc = device()
        val from = time.today().atStartOfDay(time.zone()).toInstant()
        phone.notes.create(NoteKind.NOTE, "Идея", "попробовать дыхание 4-7-8", emptyList())
        phone.habits.putDay("water", "бутылка", 0.5, from, time.now())

        SyncEngine(phone, server.remoteFor("user-a"), userId = { "user-a" }).sync()
        SyncEngine(pc, server.remoteFor("user-a"), userId = { "user-a" }).sync()

        assertEquals(1, pc.notes.all(null).size)
        assertEquals(0.5, pc.habits.since(from, "water").single().amount)
    }

    /** Строки здоровья, осевшие в заметках старой сборкой, приходят как заметки «Здоровье» — их надо убрать. */
    @Test fun staleHealthRowsLeaveTheNotesList() = runTest {
        val store = device()
        val now = time.now().toEpochMilli()
        val content = HealthNotes.text(Vitals.STEPS, "счётчик телефона", 5_143.0, Instant.parse("2026-12-07T10:49:57Z"))
        store.db.noteQueries.upsert(NoteRow(Ids.newId(), "note", HealthNotes.TITLE, content, "[]", 0, now, now, 0, 0, now))
        store.notes.create(NoteKind.NOTE, "Список покупок", "молоко", emptyList())

        assertEquals(1, store.purgeForeignRows(), "мусорная строка найдена")
        assertEquals(listOf("Список покупок"), store.notes.all(null).map { it.title })
        assertEquals(0, store.purgeForeignRows(), "повторная чистка ничего не находит")
    }

    @Test fun healthTextIsReadableAndMarked() {
        val entry = HealthNotes.Entry(Vitals.STEPS, "часы|телефон", 7_200.0, Instant.parse("2026-12-05T07:30:00Z"))
        val text = HealthNotes.text(entry)
        assertTrue(text.startsWith(HealthNotes.PREFIX), "строка помечена как здоровье")
        assertEquals(entry, HealthNotes.parse(text), "подпись с разделителем не ломает разбор")
        assertTrue(HealthNotes.parse("обычная заметка") == null, "чужая строка не разбирается")
        assertTrue(HealthNotes.parse(null) == null, "пустая строка не разбирается")
        assertTrue(HealthNotes.parse(HealthNotes.PREFIX + "steps|много|2026-12-05T07:30:00Z|нет") == null, "испорченное число отбрасывается")
    }

    @Test fun transferFormatSurvivesRoundTrip() {
        val entries = listOf(
            HabitEntry("h1", Vitals.STEPS, "часы", 7_200.0, Instant.parse("2026-12-05T07:30:00Z")),
            HabitEntry("h2", Vitals.PULSE, "Health Connect", 64.0, Instant.parse("2026-12-05T08:00:00Z")),
        )
        val decoded = HealthTransfer.decode(HealthTransfer.encode(entries))
        assertEquals(entries, decoded)
    }

    @Test fun brokenTransferPayloadIsIgnored() {
        assertTrue(HealthTransfer.decode("не json").isEmpty())
        assertTrue(HealthTransfer.decode("""{"entries":[{"kind":"steps"}]}""").isEmpty())
    }

    @Test fun sameDayReplaceKeepsOneEntry() = runTest {
        // Часы и телефон считают шаги по-разному: за день должна остаться одна цифра, а не сумма.
        val phone = device()
        val day: LocalDate = time.today()
        val from = day.atStartOfDay(time.zone()).toInstant()
        phone.habits.putDay(Vitals.STEPS, "счётчик телефона", 3_000.0, from, time.now())
        phone.habits.putDay(Vitals.STEPS, "часы", 4_100.0, from, time.now())
        val steps = phone.habits.since(from, Vitals.STEPS)
        assertEquals(1, steps.size)
        assertEquals(4_100.0, steps.single().amount)
    }

    /** Облачная запись шагов за день не должна прибавляться к новой локальной после выхода и входа в аккаунт. */
    @Test fun oldCloudStepsDoNotDoubleAfterLoggingBackIn() = runTest {
        val server = FakeSupabase()
        val oldPhone = device()
        val day = time.today()
        val from = day.atStartOfDay(time.zone()).toInstant()
        // Старая сборка синхронизировала дневную запись со случайным id — как это и было до исправления.
        oldPhone.db.habitLogQueries.upsert(
            HabitRow(Ids.newId(), Vitals.STEPS, "счётчик телефона", 3_000.0, from.toEpochMilli(), time.now().toEpochMilli(), 0, 1, null),
        )
        SyncEngine(oldPhone, server.remoteFor("user-a"), userId = { "user-a" }).sync()

        // Человек вышел из аккаунта, походил без него и снова вошёл: локальная цифра новее облачной.
        time.advanceMillis(60_000)
        val phone = device()
        phone.habits.putDay(Vitals.STEPS, "счётчик телефона", 5_000.0, from, time.now())
        SyncEngine(phone, server.remoteFor("user-a"), userId = { "user-a" }).sync()

        val active = phone.habits.since(from, Vitals.STEPS)
        assertEquals(1, active.size, "за день осталась одна запись шагов")
        assertEquals(5_000.0, active.single().amount)
        assertEquals(5_000, HealthDays.byDate(active, time.zone()).getValue(day).steps, "шаги не складываются")

        // Надгробие старой строки уехало на сервер: повторная синхронизация не возвращает дубль.
        SyncEngine(phone, server.remoteFor("user-a"), userId = { "user-a" }).sync()
        assertEquals(1, phone.habits.since(from, Vitals.STEPS).size)
    }

    @Test fun dailyHealthIdsAreValidUuids() = runTest {
        val store = device()
        val from = time.today().atStartOfDay(time.zone()).toInstant()
        val entry = store.habits.putDay(Vitals.STEPS, "счётчик телефона", 4_200.0, from, time.now())!!
        assertTrue(Ids.isValid(entry.id), "дневной показатель должен иметь id в формате uuid: ${entry.id}")
    }

    @Test fun legacyDayIdsAreRepairedAndSynced() = runTest {
        val server = FakeSupabase()
        val phone = device()
        val pc = device()
        val day = time.today()
        val from = day.atStartOfDay(time.zone()).toInstant()
        // Так выглядел id дневных шагов в ранней сборке: сервер отвечал на него ошибкой синтаксиса uuid.
        phone.db.habitLogQueries.upsert(
            HabitRow("day-steps-34acf820b90d6c3bcb79ee89", Vitals.STEPS, "счётчик телефона", 3_210.0, from.toEpochMilli(), time.now().toEpochMilli(), 0, 1, null),
        )

        val report = SyncEngine(phone, server.remoteFor("user-a"), userId = { "user-a" }).sync()
        assertTrue(report.ok, "синхронизация прошла: ${report.error}")
        val local = phone.habits.since(from, Vitals.STEPS).single()
        assertTrue(Ids.isValid(local.id), "старый id заменён на uuid: ${local.id}")

        SyncEngine(pc, server.remoteFor("user-a"), userId = { "user-a" }).sync()
        val arrived = pc.habits.since(from, Vitals.STEPS).single()
        assertEquals(local.id, arrived.id, "на компьютере тот же постоянный id")
        assertEquals(3_210.0, arrived.amount)
    }

    @Test fun legacyDuplicateIsMergedWithNewDailyRow() = runTest {
        val store = device()
        val day = time.today()
        val from = day.atStartOfDay(time.zone()).toInstant()
        val current = store.habits.putDay(Vitals.STEPS, "счётчик телефона", 5_000.0, from, time.now())!!
        // Старая строка за тот же день оказалась новее — после починки она должна занять правильный id.
        store.db.habitLogQueries.upsert(
            HabitRow("day-steps-f927553427f1364065c82", Vitals.STEPS, "часы", 6_100.0, from.toEpochMilli(), time.now().toEpochMilli() + 1_000, 0, 1, null),
        )
        assertEquals(1, store.repairHealthIds())
        val entries = store.habits.since(from, Vitals.STEPS)
        assertEquals(1, entries.size, "дубль за день схлопнут в одну запись")
        assertEquals(current.id, entries.single().id)
        assertEquals(6_100.0, entries.single().amount)
    }

    @Test fun legacyDeletedDayIdIsDropped() = runTest {
        val store = device()
        val from = time.today().atStartOfDay(time.zone()).toInstant()
        store.db.habitLogQueries.upsert(
            HabitRow("day-steps-deadbeef", Vitals.STEPS, "часы", 1_000.0, from.toEpochMilli(), time.now().toEpochMilli(), 1, 1, null),
        )
        assertEquals(1, store.repairHealthIds())
        assertTrue(store.db.habitLogQueries.selectEvery().executeAsList().isEmpty(), "надгробие со старым id удалено")
    }

    /** Тихая отправка по сети: компьютер не должен получать одну и ту же сводку каждый раз. */
    @Test fun fingerprintChangesOnlyWhenDataChanges() {
        val day = time.today().atStartOfDay(time.zone()).toInstant()
        val steps = HealthTransferEntry(Vitals.STEPS, 5_000.0, day)
        val first = HealthTransfer.fingerprint(listOf(steps))
        assertEquals(first, HealthTransfer.fingerprint(listOf(steps)), "та же сводка — тот же отпечаток")
        assertTrue(first != HealthTransfer.fingerprint(listOf(steps.copy(amount = 5_100.0))), "новая цифра шагов меняет отпечаток")
        assertTrue(HealthTransfer.fingerprint(emptyList()) != first, "пустая сводка отличается от непустой")
        val sleep = HealthTransferEntry(Vitals.SLEEP, 7.5, day)
        assertEquals(
            HealthTransfer.fingerprint(listOf(steps, sleep)),
            HealthTransfer.fingerprint(listOf(sleep, steps)),
            "порядок записей на отпечаток не влияет",
        )
    }

    private fun HealthTransferEntry(kind: String, amount: Double, at: Instant) =
        HabitEntry(id = "e-$kind", kind = kind, name = "часы", amount = amount, at = at)
}
