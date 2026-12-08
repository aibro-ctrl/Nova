package ai.nova.wear

import android.content.Context
import ai.nova.core.health.WearRings
import com.google.android.gms.tasks.Task
import com.google.android.gms.wearable.MessageClient
import com.google.android.gms.wearable.NodeClient
import com.google.android.gms.wearable.Wearable
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/**
 * Кольца активности на часах: часы просят телефон, он отвечает сегодняшними цифрами.
 *
 * Свои шаги у часов тоже есть, но за весь день их считает телефон — поэтому кольца спрашиваем
 * у него, а не складываем догадку. Если телефон не ответил, экран честно говорит об этом.
 */
class WatchRings(context: Context) {

    private val ctx: Context = context.applicationContext
    private val messageClient: MessageClient get() = Wearable.getMessageClient(ctx)
    private val nodeClient: NodeClient get() = Wearable.getNodeClient(ctx)

    suspend fun ask(): WearRings.State? {
        val nodes = runCatching { nodeClient.connectedNodes.await() }.getOrNull().orEmpty()
        if (nodes.isEmpty()) return null
        val waiter = CompletableDeferred<WearRings.State>()
        pending = waiter
        val payload = ByteArray(0)
        var sent = 0
        nodes.forEach { node ->
            runCatching {
                messageClient.sendMessage(node.id, WearRings.ASK, payload).await()
                sent++
            }
        }
        if (sent == 0) {
            pending = null
            return null
        }
        val answer = withTimeoutOrNull(WearRings.TIMEOUT_MS) { waiter.await() }
        pending = null
        return answer
    }

    private suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { cont ->
        addOnSuccessListener { if (cont.isActive) cont.resume(it) }
        addOnFailureListener { if (cont.isActive) cont.cancel(it) }
        addOnCanceledListener { if (cont.isActive) cont.cancel() }
    }

    companion object {
        /** Ответ телефона ждёт один экран: второе ожидание заменяет первое. */
        @Volatile
        private var pending: CompletableDeferred<WearRings.State>? = null

        fun onState(state: WearRings.State) {
            pending?.complete(state)
        }
    }
}
