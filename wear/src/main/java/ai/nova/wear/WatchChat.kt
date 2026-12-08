package ai.nova.wear

import android.content.Context
import com.google.android.gms.tasks.Task
import com.google.android.gms.wearable.MessageClient
import com.google.android.gms.wearable.NodeClient
import com.google.android.gms.wearable.Wearable
import ai.nova.core.health.WearChat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/**
 * Разговор с Новой: часы передают фразу телефону и ждут ответ.
 *
 * Ответ приходит отдельным сообщением — его принимает [ChatAnswerService] и отдаёт сюда
 * по номеру вопроса, чтобы старые ответы не путались с новыми.
 */
class WatchChat(context: Context) {

    private val ctx: Context = context.applicationContext
    private val messageClient: MessageClient get() = Wearable.getMessageClient(ctx)
    private val nodeClient: NodeClient get() = Wearable.getNodeClient(ctx)

    /** Есть ли на связи телефон — для проверки на часах: связаны ли устройства вообще. */
    suspend fun phoneConnected(): Boolean =
        runCatching { nodeClient.connectedNodes.await().isNotEmpty() }.getOrDefault(false)

    suspend fun ask(text: String): Outcome {
        val nodes = runCatching { nodeClient.connectedNodes.await() }.getOrNull().orEmpty()
        if (nodes.isEmpty()) return Outcome("Телефон не подключён. Проверьте Bluetooth.", ok = false)
        val id = WearChat.nextId()
        val waiter = CompletableDeferred<String>()
        pending = id to waiter
        val payload = WearChat.encode(WearChat.Request(id = id, text = text))
        var sent = 0
        nodes.forEach { node ->
            runCatching {
                messageClient.sendMessage(node.id, WearChat.ASK, payload).await()
                sent++
            }
        }
        if (sent == 0) {
            pending = null
            return Outcome("Не удалось связаться с телефоном.", ok = false)
        }
        // Ждём столько же, сколько телефон отводит на ответ: иначе человек смотрит в пустой экран.
        val answer = withTimeoutOrNull(WearChat.ANSWER_TIMEOUT_MS) { waiter.await() }
        pending = null
        return if (answer == null) {
            Outcome("Нова не ответила. Попробуйте ещё раз или посмотрите телефон.", ok = false)
        } else {
            Outcome(answer, ok = true)
        }
    }

    data class Outcome(val text: String, val ok: Boolean)

    companion object {
        /** На часах спрашивают по одному: второй вопрос отменяет ожидание первого. */
        @Volatile
        private var pending: Pair<String, CompletableDeferred<String>>? = null

        /** Ответ телефона пришёл: отдаём его тому вопросу, который его ждёт. */
        fun onAnswer(id: String, text: String) {
            val (expected, waiter) = pending ?: return
            if (expected == id) waiter.complete(text)
        }
    }

    private suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { cont ->
        addOnSuccessListener { if (cont.isActive) cont.resume(it) }
        addOnFailureListener { if (cont.isActive) cont.cancel(it) }
        addOnCanceledListener { if (cont.isActive) cont.cancel() }
    }
}
