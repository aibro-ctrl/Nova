package ai.nova.app.health

import ai.nova.app.NovaApp
import ai.nova.core.health.WearChat
import ai.nova.core.util.Logger
import ai.nova.core.assistant.InputSource
import com.google.android.gms.tasks.Task
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.Wearable
import com.google.android.gms.wearable.WearableListenerService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/**
 * Вопрос с часов: «Нова, какая погода?» — разбирает и отвечает телефон.
 *
 * На часах нет ни модели, ни данных: они только слушают и показывают ответ. Поэтому фраза
 * приходит сюда, здесь же выполняется и записывается в историю разговора, как обычная реплика.
 */
class WearChatListener : WearableListenerService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onMessageReceived(event: MessageEvent) {
        if (event.path != WearChat.ASK) return
        val request = WearChat.decodeRequest(event.data) ?: return
        val node = event.sourceNodeId ?: return
        val container = (application as? NovaApp)?.container ?: return
        scope.launch {
            val reply = runCatching {
                container.awaitReady()
                withTimeoutOrNull(WearChat.ANSWER_TIMEOUT_MS) {
                    container.engine.handle(request.text, InputSource.VOICE)
                }
            }.getOrNull()
            val answer = WearChat.Answer(
                id = request.id,
                text = reply?.text?.ifBlank { "Готово." } ?: "Не успела ответить. Повторите на часах.",
                ok = reply != null,
            )
            runCatching {
                Wearable.getMessageClient(this@WearChatListener)
                    .sendMessage(node, WearChat.ANSWER, WearChat.encode(answer)).await()
            }.onFailure { Logger.w(TAG, "Ответ на часы не ушёл", it) }
        }
    }

    private suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { cont ->
        addOnSuccessListener { if (cont.isActive) cont.resume(it) }
        addOnFailureListener { if (cont.isActive) cont.cancel(it) }
        addOnCanceledListener { if (cont.isActive) cont.cancel() }
    }

    private companion object {
        const val TAG = "WearChat"
    }
}
