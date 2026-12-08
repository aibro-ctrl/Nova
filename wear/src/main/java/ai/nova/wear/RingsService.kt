package ai.nova.wear

import ai.nova.core.health.WearRings
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.WearableListenerService

/** Ответ телефона на просьбу показать кольца активности. */
class RingsService : WearableListenerService() {
    override fun onMessageReceived(event: MessageEvent) {
        if (event.path != WearRings.STATE) return
        val state = WearRings.decode(event.data) ?: return
        WatchRings.onState(state)
    }
}
