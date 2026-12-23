package ai.nova.core.sync

import ai.nova.core.data.LocalStore
import ai.nova.core.data.parseInstant
import ai.nova.core.remote.RemoteDataSource
import ai.nova.core.remote.RemoteException
import ai.nova.core.util.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.time.Instant

data class SyncReport(
    val pulled: Int = 0,
    val pushed: Int = 0,
    val conflicts: Int = 0,
    val error: String? = null,
    val offline: Boolean = false,
    val finishedAt: Instant? = null,
) {
    val ok: Boolean get() = error == null
}

sealed interface SyncStatus {
    data object Idle : SyncStatus
    data object Running : SyncStatus
    data class Done(val report: SyncReport) : SyncStatus
}

/**
 * Синхронизация общего профиля и несекретных настроек — общая для Android и Windows.
 * Ключи API, доступы и параметры конкретного устройства сюда не попадают.
 */
interface ProfileSync {
    suspend fun local(): JsonObject?
    suspend fun localUpdatedAt(): Instant?
    suspend fun isDirty(): Boolean
    suspend fun applyRemote(profile: JsonObject)
    suspend fun markSynced(updatedAt: Instant)
}

/**
 * Local-first синхронизация с Supabase.
 *
 * Для каждой таблицы:
 *  1. PULL — скачиваем строки, изменённые на сервере после курсора (с перекрытием на случай гонок транзакций).
 *     - локальной записи нет или она не менялась → принимаем серверную;
 *     - локальная изменена, а сервер содержит ту же базовую версию → оставляем локальную (её отправим);
 *     - изменены обе → настоящий конфликт → [SyncableTable.merge] (для заметок — слияние текста без потерь).
 *  2. PUSH — отправляем все локальные изменения (dirty). Сервер дополнительно защищён триггером last-write-wins.
 *  3. Снимаем флаг dirty, только если запись не менялась во время отправки.
 */
