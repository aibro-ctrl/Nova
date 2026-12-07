package ai.nova.wear

import android.content.Context
import ai.nova.core.health.WearHealth
import com.google.android.gms.tasks.Task
import com.google.android.gms.wearable.MessageClient
import com.google.android.gms.wearable.Node
import com.google.android.gms.wearable.NodeClient
import com.google.android.gms.wearable.Wearable
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * Отправка данных телефону через Wear OS Data Layer.
 *
 * Часы и телефон связаны штатной связкой Wear OS: сообщение уходит напрямую, интернет
 * и облако не нужны. Если телефон не подключён, приложение честно говорит об этом.
 */
class WatchSender(private val context: Context) {
    private val nodeClient: NodeClient get() = Wearable.getNodeClient(context)
    private val messageClient: MessageClient get() = Wearable.getMessageClient(context)

    suspend fun send(sample: WearHealth.Sample): String {
        if (sample.isEmpty) return "Пока нет данных: пройдитесь и наденьте часы плотнее."
        val nodes = try {
            connectedNodes()
        } catch (e: Exception) {
            return "Телефон не найден: ${e.message ?: "нет связи"}"
        }
        if (nodes.isEmpty()) return "Телефон не подключён. Проверьте Bluetooth и приложение Нова на телефоне."
        val payload = WearHealth.encode(sample)
        var sent = 0
        nodes.forEach { node ->
            runCatching {
                messageClient.sendMessage(node.id, WearHealth.PATH, payload).await()
                sent++
            }
        }
        return if (sent > 0) "Отправлено на телефон: ${sample.describe()}" else "Не удалось отправить. Попробуйте ещё раз."
    }

    private suspend fun connectedNodes(): List<Node> {
        val nodes = nodeClient.connectedNodes.await()
        // Телефон помечен флагом isNearby; на всякий случай шлём всем подключённым.
        return nodes
    }

    private suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { cont ->
        addOnSuccessListener { if (cont.isActive) cont.resume(it) }
        addOnFailureListener { if (cont.isActive) cont.cancel(it) }
        addOnCanceledListener { if (cont.isActive) cont.cancel() }
    }
}
