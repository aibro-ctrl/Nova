package ai.nova.core.assistant

import ai.nova.core.model.RecordType
import kotlinx.serialization.json.JsonObject

/**
 * Журнал изменений: что Нова только что сделала, чтобы это можно было вернуть.
 *
 * Зачем отдельно от [ConversationContext.lastCreated]: контекст живёт в разговоре и обнуляется
 * при смене темы, а вернуть действие человек хочет и через несколько реплик. Здесь хранятся
 * только обратимые изменения и только последние [limit] — этого хватает для «отмени» и
 * не превращается в историю всех действий.
 *
 * Удаление тоже обратимо: перед удалением сохраняется снимок содержимого ([Deleted]),
 * поэтому «верни» воссоздаёт запись, а не разводит руками.
 */
class ActionJournal(private val limit: Int = 20) {

    sealed interface Entry {
        val type: RecordType
        val id: String
        val title: String
    }

    /** Что-то создано: отмена — удалить созданное. */
    data class Created(override val type: RecordType, override val id: String, override val title: String) : Entry

    /** Отметка «сделано/не сделано»: отмена — вернуть прежнее состояние. */
    data class Toggle(override val type: RecordType, override val id: String, override val title: String, val done: Boolean) : Entry

    /** Напоминание отменено (запись осталась, но не срабатывает): отмена — включить его снова. */
    data class Cancelled(override val type: RecordType, override val id: String, override val title: String) : Entry

    /**
     * Запись удалена: отмена — создать её заново из снимка содержимого.
     * У восстановленной записи будет новый id (и новая строка синхронизации), зато ничего не потеряно.
     */
    /** Запись изменена (правка или дополнение): отмена — вернуть прежние текст и заголовок из снимка. */
    data class Edited(override val type: RecordType, override val id: String, override val title: String, val data: JsonObject) : Entry

    data class Deleted(override val type: RecordType, override val id: String, override val title: String, val data: JsonObject) : Entry

    private val entries = ArrayDeque<Entry>()

    @Synchronized
    fun record(entry: Entry) {
        entries.addLast(entry)
        while (entries.size > limit) entries.removeFirst()
    }

    /** Убирает упоминания записи: после удаления отменять её создание уже нечего. */
    @Synchronized
    fun forget(id: String) {
        entries.removeAll { it.id == id }
    }

    /** Последнее изменение, не забирая его из журнала: нужно, чтобы решить, как отменять. */
    @Synchronized
    fun last(): Entry? = entries.lastOrNull()

    @Synchronized
    fun pop(): Entry? = entries.removeLastOrNull()

    @Synchronized
    fun clear() = entries.clear()

    @Synchronized
    fun size(): Int = entries.size
}