class SyncEngine(
    private val local: LocalStore,
    private val remote: RemoteDataSource,
    private val profile: ProfileSync? = null,
    private val userId: () -> String?,
    private val clock: () -> Instant = Instant::now,
    /** Какие таблицы синхронизировать (например, история чата — только по согласию). По умолчанию все. */
    private val tableEnabled: (syncKey: String) -> Boolean = { true },
    private val pageSize: Int = PAGE,
) {
    private val mutex = Mutex()
    private val _status = MutableStateFlow<SyncStatus>(SyncStatus.Idle)
    val status: StateFlow<SyncStatus> = _status.asStateFlow()

    /**
     * Явный вход в аккаунт: профиль и общие настройки должны восстановиться даже если на этом
     * устройстве остались локальные значения с прошлой сессии. Обычная синхронизация в таком
     * случае считала бы локальные данные более новыми и никогда не забирала облачные.
     */
    suspend fun restoreProfile(): Boolean = mutex.withLock {
        val p = profile ?: return@withLock false
        if (userId() == null) return@withLock false
        val remoteProfile = remote.fetchSingle(PROFILE_TABLE) ?: return@withLock false
        p.applyRemote(remoteProfile)
        Logger.i(TAG, "Профиль восстановлен из аккаунта")
        true
    }

    suspend fun sync(): SyncReport = mutex.withLock {
        _status.value = SyncStatus.Running
        // На этом устройстве могли выйти из одного аккаунта и войти в другой. Записи и курсоры
        // прошлого аккаунта к новому не относятся: отправка упиралась бы в чужую строку, и RLS
        // отвечал бы 403 («new row violates row-level security policy»). Стираем их до обмена.
        // Данные, созданные до первого входа (аккаунта ещё не было), остаются и уедут в новый.
        val account = userId()
        if (account != null) {
            val known = local.cursor(ACCOUNT_KEY)
            // Старые сборки не писали метку аккаунта, но уже имели курсоры синхронизации: значит,
            // локальные записи пришли из другого аккаунта. Без очистки они упирались в RLS при отправке.
            val legacyAccountData = known == null && local.syncTables.any { local.cursor(it.syncKey) != null }
            if ((known != null && known != account) || legacyAccountData) {
                Logger.w(TAG, "Вход в другой аккаунт: локальные данные прежнего аккаунта удалены")
                local.wipe()
            }
            if (known != account || legacyAccountData) local.setCursor(ACCOUNT_KEY, account)
        }
        // Строки здоровья, осевшие в заметках от старых сборок, убираем до обмена: иначе они
        // путешествуют между устройствами и остаются в списке заметок навсегда.
        try {
            local.purgeForeignRows()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Logger.w(TAG, "Не удалось почистить заметки", e)
        }
        // Строки здоровья со старым id вида «day-steps-…» сервер не принимал (uuid-колонка):
        // переименовываем их до отправки, чтобы они доехали до облака, а не копились ошибками.
        try {
            local.repairHealthIds()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Logger.w(TAG, "Не удалось исправить id записей здоровья", e)
        }
        var pulled = 0
        var pushed = 0
        var conflicts = 0

        // Профиль синхронизируем до таблиц: сбой одной из них не должен оставлять имя, город
        // и настройки без обмена. Ошибку профиля запомним и покажем в итоге, но таблицы не бросим.
        var profileFailure: Exception? = null
        try {
            syncProfile()
        } catch (e: CancellationException) {
            throw e
        } catch (e: RemoteException.Offline) {
            throw e
        } catch (e: Exception) {
            Logger.w(TAG, "Профиль не синхронизирован", e)
            profileFailure = e
        }

        val report = try {
            for (table in local.syncTables.filter { tableEnabled(it.syncKey) }) {
                try {
                    val p = pull(table)
                    pulled += p.first
                    conflicts += p.second
                    table.afterPull()
                    pushed += push(table)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: RemoteException.Offline) {
                    throw e
                } catch (e: Exception) {
                    if (!table.optionalRemote) throw e
                    Logger.w(TAG, "Таблица ${table.remoteTable} пока не синхронизируется (нет на сервере?)", e)
                    table.remoteMissing()
                }
            }
            profileFailure?.let { throw it }
            SyncReport(pulled, pushed, conflicts, finishedAt = clock())
        } catch (e: CancellationException) {
            throw e
        } catch (e: RemoteException.Offline) {
            SyncReport(pulled, pushed, conflicts, error = e.message, offline = true, finishedAt = clock())
        } catch (e: Exception) {
            Logger.w(TAG, "Синхронизация прервана", e)
            SyncReport(pulled, pushed, conflicts, error = e.message ?: e::class.simpleName, finishedAt = clock())
        }
        _status.value = SyncStatus.Done(report)
        report
    }

    private suspend fun pull(table: SyncableTable): Pair<Int, Int> {
        var count = 0
        var conflicts = 0
        val cursorRaw = local.cursor(table.syncKey)
        val cursor = cursorRaw?.let { parseInstant(it) }
        var since = cursor?.minusSeconds(OVERLAP_SECONDS)
        var afterId: String? = null
        var maxSeen = cursor
        while (true) {
            val rows = remote.fetchChanges(table.remoteTable, since, afterId, pageSize)
            for (row in rows) {
                val serverTime = (row["server_updated_at"] as? JsonPrimitive)?.contentOrNull?.let { parseInstant(it) }
                if (serverTime != null && (maxSeen == null || serverTime.isAfter(maxSeen))) maxSeen = serverTime
                // В общей серверной таблице лежат строки двух локальных: чужую только пролистываем.
                val payload = JsonObject(row.filterKeys { it !in SERVER_ONLY_COLUMNS })
                if (!table.accepts(payload)) continue
                if (applyRemote(table, payload)) conflicts++
                count++
            }
            if (rows.size < pageSize) break
            val last = rows.last()
            since = last["server_updated_at"]?.let { (it as? JsonPrimitive)?.contentOrNull }?.let { parseInstant(it) } ?: break
            // Следующая страница — за этой строкой: строки с такой же меткой, не поместившиеся на страницу, не теряются.
            afterId = (last["id"] as? JsonPrimitive)?.contentOrNull ?: break
        }
        if (maxSeen != null && maxSeen != cursor) local.setCursor(table.syncKey, maxSeen.toString())
        return count to conflicts
    }

    /** @return true, если был настоящий конфликт. */
    private suspend fun applyRemote(table: SyncableTable, payload: JsonObject): Boolean {
        val id = (payload["id"] as? JsonPrimitive)?.contentOrNull ?: return false
        val remoteUpdated = (payload["updated_at"] as? JsonPrimitive)?.contentOrNull?.let { parseInstant(it) }?.toEpochMilli() ?: return false
        val localRow = table.row(id)
        val expected = localRow?.updatedAt
        when {
            localRow == null -> table.write(payload, dirty = false, syncedUpdatedAt = remoteUpdated, expectedLocalUpdatedAt = null, guard = true)
            !localRow.dirty -> if (remoteUpdated >= localRow.updatedAt) table.write(payload, dirty = false, syncedUpdatedAt = remoteUpdated, expectedLocalUpdatedAt = expected, guard = true)
            localRow.syncedUpdatedAt == remoteUpdated -> Unit // сервер не менялся с нашей базовой версии — отправим локальную
            remoteUpdated == localRow.updatedAt -> table.write(payload, dirty = false, syncedUpdatedAt = remoteUpdated, expectedLocalUpdatedAt = expected, guard = true) // наша же версия
            else -> {
                val merged = table.merge(localRow.payload, payload, localRow.updatedAt, remoteUpdated)
                val newUpdated = maxOf(localRow.updatedAt, remoteUpdated) + 1
                val stamped = JsonObject(merged + ("updated_at" to JsonPrimitive(Instant.ofEpochMilli(newUpdated).toString())))
                table.write(stamped, dirty = true, syncedUpdatedAt = remoteUpdated, expectedLocalUpdatedAt = expected, guard = true)
                Logger.i(TAG, "Конфликт в ${table.remoteTable} разрешён слиянием")
                return true
            }
        }
        return false
    }

    private suspend fun push(table: SyncableTable): Int {
        val dirty = table.dirtyRows()
        if (dirty.isEmpty()) return 0
        try {
            remote.upsert(table.remoteTable, dirty.map { it.payload })
        } catch (e: RemoteException.Http) {
            if (!e.isRls()) throw e
            // Одна строка из прежнего аккаунта блокировала всю таблицу. Отправляем по одной:
            // чужие строки скрываем локально, остальные доезжают до сервера.
            Logger.w(TAG, "${table.remoteTable}: RLS отклонил пакет — отправляю строки по одной")
            return pushSkippingForeign(table, dirty)
        }
        dirty.forEach { table.markSynced(it.id, it.updatedAt) }
        return dirty.size
    }

    private suspend fun pushSkippingForeign(table: SyncableTable, rows: List<SyncRow>): Int {
        var pushed = 0
        for (row in rows) {
            try {
                remote.upsert(table.remoteTable, listOf(row.payload))
                table.markSynced(row.id, row.updatedAt)
                pushed++
            } catch (e: RemoteException.Http) {
                if (!e.isRls()) throw e
                Logger.w(TAG, "Строка ${row.id} в ${table.remoteTable} принадлежит другому аккаунту — скрываю локально")
                val hidden = JsonObject(row.payload + ("deleted" to JsonPrimitive(true)))
                table.write(hidden, dirty = false, syncedUpdatedAt = row.updatedAt, expectedLocalUpdatedAt = null, guard = false)
            }
        }
        return pushed
    }

    private fun RemoteException.Http.isRls(): Boolean {
        val text = message.orEmpty()
        return text.contains("row-level security", ignoreCase = true) || text.contains("row level security", ignoreCase = true)
    }

    private suspend fun syncProfile() {
        val p = profile ?: return
        val uid = userId() ?: return
        val remoteProfile = remote.fetchSingle(PROFILE_TABLE)
        val remoteUpdated = remoteProfile?.get("updated_at")?.let { (it as? JsonPrimitive)?.contentOrNull }?.let { parseInstant(it) }
        val localUpdated = p.localUpdatedAt()
        if (remoteProfile != null && remoteUpdated != null && (localUpdated == null || (remoteUpdated.isAfter(localUpdated) && !p.isDirty()))) {
            p.applyRemote(remoteProfile)
            return
        }
        if (p.isDirty()) {
            val body = p.local() ?: return
            // local() мог обновить метку профиля: настройки меняются без отдельного touchProfile.
            val pushedAt = p.localUpdatedAt() ?: localUpdated
            val payload = JsonObject(body + ("id" to JsonPrimitive(uid)))
            // Снимаем dirty, только если уехали все поля: иначе после применения миграции профиль дошлётся сам.
            if (pushProfile(payload) && pushedAt != null) p.markSynced(pushedAt)
        }
    }

    /**
     * Отправка профиля с откатом на уже существующие колонки.
     *
     * Если миграция с новыми полями ещё не применена, PostgREST отвергает всю строку целиком (PGRST204),
     * и профиль (включая имя ассистента и настройки AI) молча перестаёт синхронизироваться. Поэтому колонку,
     * которой нет на сервере, выбрасываем из запроса и повторяем — остальное уезжает.
     *
     * @return true, если на сервер ушёл весь профиль целиком.
     */
    private suspend fun pushProfile(payload: JsonObject): Boolean {
        var current = payload
        var complete = true
        repeat(PROFILE_PUSH_ATTEMPTS) {
            try {
                remote.upsert(PROFILE_TABLE, listOf(current))
                return complete
            } catch (e: CancellationException) {
                throw e
            } catch (e: RemoteException.Offline) {
                throw e
            } catch (e: Exception) {
                val missing = missingColumn(e) ?: throw e
                if (current[missing] == null) throw e
                // Колонку шифротекста нельзя просто выбросить: остальные поля к этому моменту
                // уже очищены, и без enc на сервер ушёл бы пустой профиль.
                if (missing == "enc") throw e
                Logger.w(TAG, "Колонки $missing нет в $PROFILE_TABLE — пропускаю её до применения миграции")
                complete = false
                current = JsonObject(current.filterKeys { it != missing })
            }
        }
        Logger.w(TAG, "Профиль отправлен без новых полей: сервер не принял их за $PROFILE_PUSH_ATTEMPTS попыток")
        return false
    }

    /** Имя колонки из ответа PostgREST/Postgres о том, что такой колонки нет. */
    private fun missingColumn(e: Exception): String? {
        val text = e.message ?: return null
        return MISSING_COLUMN_PGRST.find(text)?.groupValues?.getOrNull(1)
            ?: MISSING_COLUMN_SQL.find(text)?.groupValues?.getOrNull(1)
    }

    companion object {
        private const val TAG = "Sync"
        const val PAGE = 500
        const val PROFILE_TABLE = "profiles"
        /** Ключ в sync_state: под каким аккаунтом последний раз обменивались с сервером. */
        const val ACCOUNT_KEY = "__account"
        /** Перекрытие окна скачивания: транзакции могут фиксироваться не в порядке своих меток времени. */
        const val OVERLAP_SECONDS = 120L
        /** С запасом на все необязательные поля: старый сервер может не знать ни одного из них. */
        private const val PROFILE_PUSH_ATTEMPTS = 12
        /** `{"code":"PGRST204","message":"Could not find the 'age_years' column of 'profiles' in the schema cache"}` */
        private val MISSING_COLUMN_PGRST = Regex("""Could not find the ['"`](\w+)['"`] column""")
        /** Ответ самого Postgres: `column "age_years" of relation "profiles" does not exist`. */
        private val MISSING_COLUMN_SQL = Regex("""column "?(\w+)"? of relation "?\w+"? does not exist""")
        private val SERVER_ONLY_COLUMNS = setOf("user_id", "server_updated_at")
    }
}
