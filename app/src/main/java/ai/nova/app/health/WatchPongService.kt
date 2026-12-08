package ai.nova.app.health

import ai.nova.core.health.WearLink
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.WearableListenerService

/** Ответ часов на проверку связи: «я здесь, вот мои цифры». Показывает «Настройки → Здоровье». */
class WatchPongService : WearableListenerService() {
    override fun onMessageReceived(event: MessageEvent) {
        if (event.path != WearLink.PONG) return
        val pong = WearLink.decode(event.data) ?: return
        WatchLink.onPong(pong)
    }
}
