package ai.nova.core.data

import ai.nova.core.db.NovaDatabase
import ai.nova.core.sync.SyncableTable
import ai.nova.core.util.UpdateStamp
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/** Общая инфраструктура SQL-репозиториев: диспетчер ввода-вывода, метки времени, уведомления. */
abstract class SqlTableBase(
    protected val db: NovaDatabase,
    protected val stamp: UpdateStamp,
    private val bus: LocalChangeBus,
    protected val dispatcher: CoroutineDispatcher,
) : SyncableTable {
    protected suspend fun <T> io(block: () -> T): T = withContext(dispatcher) { block() }
    // Слушателям важно, что изменилось: у журнала здоровья свой ключ, хотя таблица на сервере общая.
    protected fun changed() = bus.notifyChanged(syncKey)
    protected fun nowMs(): Long = stamp.next().toEpochMilli()
}

internal fun Boolean.toLong(): Long = if (this) 1L else 0L
