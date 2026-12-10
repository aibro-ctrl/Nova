package ai.nova.core.sync

import kotlinx.serialization.json.JsonObject

/**
 * Строка таблицы в «серверном» формате (имена колонок как в Supabase) + служебные поля.
 * Единый формат позволяет движку синхронизации работать с любой таблицей одинаково.
 */
data class SyncRow(
    val id: String,
    val updatedAt: Long,
    val deleted: Boolean,
    val dirty: Boolean,
    val syncedUpdatedAt: Long?,
    val payload: JsonObject,
)

/** Локальная таблица, участвующая в синхронизации. */
interface SyncableTable {
    /** Имя таблицы в Supabase. */
    val remoteTable: String
    /**
     * Ключ синхронизации: под ним хранится курсор и по нему решается, включать ли таблицу.
     * Обычно совпадает с [remoteTable]. Отличается, только когда две локальные таблицы живут
     * в одной серверной (журнал здоровья едет строками «заметок») — тогда у каждой свой курсор.
     */
    val syncKey: String get() = remoteTable
    /**
     * Наша ли это строка. Нужно, когда в одной серверной таблице лежат строки двух локальных:
     * журнал здоровья едет строками «заметок», и каждая сторона берёт только свои — иначе шаги
     * стали бы заметками, а заметки — записями здоровья.
     */
    fun accepts(payload: JsonObject): Boolean = true
    /** Новая таблица: если на сервере её нет (старая схема Supabase), ошибка не прерывает синхронизацию остальных. */
    val optionalRemote: Boolean get() = false
    /**
     * Сервер не знает этой таблицы (миграцию ещё не применяли). Таблица может перейти на старую схему,
     * чтобы данные продолжали синхронизироваться, а не пропадали молча.
     */
    fun remoteMissing() {}
    suspend fun dirtyRows(): List<SyncRow>
    suspend fun row(id: String): SyncRow?
    /** Все строки, включая удалённые (надгробия): для резервной копии. */
    suspend fun allRows(): List<SyncRow>
    /**
     * Вызывается после успешного скачивания изменений таблицы и до отправки локальных.
     * Нужен таблицам, где одна и та же сущность могла приехать двумя строками (например,
     * дневные показатели здоровья со старой версии) — чтобы свести их до отправки.
     */
    suspend fun afterPull() {}
    /**
     * Записать строку из серверного формата. [dirty] — нужно ли её потом отправить.
     * Если [guard] — запись выполняется, только если локальная версия не изменилась с момента чтения
     * ([expectedLocalUpdatedAt], null — строки не было): правка пользователя во время синхронизации не затирается.
     */
    suspend fun write(payload: JsonObject, dirty: Boolean, syncedUpdatedAt: Long?, expectedLocalUpdatedAt: Long? = null, guard: Boolean = false)
    /** Снять флаг dirty, если запись не менялась после отправки. */
    suspend fun markSynced(id: String, updatedAt: Long)
    /**
     * Слияние при настоящем конфликте (запись изменена и локально, и на сервере с момента последней синхронизации).
     * По умолчанию — last-write-wins по updated_at.
     */
    fun merge(local: JsonObject, remote: JsonObject, localUpdatedAt: Long, remoteUpdatedAt: Long): JsonObject =
        if (localUpdatedAt > remoteUpdatedAt) local else remote
    suspend fun clear()
}
