package ai.nova.app.health

import android.content.Context
import ai.nova.core.health.WearFind
import ai.nova.core.util.Logger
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
 * «Где часы», «найди часы»: просим часы подать голос.
 *
 * Часы звонят только если на них стоит приложение Нова — поэтому ждём от них ответ
 * и честно говорим, когда приложение на часах не установлено или часы не на связи.
 */
class WatchFinder(private val context: Context) {

    private val nodeClient: NodeClient get() = Wearable.getNodeClient(context)
    private val messageClient: MessageClient get() = Wearable.getMessageClient(context)

    suspend fun find(): Result {
        val nodes = runCatching { nodeClient.connectedNodes.await() }.getOrNull()
            ?: return Result("Не вижу часы: проверьте, что Bluetooth включён и часы подключены к телефону.", ok = false)
        if (nodes.isEmpty()) {
            return Result(
                "Часы не подключены. Включите Bluetooth и часы — и повторите, тогда я позвоню на них.",
                ok = false,
            )
        }
        ack = CompletableDeferred()
        val payload = WearFind.encode(WearFind.Signal())
        var sent = 0
        nodes.forEach { node ->
            runCatching {
                messageClient.sendMessage(node.id, WearFind.PATH, payload).await()
                sent++
            }.onFailure { Logger.w(TAG, "Не удалось позвонить на часы", it) }
        }
        if (sent == 0) return Result("Не получилось дозвониться до часов. Попробуйте ещё раз.", ok = false)
        val heard = withTimeoutOrNull(WearFind.ACK_TIMEOUT_MS) { ack?.await() }
        return when {
            heard == null -> Result(
                "На часах нет приложения Нова или они сейчас не на связи. Установите Нову на часы — и я смогу их найти.",
                ok = false,
            )
            else -> Result("Звоню на часы: они звенят и вибрируют, пока вы не нажмёте «Нашёл».", ok = true)
        }
    }

    private suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { cont ->
        addOnSuccessListener { if (cont.isActive) cont.resume(it) }
        addOnFailureListener { if (cont.isActive) cont.cancel(it) }
        addOnCanceledListener { if (cont.isActive) cont.cancel() }
    }

    data class Result(val text: String, val ok: Boolean)

    companion object {
        private const val TAG = "WatchFinder"

        /** Ответ ждёт только текущий поиск: старые ответы никому не нужны. */
        @Volatile
        private var ack: CompletableDeferred<Boolean>? = null

        /** Часы ответили, что услышали и звонят. */
        fun onAck() {
            ack?.complete(true)
        }

        /** Часы сами сообщили, что человек их нашёл. */
        fun onFound() {
            ack = null
        }
    }
}
