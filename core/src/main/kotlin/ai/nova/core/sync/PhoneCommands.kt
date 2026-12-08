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
 * Команды телефону с компьютера — «найди телефон».
 *
 * Прямого канала между устройствами нет, а аккаунт уже есть: компьютер кладёт строку в
 * `phone_commands`, телефон забирает её при следующей синхронизации и звонит. Команда одноразовая:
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
    suspend fun ring(from: String): Boolean = runCatching {
        val now = clock()
        remote().upsert(
            TABLE,
            listOf(
                jsonOf(
                    "id" to Ids.newId(),
                    "kind" to KIND_RING,
                    "note" to from.take(120),
                    "created_at" to now,
                    "updated_at" to now,
                    "deleted" to false,
                ),
            ),
        )
        true
    }.getOrDefault(false)

    /** Невыполненные команды — телефон забирает их после обмена данными. */
    suspend fun pending(): List<Command> = runCatching {
        remote().fetchChanges(TABLE, null, null, LIMIT).mapNotNull { row -> row.toCommand() }
    }.getOrDefault(emptyList())

    /** Команда выполнена: второй раз телефон по ней звонить не должен. */
    suspend fun consume(id: String): Boolean = runCatching {
        val now = clock()
        remote().upsert(TABLE, listOf(jsonOf("id" to id, "consumed_at" to now, "updated_at" to now)))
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
    }

    companion object {
        const val TABLE = "phone_commands"
        const val KIND_RING = "ring"
        private const val LIMIT = 20
    }
}
