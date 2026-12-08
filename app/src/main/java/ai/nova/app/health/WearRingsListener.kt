package ai.nova.app.health

import ai.nova.app.NovaApp
import ai.nova.core.health.WearRings
import ai.nova.core.util.Logger
import com.google.android.gms.tasks.Task
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.Wearable
import com.google.android.gms.wearable.WearableListenerService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * Кольца активности на часах: часы просят — телефон отдаёт те же цифры, что показывает сам.
 *
 * Часы не считают шаги за весь день (они видят только себя), поэтому кольца спрашивают у телефона:
 * там Health Connect и свой счётчик. Ответ уходит тем же путём, что и данные с часов, — Data Layer.
 */
class WearRingsListener : WearableListenerService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onMessageReceived(event: MessageEvent) {
        if (event.path != WearRings.ASK) return
        val node = event.sourceNodeId ?: return
        val container = (application as? NovaApp)?.container ?: return
        scope.launch {
            // Отвечаем тем, что уже посчитано: экран часов не должен ждать Health Connect.
            runCatching { container.awaitReady() }
            val state = WearRings.of(container.lastHealthDay)
            runCatching {
                Wearable.getMessageClient(this@WearRingsListener)
                    .sendMessage(node, WearRings.STATE, WearRings.encode(state)).await()
            }.onFailure { Logger.w(TAG, "Кольца не ушли на часы", it) }
            // А цифры обновляем следом: следующий взгляд на часы покажет свежие шаги.
            runCatching { container.refreshHealth() }
        }
    }

    private suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { cont ->
        addOnSuccessListener { if (cont.isActive) cont.resume(it) }
        addOnFailureListener { if (cont.isActive) cont.cancel(it) }
        addOnCanceledListener { if (cont.isActive) cont.cancel() }
    }

    private companion object {
        const val TAG = "WearRings"
    }
}
