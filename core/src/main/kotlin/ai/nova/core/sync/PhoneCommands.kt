package ai.nova.core.sync

import ai.nova.core.data.bool
import ai.nova.core.data.instant
import ai.nova.core.data.jsonOf
import ai.nova.core.data.str
import ai.nova.core.remote.RemoteDataSource
import ai.nova.core.util.Ids
import kotlinx.serialization.json.JsonObject
import java.time.Instant

/**
 * Команды телефону с компьютера — «найди телефон» и «найди часы».
 *
 * Компьютер кладёт строку в `phone_commands`. Телефон забирает её сразу по Realtime
 * (подписка на INSERT), а если он был офлайн — при следующей синхронизации. Команда одноразовая:
 * отметив `consumed_at`, телефон больше её не выполнит.
 *
 * Строки не шифруются: в них нет содержимого записей, а телефон должен прочитать команду
 * до ввода пароля — иначе «найди телефон» не сработает в самый нужный момент.
 */
class PhoneCommands(
    /** Клиент создаётся на каждый вызов: адрес базы может меняться в настройках. */
    private val remote: () -> RemoteDataSource,
    private val clock: () -> Instant = Instant::now,
) {
    /** Попросить телефон позвонить. Возвращает false, если команду отправить не удалось. */
    suspend fun ring(from: String): Boolean = send(KIND_RING, from)

    /** Попросить телефон найти часы: он передаст сигнал на часы по Wearable-каналу. */
    suspend fun ringWatch(from: String): Boolean = send(KIND_FIND_WATCH, from)

    private suspend fun send(kind: String, from: String): Boolean = runCatching {
        val now = clock()
        remote().upsert(
            TABLE,
            listOf(
                jsonOf(
                    "id" to Ids.newId(),
                    "kind" to kind,
                    "note" to from.take(120),
                    "created_at" to now,
                    "updated_at" to now,
                    "deleted" to false,
                ),
            ),
        )
        true
    }.getOrDefault(false)

    /**
     * Невыполненные команды — телефон забирает их после обмена данными или по сигналу Realtime.
     * Выгружаем страницами: выполненные строки живут на сервере ещё сутки, и без страниц новые
     * команды со временем терялись бы за первыми [LIMIT] старыми. Вчерашние команды не выполняем:
     * сервер чистит такие строки, но подстрахуемся и на клиенте.
     */
    suspend fun pending(): List<Command> {
        val found = ArrayList<Command>()
        var since: Instant? = null
        var afterId: String? = null
        val oldest = clock().minusSeconds(STALE_SECONDS)
        repeat(MAX_PAGES) {
            val rows = runCatching { remote().fetchChanges(TABLE, since, afterId, LIMIT) }.getOrNull() ?: return found
            if (rows.isEmpty()) return found
            rows.mapNotNullTo(found) { row ->
                row.toCommand()?.takeIf { it.createdAt == null || !it.createdAt.isBefore(oldest) }
            }
            if (rows.size < LIMIT) return found
            val last = rows.last()
            val lastAt = last.instant("server_updated_at") ?: return found
            val lastId = last.str("id") ?: return found
            since = lastAt
            afterId = lastId
        }
        return found.sortedBy { it.createdAt ?: Instant.EPOCH }
    }

    /**
     * Команда выполнена: второй раз телефон по ней звонить не должен.
     *
     * Отправляем строку целиком, как при создании: PostgREST с `merge-duplicates` сначала пробует
     * вставить строку, и без обязательного `kind` обновление падает, а команда остаётся невыполненной.
     * `updated_at` не меньше времени создания: если часы телефона отстают от компьютера, триггер
     * last-write-wins молча проигнорировал бы отметку, и телефон звонил бы снова.
     */
    suspend fun consume(command: Command): Boolean = runCatching {
        val now = clock()
        val createdAt = command.createdAt ?: now
        val updatedAt = maxOf(now, createdAt.plusSeconds(1))
        remote().upsert(
            TABLE,
            listOf(
                jsonOf(
                    "id" to command.id,
                    "kind" to command.kind,
                    "note" to command.note,
                    "created_at" to createdAt,
                    "updated_at" to updatedAt,
                    "deleted" to false,
                    "consumed_at" to now,
                ),
            ),
        )
        true
    }.getOrDefault(false)

    private fun JsonObject.toCommand(): Command? {
        val id = str("id") ?: return null
        if (bool("deleted") == true) return null
        if (str("consumed_at") != null) return null
        val kind = str("kind") ?: return null
        return Command(id, kind, str("note").orEmpty(), instant("created_at"))
    }

    data class Command(val id: String, val kind: String, val note: String, val createdAt: Instant?) {
        val isRing: Boolean get() = kind == KIND_RING
        val isFindWatch: Boolean get() = kind == KIND_FIND_WATCH
    }

    companion object {
        const val TABLE = "phone_commands"
        const val KIND_RING = "ring"
        private const val LIMIT = 200
        private const val MAX_PAGES = 25
        const val KIND_FIND_WATCH = "find_watch"
        private const val STALE_SECONDS = 24 * 3600L
    }
}
