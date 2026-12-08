package ai.nova.app.health

import ai.nova.core.health.WearLink
import android.content.Context
import com.google.android.gms.tasks.Task
import com.google.android.gms.wearable.MessageClient
import com.google.android.gms.wearable.Node
import com.google.android.gms.wearable.NodeClient
import com.google.android.gms.wearable.Wearable
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/**
 * Связанные часы глазами телефона: кто уже подключён и отвечает ли он.
 *
 * Часы сопрягаются штатно, в приложении Wear OS, — своя «связка» внутри Новы не нужна и только
 * мешала бы. Здесь видно результат: какие часы на связи, живы ли на них датчики и какие цифры
 * оттуда придут. Тот, кто не ответил, честно помечен «не отвечает» — обычно это часы не рядом.
 */
class WatchLink(context: Context) {

    private val context: Context = context.applicationContext
    private val nodeClient: NodeClient get() = Wearable.getNodeClient(this.context)
    private val messageClient: MessageClient get() = Wearable.getMessageClient(this.context)

    /** Часы, которые система считает подключёнными. Пусто — телефон ещё ни с чем не сопряжён. */
    data class Watch(val id: String, val name: String, val nearby: Boolean)

    /** Ответ часов: модель и цифры — им же проверяем, что датчики на часах читаются. */
    data class Check(val watch: Watch, val pong: WearLink.Pong?)

    suspend fun watches(): List<Watch> = runCatching {
        nodeClient.connectedNodes.await().map { it.toWatch() }
    }.getOrDefault(emptyList())

    /** Спросить конкретные часы «ты здесь?». null — не ответили за [WearLink.TIMEOUT_MS]. */
    suspend fun ping(watch: Watch): WearLink.Pong? {
        val waiter = CompletableDeferred<WearLink.Pong>()
        pending = waiter
        val sent = runCatching {
            messageClient.sendMessage(watch.id, WearLink.PING, ByteArray(0)).await()
            true
        }.getOrDefault(false)
        if (!sent) {
            pending = null
            return null
        }
        val answer = withTimeoutOrNull(WearLink.TIMEOUT_MS) { waiter.await() }
        pending = null
        return answer
    }

    /** Все подключённые узлы и их ответы — одним проходом, чтобы список не мигал. */
    suspend fun checkAll(): List<Check> = watches().map { watch -> Check(watch, ping(watch)) }

    private fun Node.toWatch() = Watch(id = id, name = displayName.ifBlank { "Часы" }, nearby = isNearby)

    private suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { cont ->
        addOnSuccessListener { if (cont.isActive) cont.resume(it) }
        addOnFailureListener { if (cont.isActive) cont.cancel(it) }
        addOnCanceledListener { if (cont.isActive) cont.cancel() }
    }

    companion object {
        /** Ответ ждёт один экран настроек: второй запрос заменяет первый. */
        @Volatile
        private var pending: CompletableDeferred<WearLink.Pong>? = null

        fun onPong(pong: WearLink.Pong) {
            pending?.complete(pong)
        }
    }
}
