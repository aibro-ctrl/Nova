package ai.nova.wear

import android.content.Intent
import ai.nova.core.health.WearFind
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.WearableListenerService
import com.google.android.gms.tasks.Task
import com.google.android.gms.wearable.Wearable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * Телефон просит найти часы — отвечаем «услышал» и начинаем звонить.
 *
 * Ответ важен: по нему телефон понимает, что Нова на часах есть, и говорит человеку
 * «звоню», а не «на часах нет приложения».
 */
class FindWatchService : WearableListenerService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onMessageReceived(event: MessageEvent) {
        if (event.path != WearFind.PATH) return
        // Служба фонового поиска: пока она звенит, часы должны быть разбужены и не спать.
        // Если система не разрешит передний сервис из фона, звон всё равно начнётся — терять поиск нельзя.
        val ring = Intent(this, RingingService::class.java)
        runCatching { startForegroundService(ring) }
            .recoverCatching { startService(ring) }
        runCatching {
            startActivity(
                Intent(this, FindWatchActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            )
        }
        val node = event.sourceNodeId ?: return
        scope.launch {
            runCatching { Wearable.getMessageClient(this@FindWatchService).sendMessage(node, WearFind.ACK, ByteArray(0)).await() }
        }
    }

    private suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { cont ->
        addOnSuccessListener { if (cont.isActive) cont.resume(it) }
        addOnFailureListener { if (cont.isActive) cont.cancel(it) }
        addOnCanceledListener { if (cont.isActive) cont.cancel() }
    }
}
