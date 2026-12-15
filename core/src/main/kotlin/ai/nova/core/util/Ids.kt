package ai.nova.core.util

import java.util.UUID

object Ids {
    fun newId(): String = UUID.randomUUID().toString()
    fun isValid(value: String?): Boolean = value != null && runCatching { UUID.fromString(value) }.isSuccess

    /**
     * Постоянный id из строки-семени: одинаковый на всех устройствах и после выхода из аккаунта.
     * Формат — обычный uuid: серверные таблицы хранят id как uuid и другие значения не принимают.
     */
    fun stableId(seed: String): String = UUID.nameUUIDFromBytes(seed.toByteArray(Charsets.UTF_8)).toString()
}
