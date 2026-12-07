package ai.nova.app.health

import ai.nova.core.health.WearFind
import ai.nova.core.util.Logger
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.WearableListenerService

/**
 * Ответы часов на «найди часы»: «услышал, звоню» и «нашёл, выключил».
 * Нужны, чтобы отличить «часы звонят» от «на часах нет Новы» — молчание часов об этом не говорит.
 */
class WearFindListener : WearableListenerService() {
    override fun onMessageReceived(event: MessageEvent) {
        when (event.path) {
            WearFind.ACK -> WatchFinder.onAck()
            WearFind.STOP -> {
                WatchFinder.onFound()
                Logger.d("WearFind", "Часы нашлись")
            }
        }
    }
}
